package com.lockin.android.billing

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import com.lockin.android.Alarms
import com.lockin.android.Keys
import com.lockin.android.Session
import com.lockin.android.data.AppKeys
import com.lockin.android.data.GuardStore
import com.lockin.android.data.OnboardingKeys
import com.lockin.android.data.schedules
import com.lockin.android.domain.FreeCopy
import com.lockin.android.domain.HomeCopy06
import com.lockin.android.domain.Schedule
import com.lockin.android.store
import com.lockin.android.ui.AppNav
import kotlinx.coroutines.flow.first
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
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

private val context get() = RuntimeEnvironment.getApplication()
private val FOUR = setOf("com.google.android.youtube", "com.instagram.android", "com.zhiliaoapp.musically", "com.zzz.game")
private const val M = 60_000L

private fun prefs(): Preferences = runBlocking { context.store.data.first() }

private fun account(s: FakeBilling.Scenario) = runBlocking {
    com.google.firebase.FirebaseApp.initializeApp(context)
    Billing.resetForTest(enabled = true)
    context.store.edit {
        it.clear()
        it[OnboardingKeys.DONE] = true
        it[AppKeys.SHOW_PARROT] = false
        it[AppKeys.FAKE_BILLING] = true
        it[AppKeys.FAKE_BILLING_SCENARIO] = s.name
        it[Keys.BLOCKLIST] = FOUR
    }
    Billing.refresh(context)
    org.robolectric.Shadows.shadowOf(context.getSystemService(android.app.AppOpsManager::class.java))
        .setMode(android.app.AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), context.packageName, android.app.AppOpsManager.MODE_ALLOWED)
    org.robolectric.shadows.ShadowSettings.setCanDrawOverlays(true)
}

/** The free version in the engine: whatever starts a session gets the same limits (RULES F1-F7). */
@RunWith(RobolectricTestRunner::class)
class FreeSessionTest {
    @After fun off() = Billing.resetForTest(enabled = false)

    private fun start(min: Int) = runBlocking { Session.start(context, min * M) }

    @Test fun `free - 25 min, 3 apps, this phone only`() {
        account(FakeBilling.Scenario.Expired)
        assertTrue(start(50))
        val p = prefs()
        assertEquals(25 * M, p[Keys.LENGTH_MS])
        assertEquals(25 * M, p[Keys.DEADLINE]!! - p[Keys.SEGMENT_START]!!)
        assertEquals(setOf("com.google.android.youtube", "com.instagram.android", "com.zhiliaoapp.musically"), p[Keys.FREE_APPS])
        assertEquals("the list itself is kept", FOUR, p[Keys.BLOCKLIST])
        assertNull(p[Keys.SHARED_ID])
    }

    @Test fun `free - one session a day, then refused`() {
        account(FakeBilling.Scenario.Expired)
        assertTrue(start(25))
        val now = System.currentTimeMillis()
        runBlocking {
            Session.clear(context)
            context.store.edit {
                it[Keys.LOG] = setOf(com.lockin.android.domain.SessionEntry("s1", now, now - 1_000, 25 * M, 25 * M, "complete").encode())
            }
        }
        assertNull("gone with the session", prefs()[Keys.FREE_APPS])
        assertFalse(start(25))
        assertNull(prefs()[Keys.DEADLINE])
    }

    @Test fun `with a plan - the whole length and the whole list, again and again`() {
        for (s in listOf(FakeBilling.Scenario.Active, FakeBilling.Scenario.TrialDay5, FakeBilling.Scenario.SwitchOff)) {
            account(s)
            repeat(2) {
                assertTrue(s.name, start(50))
                assertEquals(50 * M, prefs()[Keys.LENGTH_MS])
                assertNull(prefs()[Keys.FREE_APPS])
                val now = System.currentTimeMillis()
                runBlocking {
                    Session.clear(context)
                    context.store.edit { p -> p[Keys.LOG] = setOf(com.lockin.android.domain.SessionEntry("s1", now, now - 1_000, 50 * M, 50 * M, "complete").encode()) }
                }
            }
        }
    }

    @Test fun `couldn't check - the free session still starts`() {
        account(FakeBilling.Scenario.ReadFails)
        assertEquals(Access.Unknown, Billing.access())
        assertTrue(start(50))
        assertEquals(25 * M, prefs()[Keys.LENGTH_MS])
    }

    /** A schedule that is on now with two hours left, whatever the time (one ending at midnight wouldn't start just before it). */
    private fun onNow(): Schedule {
        val m = java.time.LocalTime.now().let { it.hour * 60 + it.minute }
        return Schedule("s", (1..7).toSet(), (m + 23 * 60) % (24 * 60), (m + 2 * 60) % (24 * 60), enabled = true)
    }

