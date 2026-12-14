package com.aftab.gradelab.purchases

import android.app.Activity
import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.android.billingclient.api.*

internal enum class ProPlan(val title: String, val period: String, val basePlan: String?) {
    Lifetime("Lifetime Pro", "one-time payment", null),
    Weekly("Weekly", "per week · auto-renews", "weekly"),
    Monthly("Monthly", "per month · auto-renews", "monthly"),
    Yearly("Yearly", "per year · auto-renews", "yearly");

    val productId get() = if (this == Lifetime) ProBilling.LifetimeId else ProBilling.SubscriptionId
    val billingUnit get() = when (this) {
        Weekly -> "week"
        Monthly -> "month"
        Yearly -> "year"
        Lifetime -> "one-time"
    }
}

internal data class ProPrice(
    val product: ProductDetails,
    val formatted: String,
    val micros: Long,
    val currency: String,
    val offerToken: String?,
)

/** One connection per process. Access is reconciled from Google Play on each foreground visit. */
internal class ProBilling private constructor(context: Context) : PurchasesUpdatedListener {
    companion object {
        const val SubscriptionId = "com.aftab.gradelab.pro"
        const val LifetimeId = "com.aftab.gradelab.pro.lifetime"
        @Volatile private var instance: ProBilling? = null
        fun get(context: Context): ProBilling = instance ?: synchronized(this) {
            instance ?: ProBilling(context.applicationContext).also { instance = it }
        }
    }

    var prices by mutableStateOf<Map<ProPlan, ProPrice>>(emptyMap())
        private set
    var hasLifetime by mutableStateOf(false)
        private set
    var hasSubscription by mutableStateOf(false)
        private set

    // Keep Play ownership current during testing so turning the preview off restores access immediately.
    private val debugPreferences = if (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) {
        context.getSharedPreferences("debug_billing", Context.MODE_PRIVATE)
    } else null
    val canTestFreeVersion get() = debugPreferences != null
    var testingFreeVersion by mutableStateOf(debugPreferences?.getBoolean("test_free", false) == true)
        private set
    val hasPro get() = !testingFreeVersion && (hasLifetime || hasSubscription)

    fun previewFreeVersion(enabled: Boolean) {
        val preferences = debugPreferences ?: return
        if (purchasing) return
        testingFreeVersion = enabled
        preferences.edit().putBoolean("test_free", enabled).apply()
    }

    var loading by mutableStateOf(false)
        private set
    var checkingAccess by mutableStateOf(true)
        private set
    var purchasing by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    var requestedFeature by mutableStateOf<String?>(null)
    private var connecting = false
    private var refreshing = false
    private var restoreRequested = false
    private var loadingTypes = 0
    private var productGeneration = 0
    private var queryGeneration = 0
    private val acknowledging = mutableSetOf<String>()
    private val packageName = context.packageName
    private val main = Handler(Looper.getMainLooper())
    private val client = BillingClient.newBuilder(context).setListener(this)
        .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
        .enableAutoServiceReconnection().build()

