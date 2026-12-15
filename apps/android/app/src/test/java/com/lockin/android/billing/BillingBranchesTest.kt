package com.lockin.android.billing

import com.lockin.android.domain.Why
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/**
 * The branches of the gate and billing code no other test reached (overnight coverage pass, 10 Dec): each
 * Settings > Subscription status, every purchase failure message, Play periods, per-month rounding with no decimals,
 * the trial reminder's edges, Access for every read, and the "Your plan" lines.
 */
class BillingBranchesTest {
    private val d: (Long) -> String = { "D$it" }
    private fun ent(active: Boolean, status: String?, plan: String? = "yearly", source: String? = "play", trialEndsAt: Long? = null, end: Long? = null) =
        Entitlement(active, source, status, plan, trialUsed = false, currentPeriodEnd = end, trialEndsAt = trialEndsAt)

    // ── Settings > Subscription ──

    @Test fun `subscription - cancelled, grace and on hold say so, with their dates`() {
        assertEquals(SubscriptionInfo("Yearly", "Cancelled, still on", "Ends D5"), SubscriptionCopy.info(ent(true, "canceled", end = 5), Access.Entitled, d))
        assertEquals(SubscriptionInfo("Monthly", "Payment issue, still on", "Fix by D6"), SubscriptionCopy.info(ent(true, "grace", "monthly", end = 6), Access.Entitled, d))
        assertEquals(SubscriptionInfo("Yearly", "On hold: payment failed", null), SubscriptionCopy.info(ent(false, "on_hold", end = 6), Access.NotEntitled, d))
    }

    @Test fun `subscription - a cancelled one past its end is expired, not still on`() {
        assertEquals(SubscriptionInfo("Yearly", "Expired", "Ended D5"), SubscriptionCopy.info(ent(false, "canceled", end = 5), Access.NotEntitled, d))
    }

    @Test fun `subscription - legacy by source alone is active with no date, and unknown plans still read`() {
        assertEquals(SubscriptionInfo("Early supporter", "Active", null), SubscriptionCopy.info(ent(true, "active", "legacy", "legacy", end = 9), Access.Entitled, d))
        assertEquals(SubscriptionInfo("Lifetime", "Active", null), SubscriptionCopy.info(ent(true, "active", "lifetime", "legacy"), Access.Entitled, d))
        assertEquals("Lock-In", SubscriptionCopy.info(ent(true, "active", null), Access.Entitled, d).plan)
    }

    @Test fun `subscription - no date known means no date line`() {
        assertNull(SubscriptionCopy.info(ent(true, "trial"), Access.Trial, d).date)
        assertNull(SubscriptionCopy.info(ent(true, "active"), Access.Entitled, d).date)
        assertNull(SubscriptionCopy.info(ent(false, "expired"), Access.NotEntitled, d).date)
    }

    @Test fun `subscription - an unreadable entitlement never shows a stale plan`() {
        assertEquals(SubscriptionInfo("—", "Couldn't check right now", null), SubscriptionCopy.info(ent(true, "active", end = 9), Access.Unknown, d))
    }

    // ── Purchase failures ──

    @Test fun `every purchase failure has its own words, and a launch has none`() {
        val offer = Offer("yearly", null, "t")
        assertNull(PaywallMore.failed(BuyResult.Launched(offer)))
        assertEquals("You already have Lock-In on this account.", PaywallMore.failed(BuyResult.Blocked(Gate.AlreadyActive("stripe"))))
        assertEquals("Couldn't check your subscription. Try again.", PaywallMore.failed(BuyResult.Blocked(Gate.Unknown)))
        assertEquals(PaywallMore.SIGN_IN_FIRST, PaywallMore.failed(BuyResult.Blocked(Gate.SignedOut)))
        assertEquals("Buying isn't on in this version.", PaywallMore.failed(BuyResult.Blocked(Gate.Disabled)))
        assertEquals("Google Play isn't answering. Try again in a moment.", PaywallMore.failed(BuyResult.PlayUnavailable))
        assertEquals("That plan isn't available right now.", PaywallMore.failed(BuyResult.NoOffer))
        assertEquals("Google Play couldn't open the purchase (6).", PaywallMore.failed(BuyResult.LaunchFailed(6)))
    }

    @Test fun `gate - a blank uid is signed out`() {
        assertEquals(Gate.SignedOut, Gate.of(true, "  ", Result.success(null)))
        assertEquals(Gate.SignedOut, Gate.of(true, null, Result.failure(RuntimeException())))
    }

