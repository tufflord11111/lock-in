package com.lockin.android

import android.os.SystemClock
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.edit
import com.lockin.android.cloud.SharedSession
import com.lockin.android.data.OnboardingKeys
import com.lockin.android.domain.SessionText
import com.lockin.android.ui.AppNav
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

/**
 * In the last 5 minutes (exactly 5:00 included) a fuse can't burn down before the session's end, and a shared one is
 * turned down by the account. So there's no bail-out there, local or followed: the screen says to ride it out, and
 * today's bail-out is never spent.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RideOutTest {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    private val context get() = RuntimeEnvironment.getApplication()
    private val min = 60_000L
    private val five = 5 * min

    @Before fun setUp() {
        // Billing is on in debug: these tests are about the session, so the gate stays open.
        com.lockin.android.billing.Billing.resetForTest(enabled = false)
        com.google.firebase.FirebaseApp.initializeApp(context)
        ShadowSystemClock.advanceBy(Duration.ofMinutes(60))
    }

    // ── The rule ──────────────────────────────────────────────────────────────

    @Test fun `exactly 5 minutes left is ride-it-out, a moment more isn't`() {
        assertTrue(Bailout.rideOut(five))
        assertTrue(Bailout.rideOut(3 * min))
        assertTrue(Bailout.rideOut(0))
        assertFalse(Bailout.rideOut(five + 1))
    }

    @Test fun `arming at exactly 5 minutes left is too late, even with the bail-out used`() {
        val s = ArmedSession(deadline = 100 * min, heartbeat = 0, heartbeatWall = 0, bootCount = 1, segmentStart = 0)
        assertEquals(ArmResult.TooLate, Bailout.arm(s, 95 * min, FUSE_MS, allowed = true))
        assertEquals(ArmResult.TooLate, Bailout.arm(s, 95 * min, FUSE_MS, allowed = false))
        assertEquals(ArmResult.TooLate, Bailout.arm(s, 98 * min, FUSE_MS, allowed = true))
        val armed = Bailout.arm(s, 95 * min - 1, FUSE_MS, allowed = true) as ArmResult.Armed
        assertTrue("the fuse ends before the session", armed.session.fuseEnd!! < s.deadline)
    }

    @Test fun `the words`() {
        assertEquals("Ends in 3 min, ride it out", SessionText.rideOut(3 * min))
        assertEquals("Ends in 3 min, ride it out", SessionText.rideOut(2 * min + 30_000))
        assertEquals("Ends in 5 min, ride it out", SessionText.rideOut(five))
        assertEquals("Ends in under a minute, ride it out", SessionText.rideOut(40_000))
    }

    @Test fun `the account turns a fuse down only for time when 5 minutes reach the end`() {
        val node = mapOf("isActive" to true, "id" to "s1", "endTime" to 1_000_000L, "v" to 2)
        assertTrue(SharedSession.fuseTooLate(node, "s1", 1_000_000L - five))
        assertTrue(SharedSession.fuseTooLate(node, "s1", 1_000_000L - five + 1))
        assertFalse(SharedSession.fuseTooLate(node, "s1", 1_000_000L - five - 1))
        assertFalse("another session", SharedSession.fuseTooLate(node, "s2", 1_000_000L - min))
        assertFalse("a fuse is already there", SharedSession.fuseTooLate(node + ("bailoutEnd" to 999_000L), "s1", 1_000_000L - min))
    }

    // ── On the phone ──────────────────────────────────────────────────────────

    private fun arm(leftMs: Long, followed: Boolean, edit: (MutablePreferences) -> Unit = {}) = runBlocking {
        val now = SystemClock.elapsedRealtime()
        context.store.edit {
            it.clear()
            it[OnboardingKeys.DONE] = true
            it[com.lockin.android.data.AppKeys.SHOW_PARROT] = false
            it[Keys.BOOT_COUNT] = Session.bootCount(context)
            it[Keys.DEADLINE] = now + leftMs
            it[Keys.SEGMENT_START] = now - 20 * min
            it[Keys.HEARTBEAT] = now
            it[Keys.HEARTBEAT_WALL] = System.currentTimeMillis()
            it[Keys.LENGTH_MS] = 25 * min
            it[Keys.BLOCKLIST] = setOf("com.example.video")
            if (followed) {
                it[Keys.SHARED_ID] = "pc-s-1"
                it[Keys.SHARED_ROLE] = ROLE_FOLLOWER
                it[Keys.SHARED_V2] = true
                it[Keys.SHARED_END] = System.currentTimeMillis() + leftMs
                it[Keys.SHARED_FROM] = SharedSession.PC
            }
            edit(it)
        }
    }

    private fun prefs() = runBlocking { context.store.data.first() }

    private fun assertNothingSpent() {
        val p = prefs()
        assertNull("no fuse", p[Keys.FUSE_END])
        assertNull("nothing queued for the account", p[Keys.PENDING_FUSES]?.takeIf { it.isNotEmpty() })
        assertNull("Today's bail-out unused", p.usedBailout())
        assertNotNull("the session runs on", p[Keys.DEADLINE])
    }

    @Test fun `local session at exactly 5 00 left - the hold does nothing and spends nothing`() {
        arm(five, followed = false)
        assertEquals(ArmResult.TooLate, runBlocking { Session.armFuse(context, FUSE_MS) })
        assertNothingSpent()
    }

    @Test fun `followed session at exactly 5 00 left - the hold does nothing and spends nothing`() {
        arm(five, followed = true)
        assertEquals(ArmResult.TooLate, runBlocking { Session.armFuse(context, FUSE_MS) })
        assertNothingSpent()
    }

    @Test fun `followed session with 3 minutes left - same`() {
        arm(3 * min, followed = true)
        assertEquals(ArmResult.TooLate, runBlocking { Session.armFuse(context, FUSE_MS) })
        assertNothingSpent()
    }

    @Test fun `local session with 6 minutes left still bails out`() {
        arm(6 * min, followed = false)
        assertTrue(runBlocking { Session.armFuse(context, FUSE_MS) } is ArmResult.Armed)
        assertNotNull(prefs()[Keys.FUSE_END])
    }

    @Test fun `a shared fuse the account turned down for time goes out here, and the session runs on`() {
        arm(5 * min + 2_000, followed = true) {
            it[Keys.FUSE_END] = SystemClock.elapsedRealtime() + five
            it[Keys.FUSE_MS] = five
            it[Keys.FUSE_SHARED] = true
            it[Keys.FUSE_BY_ME] = true
        }
        runBlocking { Session.putOutFuse(context, "pc-s-1") }
        val p = prefs()
        assertNull(p[Keys.FUSE_END])
        assertNull(p[Keys.FUSE_SHARED])
        assertNull(p.usedBailout())
        assertEquals(ROLE_FOLLOWER, p[Keys.SHARED_ROLE])
        assertNotNull(p[Keys.DEADLINE])
    }

    // ── The session screen, through the real AppNav ───────────────────────────

    private fun open() {
        compose.mainClock.autoAdvance = false
        compose.setContent { AppNav(request = null, onRequestHandled = {}) }
        repeat(5) { compose.mainClock.advanceTimeBy(1_100) }
    }

    // The clock is paused, so keep drawing frames while waiting: the session is read from DataStore off the main
    // thread, and under load it lands after open()'s frames; with no new frame nothing would show it.
    private fun waitFor(text: String) =
        compose.waitUntil(10_000) {
            compose.mainClock.advanceTimeByFrame()
            compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }

    @Test fun `local session at exactly 5 00 left shows ride it out, no break link`() {
        arm(five, followed = false)
        open()
        waitFor("Ends in 5 min, ride it out")
        compose.onNodeWithText("Need a break?").assertDoesNotExist()
    }

    @Test fun `followed session at exactly 5 00 left shows ride it out, no break link and no warning`() {
        arm(five, followed = true)
        open()
        waitFor("Ends in 5 min, ride it out")
        compose.onNodeWithText("Need a break?").assertDoesNotExist()
        compose.onNodeWithText(SessionText.BAIL_SHARED_WARNING).assertDoesNotExist()
    }

    @Test fun `with 6 minutes left the break link is still there`() {
        arm(6 * min, followed = false)
        open()
        waitFor("Need a break?")
        compose.onNodeWithText("ride it out", substring = true).assertDoesNotExist()
    }
}