    private fun onMain(action: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) action() else main.post(action)
    }

    fun requirePro(feature: String): Boolean {
        if (hasPro) return true
        requestedFeature = feature
        return false
    }

    fun refresh() {
        if (client.isReady) {
            loadProducts()
            refreshPurchases()
        } else if (!connecting) {
            connecting = true
            loading = true
            client.startConnection(object : BillingClientStateListener {
                override fun onBillingSetupFinished(result: BillingResult) = onMain {
                    connecting = false
                    if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                        loadProducts()
                        refreshPurchases()
                    } else {
                        loading = false
                        checkingAccess = false
                        restoreRequested = false
                        message = "Google Play couldn't connect. Check your connection and retry."
                    }
                }
                override fun onBillingServiceDisconnected() = onMain {
                    connecting = false
                    queryGeneration++
                    productGeneration++
                    loadingTypes = 0
                    refreshing = false
                    loading = false
                    purchasing = false
                    checkingAccess = false
                    restoreRequested = false
                    message = "Google Play disconnected. Please retry."
                }
            })
        }
    }

    private fun loadProducts() {
        if (loadingTypes != 0) return
        loading = true
        loadingTypes = 2
        val generation = ++productGeneration
        if (!restoreRequested) message = null
        queryProduct(SubscriptionId, BillingClient.ProductType.SUBS, generation)
        queryProduct(LifetimeId, BillingClient.ProductType.INAPP, generation)
    }

    private fun queryProduct(id: String, type: String, generation: Int) {
        val product = QueryProductDetailsParams.Product.newBuilder().setProductId(id).setProductType(type).build()
        client.queryProductDetailsAsync(QueryProductDetailsParams.newBuilder().setProductList(listOf(product)).build()) { result, details ->
            onMain {
                if (generation != productGeneration) return@onMain
                if (result.responseCode != BillingClient.BillingResponseCode.OK || details.productDetailsList.isEmpty()) {
                    android.util.Log.w("GradeLabBilling", "Product query $id: ${result.responseCode}, ${result.debugMessage}")
                }
                val updated = prices.toMutableMap()
                ProPlan.entries.filter { it.productId == id }.forEach { updated.remove(it) }
                if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                    details.productDetailsList.forEach { item ->
                        if (id == LifetimeId) {
                            item.oneTimePurchaseOfferDetailsList?.firstOrNull { it.purchaseOptionId == "lifetime" }?.let {
                                updated[ProPlan.Lifetime] = ProPrice(item, it.formattedPrice, it.priceAmountMicros,
                                    it.priceCurrencyCode, it.offerToken)
                            }
                        } else {
                            for (plan in ProPlan.entries.filter { it.basePlan != null }) {
                                item.subscriptionOfferDetails?.firstOrNull {
                                    it.basePlanId == plan.basePlan && it.offerId == null
                                }?.let { offer ->
                                    offer.pricingPhases.pricingPhaseList.lastOrNull()?.let { phase ->
                                        updated[plan] = ProPrice(item, phase.formattedPrice, phase.priceAmountMicros,
                                            phase.priceCurrencyCode, offer.offerToken)
                                    }
                                }
                            }
                        }
                    }
                }
                prices = updated
                loadingTypes--
                loading = loadingTypes != 0
                if (!loading && prices.size < ProPlan.entries.size) {
                    message = "Some plans are unavailable from Google Play. Retry or check your Play account."
                }
            }
        }
    }

    fun restore() {
        if (testingFreeVersion) return
        restoreRequested = true
        checkingAccess = true
        message = "Checking purchases with Google Play…"
        refresh()
    }

    private fun refreshPurchases() {
        if (refreshing) return
        refreshing = true
        checkingAccess = true
        val generation = ++queryGeneration
        var remaining = 2
        var failed = false
        for (type in listOf(BillingClient.ProductType.INAPP, BillingClient.ProductType.SUBS)) {
            client.queryPurchasesAsync(QueryPurchasesParams.newBuilder().setProductType(type).build()) { result, purchases ->
                onMain {
                    if (generation != queryGeneration) return@onMain
                    if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                        val owned = purchases.filter { it.purchaseState == Purchase.PurchaseState.PURCHASED && verifiedPurchase(it, packageName) }
                        if (type == BillingClient.ProductType.INAPP) hasLifetime = owned.any { LifetimeId in it.products }
                        else hasSubscription = owned.any { SubscriptionId in it.products }
                        process(purchases)
                    } else failed = true
                    remaining--
                    if (remaining == 0) {
                        refreshing = false
                        checkingAccess = false
                        if (failed) message = "Couldn't refresh purchases. Please check your connection and retry."
                        else if (restoreRequested) {
                            message = if (hasPro) "Your Pro purchase has been restored." else "No Pro purchases found for this Google Play account."
                        }
                        else if (hasPro && message?.startsWith("Payment is pending.") == true) message = "Your Pro access is ready."
                        restoreRequested = false
                    }
                }
            }
        }
    }

    fun purchase(activity: Activity, plan: ProPlan) {
        if (testingFreeVersion || purchasing || checkingAccess || hasLifetime) return
        if (hasSubscription && plan != ProPlan.Lifetime) {
            message = "Manage your current subscription in Google Play to change plans."
            return
        }
        val price = prices[plan] ?: return
        if (!client.isReady) { refresh(); return }
        val product = BillingFlowParams.ProductDetailsParams.newBuilder().setProductDetails(price.product)
        price.offerToken?.let(product::setOfferToken)
        purchasing = true
        message = null
        val result = client.launchBillingFlow(activity,
            BillingFlowParams.newBuilder().setProductDetailsParamsList(listOf(product.build())).build())
        if (result.responseCode != BillingClient.BillingResponseCode.OK) {
            purchasing = false
            message = "Google Play couldn't open checkout. Please retry."
            if (result.responseCode == BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED) restore()
        }
    }

    override fun onPurchasesUpdated(result: BillingResult, purchases: MutableList<Purchase>?) = onMain {
        purchasing = false
        when (result.responseCode) {
            BillingClient.BillingResponseCode.OK -> {
                // Invalidate any query started before this purchase callback.
                queryGeneration++
                refreshing = false
                process(purchases.orEmpty())
                refreshPurchases()
            }
            BillingClient.BillingResponseCode.USER_CANCELED -> message = null
            BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> restore()
            else -> message = "The purchase couldn't be completed. Please retry."
        }
    }

    private fun process(purchases: List<Purchase>) {
        for (purchase in purchases) {
            if (purchase.products.none { it == LifetimeId || it == SubscriptionId }) continue
            if (purchase.purchaseState == Purchase.PurchaseState.PENDING) {
                message = "Payment is pending. Pro unlocks after Google Play confirms payment."
                continue
            }
            if (purchase.purchaseState != Purchase.PurchaseState.PURCHASED) continue
            if (!verifiedPurchase(purchase, packageName)) {
                message = "Google Play couldn't verify this purchase. Please restore purchases or contact support."
                continue
            }
            if (LifetimeId in purchase.products) hasLifetime = true
            if (SubscriptionId in purchase.products) hasSubscription = true
            if (!purchase.isAcknowledged && acknowledging.add(purchase.purchaseToken)) {
                client.acknowledgePurchase(AcknowledgePurchaseParams.newBuilder()
                    .setPurchaseToken(purchase.purchaseToken).build()) { result ->
                    onMain {
                        acknowledging.remove(purchase.purchaseToken)
                        if (result.responseCode != BillingClient.BillingResponseCode.OK) {
                            message = "Your payment is confirmed. Reopen GradeLab online to finish confirming your purchase."
                        }
                    }
                }
            }
        }
    }
}
