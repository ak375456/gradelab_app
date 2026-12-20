package com.aftab.gradelab

import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aftab.gradelab.purchases.ProBilling
import com.aftab.gradelab.purchases.ProPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PaywallDeviceTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    @Before fun requireExplicitSandboxCheck() {
        assumeTrue("Billing device checks require -e billingSandbox true and a Google Play license tester",
            InstrumentationRegistry.getArguments().getString("billingSandbox") == "true")
    }

    @Test fun paywallLayoutAndGooglePlayCatalogue() {
        openPaywall()
        compose.onNodeWithText("GRADELAB PRO").assertIsDisplayed()
        compose.onNodeWithContentDescription("Close paywall").assertIsDisplayed()
        val compare = compose.onNodeWithContentDescription("Before and after grading comparison")
        compare.assertIsDisplayed().performTouchInput { swipeLeft() }
        val left = compare.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current
        compare.performTouchInput { swipeRight() }
        val right = compare.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current
        assertTrue("Horizontal dragging must move the comparison", right > left)
        compare.performSemanticsAction(SemanticsActions.SetProgress) { it(.5f) }
        compose.waitForIdle()
        screenshot("paywall-top.png")
        val scroll = compose.onNode(hasScrollAction() and hasAnyDescendant(hasText("GRADELAB PRO")))
        scroll.performScrollToNode(hasText("Lifetime Pro", substring = false))
        screenshot("paywall-plans.png")
        for (title in listOf("Weekly", "Monthly", "Yearly")) {
            scroll.performScrollToNode(hasText(title, substring = false))
            compose.onNodeWithText(title).assertIsDisplayed()
        }
        scroll.performScrollToNode(hasText("Privacy", substring = false))
        compose.onNodeWithText("Privacy").assertIsDisplayed()
        compose.onNodeWithText("Terms").assertIsDisplayed()
        screenshot("paywall-footer.png")
        val store = ProBilling.get(context)
        compose.waitUntil("Google Play catalogue responds", 45_000) {
            compose.runOnIdle { !store.loading && !store.checkingAccess }
        }
        val report = compose.runOnIdle {
            buildString {
                appendLine("PLAY_CATALOGUE")
                for (plan in ProPlan.entries) appendLine("${plan.name}: ${store.prices[plan]?.formatted ?: "UNAVAILABLE"}")
                appendLine("message=${store.message?.let { context.getString(it) }}")
                appendLine("hasPro=${store.hasPro}")
            }
        }
        context.filesDir.resolve("paywall-catalogue.txt").writeText(report)
        println(report)
        compose.onNodeWithText("Restore purchases").performClick()
        compose.waitUntil("Restoration completes", 30_000) { compose.runOnIdle { !store.checkingAccess } }
        assertTrue(compose.runOnIdle { store.message == R.string.ui_no_pro_purchases_found_for_this_google || store.hasPro })
        compose.onNodeWithContentDescription("Close paywall").performClick()
        assertEquals(report, 4, compose.runOnIdle { store.prices.size })
    }

    @Test fun lifetimeCheckoutOpensGooglePlay() {
        openPaywall()
        val store = ProBilling.get(context)
        compose.waitUntil("Google Play catalogue responds", 45_000) {
            compose.runOnIdle { !store.loading && !store.checkingAccess }
        }
        assertEquals("All four products must load before checkout", 4, compose.runOnIdle { store.prices.size })
        val planName = InstrumentationRegistry.getArguments().getString("plan", "Lifetime")
        val plan = ProPlan.entries.single { it.name.equals(planName, ignoreCase = true) }
        val scroll = compose.onNode(hasScrollAction() and hasAnyDescendant(hasText("GRADELAB PRO")))
        scroll.performScrollToNode(hasText(context.getString(plan.title), substring = false))
        compose.onNodeWithText(context.getString(plan.title)).performClick()
        val button = if (plan == ProPlan.Lifetime) "Unlock Lifetime" else "Subscribe ·"
        scroll.performScrollToNode(hasText(button, substring = true))
        compose.onNode(hasText(button, substring = true)).performClick()
        compose.waitUntil("Google Play checkout appears", 20_000) {
            instrumentation.uiAutomation.rootInActiveWindow?.packageName?.toString() == "com.android.vending"
        }
        try {
            compose.waitUntil("Google Play checkout finishes loading", 30_000) {
                checkoutText().any { it.contains("Rs") || it.contains("Error", true) ||
                    it.contains("Something went wrong", true) || it.contains("unavailable", true) || it.contains("payment method", true) }
            }
        } finally {
            screenshot("paywall-checkout-${plan.name}.png")
            context.filesDir.resolve("paywall-checkout-${plan.name}.txt").writeText(checkoutText().joinToString("\n"))
        }
        assertTrue(instrumentation.uiAutomation.rootInActiveWindow?.packageName?.toString() == "com.android.vending")
        if (InstrumentationRegistry.getArguments().getString("completeSandbox") == "true") {
            approveOnlySandboxMonthlyOrder()
            compose.runOnIdle { store.restore() }
            compose.waitUntil("Signed test subscription unlocks Pro", 30_000) {
                compose.runOnIdle { store.hasSubscription && store.hasPro }
            }
            compose.waitUntil("Restoration completes", 30_000) { compose.runOnIdle { !store.checkingAccess } }
            context.filesDir.resolve("paywall-purchase-verified.txt").writeText("Signed subscription verified; hasPro=${store.hasPro}; restore=${store.message?.let { context.getString(it) }}")
        }
    }

    private fun checkoutText(): List<String> {
        val result = mutableListOf<String>()
        fun visit(node: android.view.accessibility.AccessibilityNodeInfo?) {
            if (node == null) return
            node.text?.toString()?.let(result::add)
            for (index in 0 until node.childCount) visit(node.getChild(index))
        }
        visit(instrumentation.uiAutomation.rootInActiveWindow)
        return result
    }

    private fun approveOnlySandboxMonthlyOrder() {
        compose.waitUntil("Sandbox checkout is ready", 15_000) {
            checkoutText().any { it == "Test card, always approves" }
        }
        val text = checkoutText().joinToString("\n")
        assertTrue("Only a no-charge sandbox order is allowed", text.contains("You will not be charged"))
        assertTrue("Expected monthly test checkout", text.contains("1,400"))
        fun find(node: android.view.accessibility.AccessibilityNodeInfo?): android.view.accessibility.AccessibilityNodeInfo? {
            if (node == null) return null
            if (node.text?.toString() == "Subscribe") return node
            for (index in 0 until node.childCount) find(node.getChild(index))?.let { return it }
            return null
        }
        var button = requireNotNull(find(instrumentation.uiAutomation.rootInActiveWindow))
        while (!button.isClickable) button = requireNotNull(button.parent)
        assertTrue(button.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK))
        compose.waitUntil("Sandbox payment completes", 30_000) {
            checkoutText().any { it.contains("Payment successful", true) || it.contains("Subscribed", true) } ||
                instrumentation.uiAutomation.rootInActiveWindow?.packageName?.toString() != "com.android.vending"
        }
        screenshot("paywall-test-payment-result.png")
    }

    @Test fun purchasedSubscriptionIsVerifiedAndRestored() {
        val store = ProBilling.get(context)
        compose.runOnIdle { store.restore() }
        compose.waitUntil("Purchased subscription is restored", 30_000) {
            compose.runOnIdle { !store.checkingAccess }
        }
        assertTrue("Google Play signed subscription must unlock Pro: ${store.message?.let { context.getString(it) }}", compose.runOnIdle { store.hasSubscription && store.hasPro })
        assertEquals(R.string.ui_your_pro_purchase_has_been_restored, compose.runOnIdle { store.message })
    }

    @Test fun purchasedLifetimeIsVerifiedAndRestored() {
        val store = ProBilling.get(context)
        compose.runOnIdle { store.restore() }
        compose.waitUntil("Lifetime purchase is restored after process restart", 30_000) {
            compose.runOnIdle { !store.checkingAccess }
        }
        assertTrue("Signed lifetime purchase must survive process restart: ${store.message?.let { context.getString(it) }}", compose.runOnIdle { store.hasLifetime && store.hasPro })
        assertEquals(R.string.ui_your_pro_purchase_has_been_restored, compose.runOnIdle { store.message })
    }

    @Test fun lifetimeSandboxPurchaseIsVerified() {
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(
            "am start -W -n ${context.packageName}/${MainActivity::class.java.name}",
        )).bufferedReader().use { it.readText() }
        val store = ProBilling.get(context)
        compose.runOnIdle { store.refresh() }
        compose.waitUntil("Lifetime product loads", 30_000) {
            compose.runOnIdle { !store.checkingAccess && !store.loading && ProPlan.Lifetime in store.prices }
        }
        compose.runOnIdle {
            val activity = androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED).filterIsInstance<MainActivity>().single()
            store.purchase(activity, ProPlan.Lifetime)
        }
        compose.waitUntil("Lifetime sandbox checkout loads", 30_000) {
            checkoutText().any { it == "Test card, always approves" }
        }
        val text = checkoutText().joinToString("\n")
        assertTrue("Only sandbox lifetime orders may be confirmed", text.contains("test", true) && text.contains("not be charged", true))
        assertTrue(text.contains("4,150"))
        screenshot("paywall-lifetime-checkout.png")
        fun find(node: android.view.accessibility.AccessibilityNodeInfo?): android.view.accessibility.AccessibilityNodeInfo? {
            if (node == null) return null
            if (node.text?.toString()?.endsWith("buy", ignoreCase = true) == true) return node
            for (index in 0 until node.childCount) find(node.getChild(index))?.let { return it }
            return null
        }
        var button = requireNotNull(find(instrumentation.uiAutomation.rootInActiveWindow))
        while (!button.isClickable) button = requireNotNull(button.parent)
        assertTrue(button.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK))
        compose.waitUntil("Signed lifetime purchase unlocks Pro", 30_000) {
            compose.runOnIdle { store.hasLifetime && store.hasPro }
        }
        compose.runOnIdle { store.restore() }
        compose.waitUntil("Lifetime restoration completes", 30_000) { compose.runOnIdle { !store.checkingAccess } }
        assertTrue(compose.runOnIdle { store.hasLifetime && store.hasPro })
        context.filesDir.resolve("paywall-lifetime-verified.txt").writeText("Signed lifetime purchase verified and restored; hasLifetime=${store.hasLifetime}")
    }

    private fun openPaywall() {
        if (instrumentation.uiAutomation.rootInActiveWindow?.packageName?.toString() == "com.android.vending") {
            screenshot("paywall-checkout-loaded.png")
            context.filesDir.resolve("paywall-checkout-loaded.txt").writeText(checkoutText().joinToString("\n"))
            instrumentation.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
        }
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(
            "am start -W -n ${context.packageName}/${MainActivity::class.java.name}",
        )).bufferedReader().use { it.readText() }
        compose.waitUntil("GradeLab activity is composed", 15_000) {
            runCatching { compose.onAllNodes(isRoot()).fetchSemanticsNodes().isNotEmpty() }.getOrDefault(false)
        }
        compose.waitForIdle()
        val skip = compose.onAllNodesWithText(context.getString(R.string.onboarding_skip))
        if (skip.fetchSemanticsNodes().isNotEmpty()) skip.onFirst().performClick()
        compose.onNodeWithContentDescription(context.getString(R.string.settings)).performClick()
        compose.onNodeWithText("Explore GradeLab Pro").performClick()
    }

    private fun screenshot(name: String) {
        val bitmap = requireNotNull(instrumentation.uiAutomation.takeScreenshot())
        context.filesDir.resolve(name).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }
}
