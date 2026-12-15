package com.lockin.android.billing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/** The paywall's pure rules: the gate, the offer and copy, the reminder time, the subscription line. */
class PaywallTest {
    private val sgd = Locale("en", "SG")
    private val yearlyPrice = Price(44_980_000, "SGD", "S$44.98")
    private val monthlyPrice = Price(7_980_000, "SGD", "S$7.98")
    private val yearlyBase = Offer("yearly", null, "tok-y", yearlyPrice)
    private val yearlyTrial = Offer("yearly", "trial-7d", "tok-yt", yearlyPrice, trialDays = 7)
    private val monthlyBase = Offer("monthly", null, "tok-m", monthlyPrice)
    private val all = listOf(yearlyBase, yearlyTrial, monthlyBase)

    private fun ent(active: Boolean, status: String, plan: String = "yearly", source: String = "play", trialEndsAt: Long? = null, end: Long? = null) =
        Entitlement(active, source, status, plan, trialUsed = status == "trial", currentPeriodEnd = end, trialEndsAt = trialEndsAt)

    // ── What the paywall may promise ──

    @Test fun `the free week is promised only after a read that says it's unused`() {
        assertFalse(PaywallCopy.trialUsed(Result.success(null)))
        assertFalse(PaywallCopy.trialUsed(Result.success(ent(false, "expired").copy(trialUsed = false))))
        assertTrue(PaywallCopy.trialUsed(Result.success(ent(false, "expired").copy(trialUsed = true))))
        assertTrue("before the first read", PaywallCopy.trialUsed(null))
        assertTrue("read failed", PaywallCopy.trialUsed(Result.failure(IllegalStateException("offline"))))
        val m = PaywallCopy.build(all, PaywallCopy.trialUsed(Result.failure(IllegalStateException("offline"))), Plan.YEARLY, sgd)
        assertFalse(m.trial)
        assertEquals("Subscribe", OfferCopy.button(m))
    }

    // ── The gate ──

    @Test fun `entitled, trial and legacy have Pro`() {
        for (e in listOf(ent(true, "active"), ent(true, "trial"), ent(true, "active", "legacy", "legacy"), ent(true, "grace"), ent(true, "canceled"))) {
            val a = Access.of(true, Result.success(e))
            assertTrue("$e -> $a", AccessRules.pro(a))
        }
        assertEquals(Access.Trial, Access.of(true, Result.success(ent(true, "trial"))))
        assertEquals(Access.Entitled, Access.of(true, Result.success(ent(true, "active", "legacy", "legacy"))))
    }

    @Test fun `expired, on hold, never subscribed and signed out get the free version`() {
        for (r in listOf(Result.success(ent(false, "expired")), Result.success(ent(false, "on_hold")), Result.success<Entitlement?>(null))) {
            val a = Access.of(true, r)
            assertEquals(Access.NotEntitled, a)
            assertFalse(AccessRules.pro(a))
        }
    }

    @Test fun `a failed or missing read gets the free version, never a blocked session`() {
        for (a in listOf(Access.of(true, Result.failure(RuntimeException("offline"))), Access.of(true, null))) {
            assertEquals(Access.Unknown, a)
            assertFalse(AccessRules.pro(a))
            assertTrue("a running session still finishes", AccessRules.canFinishRunning(a))
            assertTrue("history stays readable", AccessRules.canReadHistory(a))
        }
    }

    @Test fun `a running session always finishes and history stays readable, whatever the access`() {
        for (a in Access.entries) { assertTrue(AccessRules.canFinishRunning(a)); assertTrue(AccessRules.canReadHistory(a)) }
    }

    @Test fun `billing off - everything open, no paywall`() {
        for (r in listOf(null, Result.failure<Entitlement?>(RuntimeException()), Result.success<Entitlement?>(null))) {
            val a = Access.of(false, r)
            assertEquals(Access.Open, a); assertTrue(AccessRules.pro(a)); assertFalse(AccessRules.paywallAfterOnboarding(a))
        }
    }

    // ── The offer and the copy ──

