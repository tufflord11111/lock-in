package com.lockin.android.billing

import android.content.Context
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.datastore.preferences.core.edit
import androidx.test.core.app.ApplicationProvider
import com.lockin.android.data.AppKeys
import com.lockin.android.data.AppPrefs
import com.lockin.android.store
import com.lockin.android.ui.theme.NotebookTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Billing follows the server's switch (/config/paywall/enabled, only a literal true is on) and keeps the last
 * entitlement the server sent, so a paying account offline stays unlocked and never sees the sales screen. Same rules
 * as desktop (parsePaywallEnabled, startGate, trialUsedFor). FakeBilling stands in for Play and the server.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h740dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BillingSwitchTest {
    @get:Rule val compose = createComposeRule()
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private val active = Entitlement(true, "play", "active", "yearly", trialUsed = true, currentPeriodEnd = 2_000_000_000_000)
    private val fakeAccount = obfuscatedAccountId(FakeBilling.UID)

    @Before fun clean() {
        runBlocking { context.store.edit { it.clear() } }
        Billing.resetForTest(enabled = true, switch = null)
    }

    @After fun off() = Billing.resetForTest(enabled = false)

    /** A fresh start of the app (nothing read this run) on [s], with what the phone kept from earlier runs. */
    private fun launch(s: FakeBilling.Scenario) = runBlocking {
        AppPrefs.setFakeBilling(context, true)
        AppPrefs.setFakeBillingScenario(context, s.name)
        val p = context.store.data.first()
        Billing.resetForTest(
            enabled = true, switch = null,
            switchCachedValue = p[AppKeys.BILLING_SWITCH],
            cache = CachedEntitlement.decode(p[AppKeys.ENTITLEMENT_CACHE]),
        )
        Billing.configure(context)
        Billing.refresh(context)
    }

    // The switch

    @Test fun `switch - only a literal true is on`() {
        assertTrue(PaywallSwitch.parse(true))
        for (v in listOf(false, null, "true", 1, 1L, mapOf("enabled" to true))) assertFalse("$v", PaywallSwitch.parse(v))
        // The build flag is under it: a release with billing compiled out stays off whatever the server says.
        assertFalse(PaywallSwitch.on(false, Result.success(true), true))
        // No answer: the last one heard; never heard: off.
        assertTrue(PaywallSwitch.on(true, null, true))
        assertTrue(PaywallSwitch.on(true, Result.failure(EntitlementOffline()), true))
        assertFalse(PaywallSwitch.on(true, Result.failure(EntitlementOffline()), null))
        // A live answer beats the cache, both ways.
        assertFalse(PaywallSwitch.on(true, Result.success(false), true))
        assertTrue(PaywallSwitch.on(true, Result.success(true), false))
    }

    @Test fun `switch off - everything open, no entitlement read, no paywall in first run`() {
        launch(FakeBilling.Scenario.SwitchOff)
        assertFalse(Billing.enabled)
        assertEquals(Access.Open, Billing.access())
        assertTrue(runBlocking { Billing.hasPro(context) })
        assertNull("no entitlement read with the switch off", Billing.read.value)
        assertFalse(Billing.state.value.on)
        assertEquals(false, runBlocking { context.store.data.first()[AppKeys.BILLING_SWITCH] })
    }

    @Test fun `switch on - billing follows the entitlement`() {
        launch(FakeBilling.Scenario.New)
        assertTrue(Billing.enabled)
        assertEquals(Access.NotEntitled, Billing.access())
        assertFalse(runBlocking { Billing.hasPro(context) })
        assertTrue(Billing.state.value.on)
        assertEquals(true, runBlocking { context.store.data.first()[AppKeys.BILLING_SWITCH] })
        launch(FakeBilling.Scenario.Active)
        assertEquals(Access.Entitled, Billing.access())
    }

    @Test fun `switch turned off later - a cached on gives way to the live answer`() {
        launch(FakeBilling.Scenario.New)
        assertTrue(Billing.enabled)
        launch(FakeBilling.Scenario.SwitchOff)
        assertEquals(Access.Open, Billing.access())
    }

    // Offline

    @Test fun `offline with a cached active - stays unlocked, never the sales screen`() {
        launch(FakeBilling.Scenario.Active)
        // What the server sent is kept: the uid's hash and the entitlement's fields, nothing else.
        val kept = runBlocking { context.store.data.first()[AppKeys.ENTITLEMENT_CACHE] }!!
        assertEquals(CachedEntitlement(fakeAccount, Billing.read.value!!.getOrNull()), CachedEntitlement.decode(kept))
        assertFalse("never the raw uid", kept.contains(FakeBilling.UID))

        launch(FakeBilling.Scenario.Offline)
        assertTrue("the switch as last heard", Billing.enabled)
        assertTrue(Billing.read.value!!.isOffline())
        assertEquals(Access.Entitled, Billing.access())
        assertTrue(runBlocking { Billing.hasPro(context) })
        assertTrue(AccessRules.pro(Billing.access()))
        assertFalse("no paywall after onboarding", AccessRules.paywallAfterOnboarding(Billing.access()))
    }

    @Test fun `offline with a cached free week - still the free week, and no second one promised`() {
        launch(FakeBilling.Scenario.TrialDay5)
        launch(FakeBilling.Scenario.Offline)
        assertEquals(Access.Trial, Billing.access())
        assertTrue(Billing.trialUsed())
    }

    @Test fun `offline with nothing cached - never heard of the switch is off`() {
        launch(FakeBilling.Scenario.Offline)
        assertFalse(Billing.enabled)
        assertEquals(Access.Open, Billing.access())
    }

    @Test fun `offline with nothing cached for this account - unknown, the free version, no free week promised`() {
        // The switch was heard on, but no entitlement was ever kept for this account.
        runBlocking { context.store.edit { it[AppKeys.BILLING_SWITCH] = true } }
        launch(FakeBilling.Scenario.Offline)
        assertTrue(Billing.enabled)
        assertEquals(Access.Unknown, Billing.access())
        assertFalse(runBlocking { Billing.hasPro(context) })
        assertTrue("never promise the free week on nothing", Billing.trialUsed())
        assertTrue(PaywallCopy.trialUsed(null, null))
        assertTrue("a running session still finishes", AccessRules.canFinishRunning(Billing.access()))
    }

    @Test fun `another account's cache never speaks for this one`() {
        val other = CachedEntitlement(obfuscatedAccountId("someone-else"), active)
        assertNull(CachedEntitlement.forAccount(other, fakeAccount))
        assertNull("signed out", CachedEntitlement.forAccount(other, null))
        assertEquals(Access.Unknown, Access.of(true, Result.failure(EntitlementOffline()), CachedEntitlement.forAccount(other, fakeAccount)))
    }

    // A failed read (the server answered with a refusal, or nonsense): never the cache

    @Test fun `a failed read - unknown even with a cached active, and no free week promised`() {
        launch(FakeBilling.Scenario.Active)
        launch(FakeBilling.Scenario.ReadFails)
        assertTrue(Billing.read.value!!.isFailure)
        assertFalse(Billing.read.value!!.isOffline())
        assertEquals(Access.Unknown, Billing.access())
        assertFalse(runBlocking { Billing.hasPro(context) })
        assertTrue(Billing.trialUsed())
        // Pure: an unused trial in the cache is never promised after a failure either.
        val unused = CachedEntitlement(fakeAccount, Entitlement(false, null, null, null, trialUsed = false, currentPeriodEnd = null))
        assertTrue(PaywallCopy.trialUsed(Result.failure(IllegalStateException()), unused))
        assertFalse("offline, the cache's unused trial stands", PaywallCopy.trialUsed(Result.failure(EntitlementOffline()), unused))
        assertTrue("a cached 'none' promises nothing", PaywallCopy.trialUsed(null, CachedEntitlement(fakeAccount, null)))
    }

    @Test fun `unknown access shows try again, never the plans`() {
        compose.setContent {
            NotebookTheme {
                NotebookSafeScreen(
                    NotebookSafeCopy.SAVED, busy = false, showParrot = false,
                    actions = PaywallActions({}, {}, {}, {}, {}, {}), onRetry = {}, onBack = {},
                )
            }
        }
        compose.onNodeWithText(NotebookSafeCopy.TRY_AGAIN).assertExists()
        compose.onNodeWithText(NotebookSafeCopy.CANT_CHECK).assertExists()
        compose.onNodeWithText("Yearly", substring = true).assertDoesNotExist()
        compose.onNodeWithText(PaywallCopy.UNAVAILABLE).assertDoesNotExist()
    }

    // The cache itself

    @Test fun `the cache round-trips and refuses anything it didn't write`() {
        val full = CachedEntitlement(fakeAccount, Entitlement(true, "stripe", "trial", "yearly", true, 5L, trialEndsAt = 6L))
        assertEquals(full, CachedEntitlement.decode(full.encode()))
        val sparse = CachedEntitlement(fakeAccount, Entitlement(false, null, null, null, false, null))
        assertEquals(sparse, CachedEntitlement.decode(sparse.encode()))
        assertEquals(CachedEntitlement(fakeAccount, null), CachedEntitlement.decode(CachedEntitlement(fakeAccount, null).encode()))
        for (bad in listOf(null, "", "v2|a|none", "v1||none", "v1|a|e|2|||||||", "v1|a|e|1", "garbage")) assertNull(bad, CachedEntitlement.decode(bad))
    }

    @Test fun `deleting the account forgets its entitlement`() {
        launch(FakeBilling.Scenario.Active)
        runBlocking { AppPrefs.afterAccountDeleted(context, clearSessions = false) }
        assertNull(runBlocking { context.store.data.first()[AppKeys.ENTITLEMENT_CACHE] })
    }
}
