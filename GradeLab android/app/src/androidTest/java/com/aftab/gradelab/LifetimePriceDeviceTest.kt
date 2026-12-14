package com.aftab.gradelab

import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aftab.gradelab.purchases.ProBilling
import com.aftab.gradelab.purchases.ProPlan
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LifetimePriceDeviceTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun freePreviewShowsUsReferenceAbovePlayPrice() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val store = ProBilling.get(context)
        assumeTrue("Requires free preview and a live Play catalogue",
            store.testingFreeVersion && InstrumentationRegistry.getArguments().getString("livePrices") == "true")
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(
            "am start -W -n ${context.packageName}/${MainActivity::class.java.name}",
        )).bufferedReader().use { it.readText() }
        compose.waitUntil("Home banner appears", 30_000) {
            compose.onAllNodesWithText(context.getString(R.string.pro_home_title)).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(context.getString(R.string.pro_home_title)).performClick()
        compose.waitUntil("Lifetime price loads", 30_000) {
            compose.runOnIdle { store.prices[ProPlan.Lifetime] != null }
        }
        val price = compose.runOnIdle { store.prices.getValue(ProPlan.Lifetime) }
        val reference = if (price.currency == "USD") "\$34.99" else "US\$34.99"
        val card = compose.onNodeWithText("Lifetime Pro").performScrollTo().assertIsDisplayed()
        card.assert(hasText(price.formatted)).assert(hasContentDescription("Standard US price $reference"))
        val regular = compose.onNodeWithContentDescription("Standard US price $reference", useUnmergedTree = true)
        val current = compose.onNode(hasText(price.formatted) and hasAnySibling(hasText("Lifetime Pro")), useUnmergedTree = true)
        val standardBounds = regular.fetchSemanticsNode().boundsInRoot
        val badge = compose.onNodeWithText("LAUNCH SALE", useUnmergedTree = true)
        check(!standardBounds.overlaps(badge.fetchSemanticsNode().boundsInRoot))
        check(standardBounds.bottom <= current.fetchSemanticsNode().boundsInRoot.top)
        context.cacheDir.resolve("lifetime-card.png").outputStream().use {
            card.captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        compose.onNodeWithText("Unlock Lifetime", substring = true).performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("Restore purchases").performScrollTo().assertIsNotEnabled()
    }
}
