package com.lockin.android.billing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BillingRulesTest {
    private val yearlyBase = Offer("yearly", null, "tok-yearly")
    private val yearlyTrial = Offer("yearly", "trial-7d", "tok-yearly-trial", trialDays = 7)
    private val monthlyBase = Offer("monthly", null, "tok-monthly")
    private val all = listOf(yearlyTrial, yearlyBase, monthlyBase)

    // ── Offer choice ─────────────────────────────────────────────────────────────────────────────────────────

    @Test fun `yearly, trial never used - the trial offer`() {
        assertEquals(yearlyTrial, OfferChoice.choose(all, Plan.YEARLY, trialUsed = false))
    }

    @Test fun `yearly, trial used - the base plan, never the trial offer`() {
        assertEquals(yearlyBase, OfferChoice.choose(all, Plan.YEARLY, trialUsed = true))
        // Whatever order Play lists them in.
        assertEquals(yearlyBase, OfferChoice.choose(all.reversed(), Plan.YEARLY, trialUsed = true))
    }

    @Test fun `yearly, trial used, and Play lists only the trial offer - nothing rather than the trial`() {
        assertNull(OfferChoice.choose(listOf(yearlyTrial, monthlyBase), Plan.YEARLY, trialUsed = true))
    }

    @Test fun `yearly, trial unused, but Play doesn't offer the trial (not eligible) - the base plan`() {
        assertEquals(yearlyBase, OfferChoice.choose(listOf(yearlyBase, monthlyBase), Plan.YEARLY, trialUsed = false))
    }

    @Test fun `monthly - its own trial offer when Play lists one and the trial is unused, else the base plan`() {
        assertEquals(monthlyBase, OfferChoice.choose(all, Plan.MONTHLY, trialUsed = false))
        val monthlyTrial = Offer("monthly", "trial-7d", "tok-monthly-trial", trialDays = 7)
        assertEquals(monthlyTrial, OfferChoice.choose(all + monthlyTrial, Plan.MONTHLY, trialUsed = false))
        assertEquals(monthlyBase, OfferChoice.choose(all + monthlyTrial, Plan.MONTHLY, trialUsed = true))
        // Any other offer is never picked over the base plan.
        val promo = Offer("monthly", "promo", "tok-promo")
        assertEquals(monthlyBase, OfferChoice.choose(listOf(promo, monthlyBase), Plan.MONTHLY, trialUsed = false))
    }

    @Test fun `a trial offer without its 7 free days is never sold as one`() {
        val short = Offer("yearly", "trial-7d", "tok-3", trialDays = 3)
        assertEquals(yearlyBase, OfferChoice.choose(listOf(short, yearlyBase), Plan.YEARLY, trialUsed = false))
    }

    @Test fun `unknown offers on yearly are never chosen`() {
        val promo = Offer("yearly", "promo-50", "tok-promo")
        assertEquals(yearlyBase, OfferChoice.choose(listOf(promo, yearlyBase), Plan.YEARLY, trialUsed = true))
        assertEquals(yearlyBase, OfferChoice.choose(listOf(promo, yearlyBase), Plan.YEARLY, trialUsed = false))
    }

    @Test fun `no offers at all - nothing`() {
        assertNull(OfferChoice.choose(emptyList(), Plan.YEARLY, trialUsed = false))
        assertNull(OfferChoice.choose(listOf(yearlyTrial, yearlyBase), Plan.MONTHLY, trialUsed = false))
    }

    // ── Entitlement gate ─────────────────────────────────────────────────────────────────────────────────────

    private fun ent(active: Boolean, source: String = "play", trialUsed: Boolean = false) =
        Entitlement(active, source, if (active) "active" else "expired", "yearly", trialUsed, null)

    @Test fun `gate - active from any source blocks, with the source`() {
        for (source in listOf("play", "stripe", "legacy")) {
            assertEquals(Gate.AlreadyActive(source), Gate.of(true, "u", Result.success(ent(true, source))))
        }
    }

    @Test fun `gate - none, or inactive, allows`() {
        assertEquals(Gate.Allowed, Gate.of(true, "u", Result.success(null)))
        assertEquals(Gate.Allowed, Gate.of(true, "u", Result.success(ent(false))))
    }

    @Test fun `gate - disabled, signed out, or an unreadable entitlement never allow`() {
        assertEquals(Gate.Disabled, Gate.of(false, "u", Result.success(null)))
        assertEquals(Gate.SignedOut, Gate.of(true, null, Result.success(null)))
        assertEquals(Gate.SignedOut, Gate.of(true, " ", Result.success(null)))
        assertEquals(Gate.Unknown, Gate.of(true, "u", Result.failure(RuntimeException("offline"))))
    }

    // ── Parsing and the account id ──────────────────────────────────────────────────────────────────────────

    @Test fun `entitlement parses the server's map, tolerating missing fields`() {
        val e = Entitlement.from(mapOf(
            "active" to true, "source" to "stripe", "status" to "trial", "plan" to "yearly",
            "trialUsed" to true, "currentPeriodEnd" to 1_800_000_000_000L, "updatedAt" to 1L,
        ))!!
        assertEquals(Entitlement(true, "stripe", "trial", "yearly", true, 1_800_000_000_000L), e)
        assertEquals(false, Entitlement.from(mapOf("active" to false))!!.trialUsed)
        assertNull(Entitlement.from(null))
        assertNull(Entitlement.from("active"))
        assertNull(Entitlement.from(mapOf("active" to "true")))
    }

    @Test fun `obfuscated account id is the SHA-256 hex of the uid, same as the server's sha256Hex`() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", obfuscatedAccountId("abc"))
        val id = obfuscatedAccountId("kX9u2Q7wYbRZt3fP0aLmN4sVcE81")
        assertEquals(64, id.length)
        assertTrue(id.all { it in '0'..'9' || it in 'a'..'f' })
    }
}