    @Test fun `free - a schedule that is on doesn't start, and is kept`() {
        val all = onNow()
        for ((s, starts) in listOf(FakeBilling.Scenario.Expired to false, FakeBilling.Scenario.Active to true)) {
            account(s)
            runBlocking { GuardStore.setSchedules(context, listOf(all)); Alarms.fire(context, exact = true) }
            assertEquals(s.name, starts, prefs()[Keys.DEADLINE] != null)
            assertEquals(listOf(all), prefs().schedules())
        }
    }

    @Test fun `fake billing off again - nothing the fake said is left`() {
        account(FakeBilling.Scenario.New)
        runBlocking {
            Billing.refresh(context)
            assertEquals(true, prefs()[AppKeys.BILLING_SWITCH])
            context.store.edit { it[AppKeys.FAKE_BILLING] = false }
            Billing.configure(context)
        }
        assertFalse("billing was only on in the fake", Billing.enabled)
        assertEquals(Access.Open, Billing.access())
        assertNull(prefs()[AppKeys.BILLING_SWITCH])
        assertNull(prefs()[AppKeys.ENTITLEMENT_CACHE])
    }

    @Test fun `a schedule due as another session ends waits for it, and one in the middle of a session is skipped`() {
        account(FakeBilling.Scenario.Active)
        val all = onNow()
        runBlocking { GuardStore.setSchedules(context, listOf(all)) }
        assertTrue(start(25))
        val first = prefs()[Keys.DEADLINE]
        runBlocking { Alarms.fire(context, exact = true) }
        assertEquals("25 min left: not touched", first, prefs()[Keys.DEADLINE])
        // Its time is up, and nothing has ended it yet.
        val ending = android.os.SystemClock.elapsedRealtime()
        runBlocking {
            context.store.edit { it[Keys.DEADLINE] = ending }
            Alarms.fire(context, exact = true)
        }
        val p = prefs()
        assertTrue("the schedule's own session runs", p[Keys.DEADLINE]!! > ending)
        assertEquals("the one before it counts as done", 1, p[Keys.LOG]?.size)
    }
}

/** The free version on screen: nothing in the way of the free session, the sheet on a tapped Pro feature. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h740dp")
class FreeModeUiTest {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    @Before fun up() = account(FakeBilling.Scenario.Expired)
    @After fun off() = Billing.resetForTest(enabled = false)

    private fun shown(t: String) = compose.onAllNodesWithText(t).fetchSemanticsNodes().isNotEmpty()
    private fun wait(t: String) = compose.waitUntil("waiting for \"$t\"", 20_000) { shown(t) }
    private fun open() {
        compose.setContent { AppNav(request = null, onRequestHandled = {}) }
        wait(HomeCopy06.HOLD_LOCK_IN)
    }
    private fun hold() = compose.onNodeWithContentDescription(HomeCopy06.HOLD_LOCK_IN).performSemanticsAction(SemanticsActions.OnLongClick)

    @Test fun `the free session starts with nothing in the way, the second hold opens the sheet`() {
        open()
        hold()
        compose.waitUntil(20_000) { prefs()[Keys.DEADLINE] != null }
        assertFalse(shown(FreeCopy.SESSION_TITLE)); assertFalse(shown(OfferCopy.TITLE))
        val now = System.currentTimeMillis()
        runBlocking {
            Session.clear(context)
            context.store.edit { it[Keys.LOG] = setOf(com.lockin.android.domain.SessionEntry("s1", now, now - 1_000, 25 * M, 25 * M, "complete").encode()) }
        }
        wait(HomeCopy06.HOLD_LOCK_IN)
        hold()
        wait(FreeCopy.SESSION_TITLE)
        assertNull(prefs()[Keys.DEADLINE])
        compose.onNodeWithText(FreeCopy.SEE_PLANS).performClick()
        wait(OfferCopy.TITLE)
    }

    @Test fun `schedules stay, marked paused, and a tap opens the sheet`() {
        val s = Schedule("s", (1..7).toSet(), 60, 120, enabled = true)
        runBlocking { GuardStore.setSchedules(context, listOf(s)) }
        open()
        compose.onAllNodesWithText("Plan")[0].performClick()
        wait(FreeCopy.PAUSED)
        compose.onNodeWithContentDescription("Schedule on").performClick()
        wait(FreeCopy.SCHEDULES_TITLE)
        compose.onNodeWithText(FreeCopy.NOT_NOW).performClick()
        compose.waitUntil(5_000) { !shown(FreeCopy.SCHEDULES_TITLE) }
        assertEquals(listOf(s), prefs().schedules())
        assertNotNull(compose.onNode(hasText("Free sessions block", substring = true)).fetchSemanticsNode())
    }
}
