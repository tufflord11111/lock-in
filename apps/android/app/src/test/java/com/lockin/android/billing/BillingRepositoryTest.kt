package com.lockin.android.billing

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BillingRepositoryTest {
    private val yearlyBase = Offer("yearly", null, "tok-yearly")
    private val yearlyTrial = Offer("yearly", "trial-7d", "tok-yearly-trial", trialDays = 7)
    private val monthlyBase = Offer("monthly", null, "tok-monthly")
    private val host = object : BillingHost {}
    private val uid = "alice-uid"
    private val aliceId = obfuscatedAccountId(uid)

    private class FakePlay(var offers: List<Offer>, var owned: List<PlayPurchase> = emptyList()) : PlayBilling {
        var connected = true
        var connects = 0
        val launches = mutableListOf<Pair<Offer, String>>()
        override val updates = MutableSharedFlow<List<PlayPurchase>>(extraBufferCapacity = 8)
        override suspend fun connect(): Boolean { connects++; return connected }
        override suspend fun offers() = offers
        override fun launch(host: BillingHost, offer: Offer, obfuscatedAccountId: String): Int {
            launches += offer to obfuscatedAccountId
            return 0
        }
        override suspend fun purchases() = owned
    }

    private class FakeServer(var entitlement: Entitlement?) : EntitlementReader, PurchaseVerifier {
        var readFails = false
        val verified = mutableListOf<String>()
        var outcome: (String) -> VerifyOutcome = { VerifyOutcome.Failed("unset") }
        override suspend fun read(uid: String): Entitlement? {
            if (readFails) throw RuntimeException("offline")
            return entitlement
        }
        val displayPrices = mutableListOf<String?>()
        override suspend fun verify(purchaseToken: String, productId: String, displayPrice: String?): VerifyOutcome {
            assertEquals("lockin_pro", productId)
            verified += purchaseToken
            displayPrices += displayPrice
            return outcome(purchaseToken)
        }
    }

    private fun ent(active: Boolean, source: String = "play", trialUsed: Boolean = false, status: String? = null) =
        Entitlement(active, source, status ?: if (active) "active" else "expired", "yearly", trialUsed, null)

    private fun TestScope.repo(play: FakePlay, server: FakeServer, enabled: Boolean = true, user: String? = uid) =
        BillingRepository(enabled, play, server, server, { user }, backgroundScope)

    // ── The entitlement gate ─────────────────────────────────────────────────────────────────────────────────

    @Test fun `never launches while the server says active, from any source`() = runTest {
        for (source in listOf("play", "stripe", "legacy")) {
            for (status in listOf("trial", "active", "grace", "canceled")) {
                val play = FakePlay(listOf(yearlyTrial, yearlyBase, monthlyBase))
                val r = repo(play, FakeServer(ent(true, source, status = status)))
                for (plan in Plan.entries) {
                    assertEquals(BuyResult.Blocked(Gate.AlreadyActive(source)), r.buy(plan, host))
                }
                assertTrue("$source/$status", play.launches.isEmpty())
                assertEquals("$source/$status: not even connected", 0, play.connects)
            }
        }
    }

    @Test fun `the gate reads the server at buy time, not a stale value`() = runTest {
        val server = FakeServer(null)
        val play = FakePlay(listOf(yearlyBase, monthlyBase))
        val r = repo(play, server)
        r.refreshEntitlement()
        server.entitlement = ent(true, "stripe") // subscribed on the web since
        assertEquals(BuyResult.Blocked(Gate.AlreadyActive("stripe")), r.buy(Plan.MONTHLY, host))
        assertTrue(play.launches.isEmpty())
    }

    @Test fun `an unreadable entitlement never launches`() = runTest {
        val server = FakeServer(null).apply { readFails = true }
        val play = FakePlay(listOf(yearlyBase))
        assertEquals(BuyResult.Blocked(Gate.Unknown), repo(play, server).buy(Plan.YEARLY, host))
        assertTrue(play.launches.isEmpty())
    }

    @Test fun `disabled in release never connects or launches, and signed out never launches`() = runTest {
        val play = FakePlay(listOf(yearlyBase))
        val off = repo(play, FakeServer(null), enabled = false)
        assertEquals(BuyResult.Blocked(Gate.Disabled), off.buy(Plan.YEARLY, host))
        assertEquals(emptyList<Offer>(), off.refreshOffers())
        off.restore()
        off.start()
        assertEquals(0, play.connects)
        assertEquals(BuyResult.Blocked(Gate.SignedOut), repo(play, FakeServer(null), user = null).buy(Plan.YEARLY, host))
        assertTrue(play.launches.isEmpty())
    }

    @Test fun `a lapsed entitlement doesn't block`() = runTest {
        val play = FakePlay(listOf(yearlyBase, monthlyBase))
        assertEquals(BuyResult.Launched(monthlyBase), repo(play, FakeServer(ent(false))).buy(Plan.MONTHLY, host))
    }

    // ── Offer choice and the account id ──────────────────────────────────────────────────────────────────────

    @Test fun `yearly with trial unused launches trial-7d, with sha256(uid) as the account id`() = runTest {
        val play = FakePlay(listOf(yearlyTrial, yearlyBase, monthlyBase))
        assertEquals(BuyResult.Launched(yearlyTrial), repo(play, FakeServer(null)).buy(Plan.YEARLY, host))
        assertEquals(listOf(yearlyTrial to aliceId), play.launches)
        assertFalse("the raw uid never goes to Play", play.launches.single().second.contains(uid))
    }

    @Test fun `yearly with trialUsed launches the base plan without the trial offer`() = runTest {
        val play = FakePlay(listOf(yearlyTrial, yearlyBase, monthlyBase))
        val r = repo(play, FakeServer(ent(false, "stripe", trialUsed = true)))
        assertEquals(BuyResult.Launched(yearlyBase), r.buy(Plan.YEARLY, host))
        assertEquals("tok-yearly", play.launches.single().first.offerToken)
        assertEquals(yearlyBase, r.offerFor(Plan.YEARLY))
    }

    @Test fun `no base plan listed - no launch`() = runTest {
        val play = FakePlay(listOf(yearlyTrial))
        assertEquals(BuyResult.NoOffer, repo(play, FakeServer(ent(false, trialUsed = true))).buy(Plan.YEARLY, host))
        assertTrue(play.launches.isEmpty())
    }

    @Test fun `Play unavailable - no launch`() = runTest {
        val play = FakePlay(listOf(yearlyBase)).apply { connected = false }
        assertEquals(BuyResult.PlayUnavailable, repo(play, FakeServer(null)).buy(Plan.YEARLY, host))
        assertTrue(play.launches.isEmpty())
    }

    // ── After the purchase: paid only once the server says so ────────────────────────────────────────────────

    private val active = ent(true, "play", trialUsed = true, status = "trial")

    @Test fun `a completed purchase is paid only after verifyPlayPurchase returns an active entitlement`() =
        runTest(UnconfinedTestDispatcher()) {
            val play = FakePlay(listOf(yearlyTrial, yearlyBase))
            val server = FakeServer(null)
            var verifying = false
            val r = repo(play, server)
            server.outcome = {
                verifying = true
                assertFalse("not paid while the server is still deciding", r.isPaid)
                VerifyOutcome.Verified(active)
            }
            r.start()
            r.buy(Plan.YEARLY, host)
            assertFalse("launching isn't paying", r.isPaid)
            play.updates.emit(listOf(PlayPurchase("ptok", listOf("lockin_pro"), purchased = true, obfuscatedAccountId = aliceId)))
            assertTrue(verifying)
            assertEquals(listOf("ptok"), server.verified)
            assertTrue(r.isPaid)
            assertEquals(active, r.entitlement.value)
            assertEquals(PurchaseState.Verified, r.purchase.value)
        }

    @Test fun `a purchase the server refuses or can't verify is not paid`() = runTest(UnconfinedTestDispatcher()) {
        val play = FakePlay(listOf(yearlyBase))
        val server = FakeServer(null).apply { outcome = { VerifyOutcome.Failed("PERMISSION_DENIED") } }
        val r = repo(play, server)
        r.start()
        play.updates.emit(listOf(PlayPurchase("ptok", listOf("lockin_pro"), true, aliceId)))
        assertFalse(r.isPaid)
        assertNull(r.entitlement.value)
        assertEquals(PurchaseState.Failed("PERMISSION_DENIED"), r.purchase.value)
    }

    @Test fun `verified but not active (payment still processing) is not paid`() = runTest(UnconfinedTestDispatcher()) {
        val play = FakePlay(listOf(yearlyBase))
        val server = FakeServer(null).apply { outcome = { VerifyOutcome.Verified(ent(false, status = "expired")) } }
        val r = repo(play, server)
        r.start()
        play.updates.emit(listOf(PlayPurchase("ptok", listOf("lockin_pro"), true, aliceId)))
        assertFalse(r.isPaid)
    }

    @Test fun `a pending payment isn't sent to the server and isn't paid`() = runTest(UnconfinedTestDispatcher()) {
        val play = FakePlay(listOf(yearlyBase))
        val server = FakeServer(null)
        val r = repo(play, server)
        r.start()
        play.updates.emit(listOf(PlayPurchase("ptok", listOf("lockin_pro"), purchased = false, obfuscatedAccountId = aliceId)))
        assertTrue(server.verified.isEmpty())
        assertFalse(r.isPaid)
        assertEquals(PurchaseState.Pending, r.purchase.value)
    }

    @Test fun `server says already active elsewhere - shows that, from a fresh server read`() = runTest(UnconfinedTestDispatcher()) {
        val play = FakePlay(listOf(yearlyBase))
        val server = FakeServer(ent(true, "stripe")).apply { outcome = { VerifyOutcome.AlreadyActive("stripe") } }
        val r = repo(play, server)
        r.start()
        play.updates.emit(listOf(PlayPurchase("ptok", listOf("lockin_pro"), true, aliceId)))
        assertEquals(PurchaseState.AlreadyActive("stripe"), r.purchase.value)
        assertEquals("stripe", r.entitlement.value?.source)
    }

    @Test fun `restore verifies only this account's lockin_pro purchases`() = runTest {
        val play = FakePlay(emptyList(), owned = listOf(
            PlayPurchase("mine", listOf("lockin_pro"), true, aliceId),
            PlayPurchase("other-account", listOf("lockin_pro"), true, obfuscatedAccountId("bob-uid")),
            PlayPurchase("no-id", listOf("lockin_pro"), true, null),
            PlayPurchase("other-product", listOf("something_else"), true, aliceId),
        ))
        val server = FakeServer(null).apply { outcome = { VerifyOutcome.Verified(active) } }
        val r = repo(play, server)
        r.restore()
        assertEquals(listOf("mine"), server.verified)
        assertTrue(r.isPaid)
    }

    @Test fun `nothing Play says, by itself, makes the user paid`() = runTest(UnconfinedTestDispatcher()) {
        val play = FakePlay(listOf(yearlyBase), owned = listOf(PlayPurchase("x", listOf("lockin_pro"), true, aliceId)))
        val server = FakeServer(null).apply { outcome = { VerifyOutcome.Failed("UNAVAILABLE") } }
        val r = repo(play, server)
        r.start()
        r.restore()
        play.updates.emit(play.owned)
        assertFalse(r.isPaid)
    }

    // ── displayPrice, sent with verifyPlayPurchase ───────────────────────────────────────────────────────────

    private fun price(micros: Long, formatted: String) = Price(micros, "SGD", formatted)

    @Test fun `details loaded - displayPrice is the yearly base plan's recurring price`() = runTest(UnconfinedTestDispatcher()) {
        val play = FakePlay(listOf(
            yearlyTrial.copy(price = price(44_980_000, "S$44.98"), trialDays = 7),
            yearlyBase.copy(price = price(44_980_000, "S$44.98")),
            monthlyBase.copy(price = price(7_980_000, "S$7.98")),
        ))
        val server = FakeServer(null).apply { outcome = { VerifyOutcome.Verified(active) } }
        val r = repo(play, server)
        r.start()
        r.refreshOffers()
        r.buy(Plan.MONTHLY, host)
        play.updates.emit(listOf(PlayPurchase("ptok", listOf("lockin_pro"), purchased = true, obfuscatedAccountId = aliceId)))
        assertEquals("the yearly base plan's, whichever plan was bought", listOf<String?>("S$44.98"), server.displayPrices)
    }

    @Test fun `details not loaded - displayPrice is omitted`() = runTest {
        val play = FakePlay(emptyList(), owned = listOf(PlayPurchase("mine", listOf("lockin_pro"), true, aliceId)))
        val server = FakeServer(null).apply { outcome = { VerifyOutcome.Verified(active) } }
        repo(play, server).restore()
        assertEquals(listOf<String?>(null), server.displayPrices)
        assertEquals(mapOf("purchaseToken" to "mine", "productId" to "lockin_pro"), CallableVerifier.payload("mine", "lockin_pro", null))
        assertEquals(
            mapOf("purchaseToken" to "t", "productId" to "lockin_pro", "displayPrice" to "S$44.98"),
            CallableVerifier.payload("t", "lockin_pro", "S$44.98"),
        )
    }

    @Test fun `the recurring phase - the paid one, never the free trial`() {
        val trial = PricingPhase(0, "SGD", "Free")
        val year = PricingPhase(44_980_000, "SGD", "S$44.98")
        assertEquals(price(44_980_000, "S$44.98"), DisplayPrice.recurring(listOf(trial, year)))
        assertEquals(price(44_980_000, "S$44.98"), DisplayPrice.recurring(listOf(year)))
        assertNull("only a free phase", DisplayPrice.recurring(listOf(trial)))
        assertNull("no yearly base plan", DisplayPrice.of(listOf(monthlyBase.copy(price = price(7_980_000, "S$7.98")))))
        assertNull("a yearly base plan without a paid price", DisplayPrice.of(listOf(yearlyBase.copy(price = price(0, "Free")))))
        assertNull("the trial offer alone isn't the base plan", DisplayPrice.of(listOf(yearlyTrial.copy(price = price(44_980_000, "S$44.98")))))
    }
}