    @Test fun `trial available - yearly preselected, start my free week`() {
        val m = PaywallCopy.build(all, trialUsed = false, selected = Plan.YEARLY, locale = sgd)
        assertTrue(m.trial)
        assertEquals("tok-yt", m.yearly!!.offer.offerToken)
        assertEquals("S$44.98", m.yearly!!.price)
        assertEquals("S$7.98", m.monthly!!.price)
        assertEquals("Start my free week", OfferCopy.button(m))
    }

    @Test fun `trial used - the yearly base plan, subscribe`() {
        val m = PaywallCopy.build(all, trialUsed = true, selected = Plan.YEARLY, locale = sgd)
        assertFalse(m.trial); assertEquals("tok-y", m.yearly!!.offer.offerToken)
        assertEquals("Subscribe", OfferCopy.button(m))
    }

    @Test fun `monthly picked, no trial offer on it - subscribe`() {
        val m = PaywallCopy.build(all, trialUsed = false, selected = Plan.MONTHLY, locale = sgd)
        assertFalse(m.trial); assertEquals("tok-m", m.monthly!!.offer.offerToken); assertEquals("Subscribe", OfferCopy.button(m))
    }

    @Test fun `play offers no trial offer - subscribe, never a promised trial`() {
        val m = PaywallCopy.build(listOf(yearlyBase, monthlyBase), trialUsed = false, selected = Plan.YEARLY, locale = sgd)
        assertFalse(m.trial); assertEquals("Subscribe", OfferCopy.button(m))
    }

    @Test fun `prices only come from play - none listed, none shown`() {
        val m = PaywallCopy.build(emptyList(), trialUsed = false, selected = Plan.YEARLY)
        assertTrue(m.unavailable); assertNull(m.yearly); assertNull(m.monthly)
        val noPrice = PaywallCopy.build(listOf(Offer("yearly", null, "t")), false, Plan.YEARLY)
        assertTrue("an offer without a Play price is not shown", noPrice.unavailable)
    }

    @Test fun `no countdowns, no fake discounts, no pressure anywhere in the copy`() {
        val texts = buildList {
            for (used in listOf(true, false)) for (p in Plan.entries) {
                val m = PaywallCopy.build(all, used, p, sgd)
                add(OfferCopy.button(m))
            }
            add(NotebookSafeCopy.TITLE); add(NotebookSafeCopy.SAVED); add(NotebookSafeCopy.SIGN_IN_TO_SAVE)
            add(TrialReminder.text("Monday 14 December 2026", "yearly", "S$44.98", 200))
        }
        val banned = Regex("""(?i)(\d+\s*%|off\b|save|discount|deal|limited|hurry|only \d+ left|expires in|ends in \d+:\d|last chance)""")
        for (t in texts) assertFalse("\"$t\" sells by pressure", banned.containsMatchIn(t))
    }

    @Test fun `per month is written like play wrote the yearly price`() {
        assertEquals("S$3.74", PriceText.perMonth(yearlyPrice))
        assertEquals("3,74 €", PriceText.perMonth(Price(44_980_000, "EUR", "44,98 €")))
        assertEquals("¥450", PriceText.perMonth(Price(5_400_000_000, "JPY", "¥5,400")))
        assertEquals("US$4.16", PriceText.perMonth(Price(49_990_000, "USD", "US$49.99")))
    }


    @Test fun `play periods`() {
        assertEquals(7, PlayPeriod.days("P7D")); assertEquals(7, PlayPeriod.days("P1W")); assertEquals(0, PlayPeriod.days("bogus"))
    }

    // ── The reminder ──

    private val day = 24 * 60 * 60_000L

    @Test fun `the reminder is 2 days after the trial starts`() {
        // Day 1001 since 1970 is a Thursday (28 Sep 1972): ends the next Thursday; from Saturday, Mon-Wed are left.
        val start = 1_001 * day
        val e = ent(true, "trial", trialEndsAt = start + 7 * day)
        assertEquals(start + 2 * day, TrialReminder.at(e, start))
        assertEquals("missed: as soon as possible", start + 6 * day + 60_000, TrialReminder.at(e, start + 6 * day))
        assertNull("already sent this week", TrialReminder.at(e, start, sentFor = start + 7 * day))
        assertNull("over", TrialReminder.at(e, start + 7 * day))
        assertNull("not in a trial", TrialReminder.at(ent(true, "active", trialEndsAt = start + 7 * day), start))
        assertNull("no end", TrialReminder.at(ent(true, "trial"), start))
    }

