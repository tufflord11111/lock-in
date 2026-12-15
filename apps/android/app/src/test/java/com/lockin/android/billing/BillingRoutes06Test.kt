package com.lockin.android.billing

import com.lockin.android.ui.BILLING_FIRST_RUN_ORDER
import com.lockin.android.ui.FIRST_RUN_ORDER
import com.lockin.android.ui.Route
import com.lockin.android.ui.firstRunOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Billing on (BILLING_ENABLED and /config/paywall/enabled) always reaches the V2 paywall, trial started and
 * subscription screens. No code path reaches the old paywall.
 */
class BillingRoutes06Test {
    private val nav = File("src/main/java/com/lockin/android/ui/AppNav.kt").readText().replace("\r\n", "\n")

    @Test fun `billing on - the 0_6 first run with the paywall`() {
        assertEquals(BILLING_FIRST_RUN_ORDER, firstRunOrder(billingOn = true))
        assertEquals(FIRST_RUN_ORDER, firstRunOrder(billingOn = false))
        val tail = BILLING_FIRST_RUN_ORDER.takeLast(7)
        assertEquals(listOf(Route.Permissions, Route.FreeWeek, Route.Paywall, Route.TrialStarted, Route.Account, Route.PackStep, Route.FirstSession), tail)
    }

    @Test fun `no route draws the old paywall or opens the old billing steps`() {
        assertFalse("old PaywallRoute is still called", Regex("""(?<![0-9A-Za-z])PaywallRoute\(""").containsMatchIn(nav))
        assertTrue(nav.contains("OfferRoute("))
        for (old in listOf("Route.YourPlan", "Route.GetBack")) {
            assertFalse("something still opens $old", Regex("""(push\(|-> )${Regex.escape(old)}\b""").containsMatchIn(nav))
        }
    }

    @Test fun `the gate is the offer, or only the can't-check line`() {
        val gate = nav.substringAfter("Route.NotebookSafe -> {").substringBefore("Route.Subscription ->")
        assertTrue(gate.contains("OfferRoute("))
        assertTrue(gate.contains("access != com.lockin.android.billing.Access.Unknown"))
    }

    @Test fun `holding to lock in never meets the paywall`() {
        val first = nav.substringAfter("Route.FirstSession -> {").substringBefore("val notNow")
        val home = nav.substringAfter("onStart = {\n                                if (inSession)").substringBefore("onSettings =")
        for (part in listOf(first, home)) for (gate in listOf("NotebookSafe", "Route.Paywall", "hasPro")) {
            assertFalse("$gate in $part", part.contains(gate))
        }
    }
}
