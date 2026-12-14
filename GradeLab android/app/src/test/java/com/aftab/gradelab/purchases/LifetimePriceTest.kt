package com.aftab.gradelab.purchases

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LifetimePriceTest {
    @Test fun standardPriceIsAlwaysInUsd() {
        assertEquals("\$34.99", ProPlan.Lifetime.standardPriceLabel("USD", 14_990_000))
        assertEquals("US\$34.99", ProPlan.Lifetime.standardPriceLabel("PKR", 4_150_000_000))
    }

    @Test fun noComparisonAtFullPriceOrWhenPriceIsMissing() {
        assertNull(ProPlan.Lifetime.standardPriceLabel("USD", 34_990_000))
        assertNull(ProPlan.Lifetime.standardPriceLabel("USD", 39_990_000))
        assertNull(ProPlan.Lifetime.standardPriceLabel("USD", 0))
        assertNull(ProPlan.Lifetime.standardPriceLabel("", 14_990_000))
    }

    @Test fun subscriptionPlansNeverUseTheLifetimeReference() {
        for (plan in listOf(ProPlan.Weekly, ProPlan.Monthly, ProPlan.Yearly)) {
            assertNull(plan.standardPriceLabel("USD", 1_990_000))
            assertNull(plan.standardPriceLabel("PKR", 250_000_000))
        }
    }
}
