package com.lockin.android.billing

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performSemanticsAction
import androidx.datastore.preferences.core.edit
import com.lockin.android.Keys
import com.lockin.android.data.AppKeys
import com.lockin.android.data.OnboardingKeys
import com.lockin.android.domain.HomeCopy06
import com.lockin.android.store
import com.lockin.android.ui.AppNav
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * With /config/paywall/enabled = true: holding to lock in never meets the paywall, buying needs an account
 * first, and a legacy account still works. (The rules side is checked in the database emulator, not here.)
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h740dp")
class PaywallOnChecksTest {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private val context get() = RuntimeEnvironment.getApplication()

    private val legacy = Entitlement.from(mapOf("active" to true, "plan" to "legacy", "source" to "legacy", "status" to "active", "trialUsed" to false))!!

    @Before fun setUp() {
        com.google.firebase.FirebaseApp.initializeApp(context)
    }

    @After fun tearDown() {
        Billing.resetForTest(enabled = false)
    }

    @Test fun `switch on, signed out - not entitled, so the free version, and the paywall after onboarding`() {
        val a = Access.of(enabled = true, read = Result.success(null))
        assertEquals(Access.NotEntitled, a)
        assertFalse(AccessRules.pro(a))
        assertTrue(AccessRules.paywallAfterOnboarding(a))
        // A session already running is never cut off.
        assertTrue(AccessRules.canFinishRunning(a))
    }

    @Test fun `switch on, signed out - buying is refused until there's an account`() {
        assertEquals(Gate.SignedOut, Gate.of(true, null, Result.success(null)))
    }

    @Test fun `switch on - a legacy account is entitled, can start, and is never sold to`() {
        val a = Access.of(enabled = true, read = Result.success(legacy))
        assertEquals(Access.Entitled, a)
        assertTrue(AccessRules.pro(a))
        assertFalse(AccessRules.paywallAfterOnboarding(a))
        assertEquals(Gate.AlreadyActive("legacy"), Gate.of(true, "u", Result.success(legacy)))
    }

    private fun home(read: Result<Entitlement?>) {
        // The switch as the server last said it (on), so a failed live read under Robolectric doesn't turn it off.
        Billing.resetForTest(enabled = true, read = read, switch = Result.success(true), switchCachedValue = true)
        runBlocking {
            context.store.edit {
                it.clear()
                it[OnboardingKeys.DONE] = true
                it[AppKeys.SHOW_PARROT] = false
                it[AppKeys.BILLING_SWITCH] = true
                it[Keys.BLOCKLIST] = setOf("com.example.video")
            }
        }
        // Usage access and the overlay granted, so Home goes straight to the access check.
        org.robolectric.Shadows.shadowOf(context.getSystemService(android.app.AppOpsManager::class.java))
            .setMode(android.app.AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), context.packageName, android.app.AppOpsManager.MODE_ALLOWED)
        org.robolectric.shadows.ShadowSettings.setCanDrawOverlays(true)
        compose.setContent { AppNav(request = null, onRequestHandled = {}) }
        compose.waitUntil(10_000) { compose.onAllNodesWithText(HomeCopy06.HOLD_LOCK_IN).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun `switch on, never signed in - Hold to lock in starts the session, with no paywall in the way`() {
        home(Result.success(null))
        compose.onNodeWithContentDescription(HomeCopy06.HOLD_LOCK_IN).performSemanticsAction(SemanticsActions.OnLongClick)
        compose.waitUntil(20_000) { runBlocking { context.store.data.first()[Keys.DEADLINE] } != null }
        compose.waitForIdle()
        for (t in listOf(NotebookSafeCopy.TITLE, OfferCopy.TITLE)) assertEquals(0, compose.onAllNodesWithText(t).fetchSemanticsNodes().size)
    }
}