    @Test fun `the Focus card shows from the reminder until the trial ends`() {
        val start = 1_001 * day
        val e = ent(true, "trial", trialEndsAt = start + 7 * day)
        assertFalse(TrialReminder.showCard(e, start + 2 * day - 1))
        assertTrue(TrialReminder.showCard(e, start + 2 * day))
        assertTrue(TrialReminder.showCard(e, start + 7 * day - 1))
        assertFalse(TrialReminder.showCard(e, start + 7 * day))
        assertFalse(TrialReminder.showCard(null, start + 5 * day))
    }

    @Test fun `the reminder text - end date, the price that starts, how to cancel`() {
        assertEquals("Your free week ends on Monday 14 December 2026. Then Lock-In Yearly starts at S$44.98 a year. To cancel before then: Manage in Google Play. You've locked in 3 h 20 m so far.", TrialReminder.text("Monday 14 December 2026", "yearly", "S$44.98", 200))
        assertEquals(
            "Your free week ends on Monday 14 December 2026. Then Lock-In Monthly starts at S$7.98 a month. To cancel before then: Manage in Google Play. You've locked in 3 h 20 m so far.",
            TrialReminder.text("Monday 14 December 2026", "monthly", "S$7.98", 200),
        )
        assertEquals("no price kept: where to see it", "Lock-In Yearly starts at the price shown in Google Play", TrialReminder.charge("yearly", null))
        val end = java.time.ZonedDateTime.of(2026, 12, 14, 10, 0, 0, 0, java.time.ZoneId.of("Asia/Singapore")).toInstant().toEpochMilli()
        assertEquals("Monday 14 December 2026", TrialReminder.endDate(end, java.time.ZoneId.of("Asia/Singapore"), java.util.Locale.UK))
    }

    @Test fun `the prices Play listed are kept per base plan`() {
        val kept = PlanPrices.encode(all)
        assertEquals("S$44.98", PlanPrices.of(kept, "yearly"))
        assertEquals("S$7.98", PlanPrices.of(kept, "monthly"))
        assertNull(PlanPrices.of(null, "yearly"))
        assertNull(PlanPrices.encode(emptyList()))
    }

    // ── Settings and the notebook ──

    @Test fun `subscription lines`() {
        val d: (Long) -> String = { "D$it" }
        assertEquals(SubscriptionInfo("Yearly", "Free trial", "Trial ends D7"), SubscriptionCopy.info(ent(true, "trial", trialEndsAt = 7), Access.Trial, d))
        assertEquals(SubscriptionInfo("Monthly", "Active", "Renews D9"), SubscriptionCopy.info(ent(true, "active", "monthly", end = 9), Access.Entitled, d))
        assertEquals("Early supporter", SubscriptionCopy.info(ent(true, "active", "legacy", "legacy"), Access.Entitled, d).plan)
        assertEquals("Expired", SubscriptionCopy.info(ent(false, "expired", end = 3), Access.NotEntitled, d).status)
        assertEquals("Not subscribed", SubscriptionCopy.info(null, Access.NotEntitled, d).status)
        assertEquals("Couldn't check right now", SubscriptionCopy.info(null, Access.Unknown, d).status)
    }

    @Test fun `notebook line`() {
        assertEquals("Your sessions are kept in your account, next to your laptop's.", NotebookSafeCopy.saved(signedIn = true))
        assertEquals("Sign in to keep your sessions in your account, next to your laptop's.", NotebookSafeCopy.saved(signedIn = false))
    }

    @Test fun `manage link is the play subscriptions page`() {
        assertEquals("https://play.google.com/store/account/subscriptions?sku=lockin_pro&package=com.lockin.android", manageSubscriptionUrl("com.lockin.android"))
    }
}
