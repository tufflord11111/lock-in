package com.lockin.android.billing

import android.app.AlarmManager
import android.content.Context
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.lockin.android.data.AppPrefs
import com.lockin.android.ui.theme.NotebookTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The app's gate, with FakeBilling standing in for Play and the server. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BillingGateTest {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before fun on() = Billing.resetForTest(enabled = true)
    @After fun off() = Billing.resetForTest(enabled = false)

    private fun account(s: FakeBilling.Scenario) = runBlocking {
        AppPrefs.setFakeBilling(context, true)
        AppPrefs.setFakeBillingScenario(context, s.name)
        Billing.configure(context)
        Billing.refresh(context)
    }

    @Test fun `Pro - yes when entitled or in the free week, no when lapsed, new, or the read fails`() {
        val want = mapOf(
            FakeBilling.Scenario.Active to true,
            FakeBilling.Scenario.TrialDay5 to true,
            FakeBilling.Scenario.Expired to false,
            FakeBilling.Scenario.New to false,
            FakeBilling.Scenario.TrialUsed to false,
            FakeBilling.Scenario.ReadFails to false,
        )
        for ((s, yes) in want) {
            account(s)
            assertEquals(s.name, yes, runBlocking { Billing.hasPro(context) })
        }
        account(FakeBilling.Scenario.ReadFails)
        assertEquals(Access.Unknown, Billing.access())
        assertTrue("a running session still finishes", AccessRules.canFinishRunning(Billing.access()))
    }

    @Test fun `billing off - always yes, no read`() {
        Billing.resetForTest(enabled = false)
        assertTrue(runBlocking { Billing.hasPro(context) })
        assertEquals(Access.Open, Billing.access())
    }

    @Test fun `start my 7 free days - the fake purchase starts the trial and sets the reminder`() {
        account(FakeBilling.Scenario.New)
        var trial: Boolean? = null
        compose.setContent {
            NotebookTheme { OfferRoute(OfferWeek(null, null), signedIn = false, showParrot = false, plan = Plan.YEARLY, onPlan = {}, onSignIn = {}, onBought = { trial = it }, onClose = {}) }
        }
        compose.waitUntil(5_000) { compose.onAllNodes(androidx.compose.ui.test.hasText("Start my free week")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Start my free week").performClick()
        compose.waitUntil(5_000) { trial != null }
        assertEquals(true, trial)
        assertEquals(Access.Trial, Billing.access())
        val ends = Billing.read.value!!.getOrNull()!!.trialEndsAt!!
        val alarm = shadowOf(context.getSystemService(AlarmManager::class.java)).scheduledAlarms
            .firstOrNull { shadowOf(it.operation).savedIntent.action == com.lockin.android.Alarms.TRIAL }
        assertNotNull("the reminder", alarm)
        assertEquals(TrialReminder.due(ends), alarm!!.triggerAtTime)
        assertTrue("in the notice window or at the start", TrialReminder.inWindow(alarm.triggerAtTime, ends) || alarm.triggerAtTime == ends - 7 * TrialReminder.DAY_MS)
    }

    @Test fun `trial used - the paywall sells the plan, no trial`() {
        account(FakeBilling.Scenario.TrialUsed)
        compose.setContent { NotebookTheme { OfferRoute(OfferWeek(null, null), false, false, Plan.YEARLY, {}, {}, {}, {}) } }
        compose.waitUntil(5_000) { compose.onAllNodes(androidx.compose.ui.test.hasText("Subscribe")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Start my free week").assertDoesNotExist()
    }

    @Test fun `lapsed - no reminder alarm`() {
        account(FakeBilling.Scenario.Expired)
        val alarms = shadowOf(context.getSystemService(AlarmManager::class.java)).scheduledAlarms
            .filter { shadowOf(it.operation).savedIntent.action == com.lockin.android.Alarms.TRIAL }
        assertTrue(alarms.isEmpty())
        assertFalse(AccessRules.pro(Billing.access()))
        assertNull(TrialReminder.at(Billing.read.value!!.getOrNull(), System.currentTimeMillis()))
    }
}