    // ── Prices and periods ──

    @Test fun `play periods - months, years, mixed and missing`() {
        assertEquals(30, PlayPeriod.days("P1M"))
        assertEquals(365, PlayPeriod.days("P1Y"))
        assertEquals(3, PlayPeriod.days("P3D"))
        assertEquals(14, PlayPeriod.days("P2W"))
        assertEquals(0, PlayPeriod.days(null))
        assertEquals(0, PlayPeriod.days(""))
        assertEquals(0, PlayPeriod.days("7D"))
    }

    @Test fun `per month with no decimals rounds down too, never above what is billed`() {
        // 5,399 / 12 = 449.9: rounding to nearest would show 450, which is more than a month costs.
        assertEquals("¥449", PriceText.perMonth(Price(5_399_000_000, "JPY", "¥5,399")))
        assertEquals("¥450", PriceText.perMonth(Price(5_400_000_000, "JPY", "¥5,400")))
    }

    @Test fun `per month keeps Play's thousands separator`() {
        assertEquals("₩4,916", PriceText.perMonth(Price(59_000_000_000, "KRW", "₩59,000")))
        assertEquals("Rp 45.750", PriceText.perMonth(Price(549_000_000_000, "IDR", "Rp 549.000")))
        assertEquals("US$1,000.00", PriceText.perMonth(Price(12_000_000_000, "USD", "US$12,000.00")))
        assertEquals("1 000,00 €", PriceText.perMonth(Price(12_000_000_000, "EUR", "12 000,00 €")))
    }

    @Test fun `per month falls back to the currency when Play's text has no digits`() {
        val text = PriceText.perMonth(Price(44_980_000, "SGD", "Free?"), Locale.US)
        assertTrue(text, text.contains("3.74"))
    }

    // ── The trial reminder ──

    @Test fun `the reminder and the card need an active trial with an end`() {
        val day = 24 * 60 * 60_000L
        val end = 100 * day
        assertNull(TrialReminder.at(null, 0))
        assertNull(TrialReminder.at(ent(true, "active", trialEndsAt = end), 0))
        assertNull(TrialReminder.at(ent(false, "trial", trialEndsAt = end), 0))
        assertNull(TrialReminder.at(ent(true, "trial"), 0))
        assertFalse(TrialReminder.showCard(null, end - day))
        assertFalse(TrialReminder.showCard(ent(true, "active", trialEndsAt = end), end - day))
        assertFalse(TrialReminder.showCard(ent(true, "trial"), end - day))
        assertTrue(TrialReminder.showCard(ent(true, "trial", trialEndsAt = end), TrialReminder.due(end)))
        assertFalse("before the reminder", TrialReminder.showCard(ent(true, "trial", trialEndsAt = end), TrialReminder.due(end) - 1))
        assertFalse("ended", TrialReminder.showCard(ent(true, "trial", trialEndsAt = end), end))
    }

    // ── Access for every read ──

    @Test fun `access - not read yet is unknown, an inactive trial is not entitled`() {
        assertEquals(Access.Unknown, Access.of(true, null))
        assertEquals(Access.Unknown, Access.of(true, Result.failure(RuntimeException())))
        assertEquals(Access.NotEntitled, Access.of(true, Result.success(null)))
        assertEquals(Access.NotEntitled, Access.of(true, Result.success(ent(false, "trial"))))
        assertEquals(Access.Trial, Access.of(true, Result.success(ent(true, "trial"))))
        assertEquals(Access.Entitled, Access.of(true, Result.success(ent(true, "grace"))))
        assertEquals(Access.Entitled, Access.of(true, Result.success(ent(true, null))))
        assertEquals(Access.Open, Access.of(false, Result.failure(RuntimeException())))
    }

    @Test fun `the paywall after onboarding - only not entitled or unknown`() {
        assertTrue(AccessRules.paywallAfterOnboarding(Access.NotEntitled))
        assertTrue(AccessRules.paywallAfterOnboarding(Access.Unknown))
        assertFalse(AccessRules.paywallAfterOnboarding(Access.Open))
        assertFalse(AccessRules.paywallAfterOnboarding(Access.Entitled))
        assertFalse(AccessRules.paywallAfterOnboarding(Access.Trial))
        assertTrue(AccessRules.pro(Access.Trial))
        assertFalse(AccessRules.pro(Access.Unknown))
    }

    // ── Your plan ──

}
