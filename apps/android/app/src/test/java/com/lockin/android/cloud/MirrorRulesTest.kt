package com.lockin.android.cloud

import androidx.datastore.preferences.core.mutablePreferencesOf
import com.lockin.android.Keys
import com.lockin.android.ROLE_FOLLOWER
import com.lockin.android.ROLE_ORIGIN
import com.lockin.android.cloud.SharedSession.EndDecision
import com.lockin.android.cloud.SharedSession.EndHow
import com.lockin.android.cloud.SharedSession.Here
import com.lockin.android.cloud.SharedSession.PendingEnd
import com.lockin.android.cloud.SharedSession.Step
import com.lockin.android.data.liveSession
import com.lockin.android.domain.SessionText
import com.lockin.android.domain.WidgetModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PC → phone, rule by rule (sync-0.5): how the phone mirrors the account's sessionState, the disarm-recovery write
 * that keeps this phone's originDeviceId, and how a followed session reads on the bar, the widget and the notification.
 */
class MirrorRulesTest {

    private val min = 60_000L
    private val now = 1_800_000_000_000L
    private val me = "android-11111111-2222-3333-4444-555555555555"
    private val pc = "0f8fad5b-d9cb-469f-a165-70867728950e"
    private val none = emptySet<String>()

    private fun node(over: Map<String, Any?> = emptyMap()): Map<String, Any?> = linkedMapOf<String, Any?>(
        "isActive" to true, "guard" to 2L, "v" to 2L, "id" to "pc-s-1",
        "startedAt" to now - 5 * min, "endTime" to now + 40 * min, "lengthMs" to 45 * min,
        "kind" to "manual", "objective" to "", "originDeviceId" to pc, "blockedUrls" to listOf("youtube.com"),
    ).apply { putAll(over) }

    /** This phone's own session on the account, as the phone's start wrote it. */
    private fun mine(over: Map<String, Any?> = emptyMap()) = node(mapOf("id" to "android-s-1", "originDeviceId" to me) + over)

    // ── the mirror rules ──

    @Test fun `rule - no endTime, or one already past, is never followed`() {
        assertEquals(Step.Stay, SharedSession.decide(node(mapOf("endTime" to null)), now, me, Here.Idle, none))
        assertEquals(Step.Stay, SharedSession.decide(node(mapOf("endTime" to now - 1)), now, me, Here.Idle, none))
        assertEquals(Step.Stay, SharedSession.decide(node(mapOf("endTime" to now)), now, me, Here.Idle, none))
        // Under a minute left isn't worth locking the phone for.
        assertEquals(Step.Stay, SharedSession.decide(node(mapOf("endTime" to now + 59_000)), now, me, Here.Idle, none))
    }

    @Test fun `rule - any payload, the first one included, may arm but never disarm`() {
        // Arm: the first snapshot of a running PC session is followed.
        assertTrue(SharedSession.decide(node(), now, me, Here.Idle, none) is Step.Follow)
        // Never disarm: an inactive or deleted node, or a shorter endTime, leaves the session here as it is.
        val here = Here.Running("pc-s-1", now + 40 * min, fuseLit = false)
        assertEquals(Step.Stay, SharedSession.decide(null, now, me, here, none))
        assertEquals(Step.Stay, SharedSession.decide(node(mapOf("endTime" to now + 5 * min)), now, me, here, none))
        assertTrue(SharedSession.decide(node(mapOf("isActive" to false)), now, me, here, none) !is Step.StandDown)
    }

    @Test fun `rule - origin - this phone's own running session is never followed twice, but rejoined after a break`() {
        // Running here: its own echo changes nothing.
        assertEquals(Step.Stay, SharedSession.decide(mine(), now, me, Here.Running("android-s-1", now + 40 * min, false), none))
        // Ended here for good: never again.
        assertEquals(Step.Stay, SharedSession.decide(mine(), now, me, Here.Idle, setOf("android-s-1")))
        // Broke here (force stop): DESIGN rejoins it as a follower, origin or not.
        assertTrue(SharedSession.decide(mine(), now, me, Here.Idle, none) is Step.Follow)
    }

    // ── desktop 1.3.2 disarm recovery: {isActive:false} with the old originDeviceId kept ──

    @Test fun `disarm recovery on this phone's own session is not taken for the phone's echo`() {
        val disarmed = mine(mapOf("isActive" to false))
        val here = Here.Running("android-s-1", now + 40 * min, fuseLit = false)
        assertEquals(me, SharedSession.parse(disarmed)!!.originDeviceId)
        assertEquals(Step.StoppedElsewhere, SharedSession.decide(disarmed, now + 39 * min, me, here, none))
        // Noted once.
        assertEquals(Step.Stay, SharedSession.decide(disarmed, now + 39 * min, me, here.copy(stoppedElsewhere = true), none))
    }

    @Test fun `disarm recovery on a followed PC session is noted too, and blocking goes on`() {
        val here = Here.Running("pc-s-1", now + 40 * min, fuseLit = false)
        assertEquals(Step.StoppedElsewhere, SharedSession.decide(node(mapOf("isActive" to false)), now, me, here, none))
        // The fixed desktop (1.3.3 proposal) tags it with its own id and endReason "disarmed": the same here.
        val tagged = node(mapOf("isActive" to false, "endReason" to SharedSession.END_DISARMED, "originDeviceId" to pc))
        assertEquals(Step.StoppedElsewhere, SharedSession.decide(tagged, now, me, here, none))
    }

    @Test fun `this phone's own ends are not taken for a disarm`() {
        val here = Here.Running("android-s-1", now + 40 * min, fuseLit = false)
        for (reason in listOf(SharedSession.END_COMPLETED, SharedSession.END_BAILED)) {
            assertEquals(Step.Stay, SharedSession.decide(mine(mapOf("isActive" to false, "endReason" to reason)), now, me, here, none))
        }
        // After the end, there's nothing left to stop.
        assertEquals(Step.Stay, SharedSession.decide(mine(mapOf("isActive" to false)), now + 40 * min, me, here, none))
    }

    @Test fun `after a disarm the phone owes no end and puts no fuse on the account`() {
        val disarmed = mine(mapOf("isActive" to false))
        assertEquals(EndDecision.Drop, SharedSession.endDecision(disarmed, PendingEnd("android-s-1", EndHow.NATURAL), me, now + 41 * min))
        assertNull(SharedSession.fuseUpdate(disarmed, "android-s-1", me, now))
    }

    @Test fun `a stopped-elsewhere session still counts as running here, so every edit stays stricter-only`() {
        val p = followerPrefs()
        p[Keys.SHARED_STOPPED] = true
        val live = p.liveSession(BOOT, ELAPSED)!!
        assertTrue(live.stoppedElsewhere)
        // Its bail-out stays on this phone (nothing on the account to put it on), so no "can't be taken back".
        assertFalse(live.sharedBail)
        assertEquals("Your PC stopped locking early. This phone stays locked until 6:40 pm.", SessionText.stoppedElsewhere("6:40 pm"))
    }

    // ── where it was started, on every surface ──

    @Test fun `the source is the PC for desktop ids and another phone for android ids`() {
        assertEquals(SharedSession.PC, SharedSession.source(pc, me))
        assertEquals(SharedSession.PC, SharedSession.source(null, me))
        assertEquals(SharedSession.PC, SharedSession.source(null, null))
        assertEquals(SharedSession.PHONE, SharedSession.source("android-abc", me))
        assertEquals(SharedSession.PHONE, SharedSession.source("android-abc", null))
        assertNull("this phone's own", SharedSession.source(me, me))
    }

    @Test fun `this phone's own session, rejoined after the app was stopped, isn't from another phone`() {
        fun rejoined(origin: String) = followerPrefs().apply {
            with(com.lockin.android.Session) { becomeFollower("android-s-1", 9_000L, true, emptySet(), SharedSession.source(origin, me), "scheduled") }
        }.liveSession(BOOT, ELAPSED)!!
        val own = rejoined(me)
        assertTrue(own.followed)
        assertNull(own.from)
        assertEquals("Locked in · 18:42 left", SessionText.bar(18 * min + 42_000, emptyList(), own.from))
        assertEquals("Locked in until 7:59 pm", SessionText.until("7:59 pm", own.from))
        assertEquals("Locked in", WidgetModel.session(emptyList(), "7:59 pm", fuse = false, from = own.from).title)
        assertEquals("Locked in from your other phone until 7:59 pm", SessionText.until("7:59 pm", rejoined("android-abc").from))
    }

    @Test fun `a followed PC session reads Locked in from your PC on the bar, the notification and the widget`() {
        val live = followerPrefs().liveSession(BOOT, ELAPSED)!!
        assertEquals("pc", live.from)
        assertTrue(live.followed)
        assertEquals("Locked in from your PC · 18:42 left", SessionText.bar(18 * min + 42_000, emptyList(), live.from))
        assertEquals("Locked in from your PC · 18:42 left · YouTube +1", SessionText.bar(18 * min + 42_000, listOf("YouTube", "Reddit"), live.from))
        assertEquals("Locked in from your PC until 6:40 pm", SessionText.until("6:40 pm", live.from))
        assertEquals("Locked in from your PC", WidgetModel.session(listOf("YouTube"), "6:40 pm", fuse = false, from = live.from).title)
        assertEquals("Taking a break", WidgetModel.session(listOf("YouTube"), "6:40 pm", fuse = true, from = live.from).title)
        assertEquals("Started on your PC. It ends here at the same time.", SessionText.followed("pc"))
        assertEquals("Locked in from your other phone · 1:05 left", SessionText.bar(65_000, emptyList(), "phone"))
    }

    @Test fun `a session started here reads as before`() {
        val p = followerPrefs()
        p[Keys.SHARED_ROLE] = ROLE_ORIGIN
        val live = p.liveSession(BOOT, ELAPSED)!!
        assertNull(live.from)
        assertEquals("Locked in · 18:42 left", SessionText.bar(18 * min + 42_000, emptyList(), live.from))
        assertEquals("Locked in until 6:40 pm", SessionText.until("6:40 pm"))
        assertEquals("Locked in", WidgetModel.session(emptyList(), "6:40 pm", fuse = false).title)
    }

    private fun followerPrefs() = mutablePreferencesOf().apply {
        this[Keys.BOOT_COUNT] = BOOT
        this[Keys.DEADLINE] = ELAPSED + 40 * min
        this[Keys.LENGTH_MS] = 40 * min
        this[Keys.SHARED_ID] = "pc-s-1"
        this[Keys.SHARED_ROLE] = ROLE_FOLLOWER
        this[Keys.SHARED_V2] = true
        this[Keys.SHARED_FROM] = SharedSession.PC
    }

    private companion object {
        const val BOOT = 7
        const val ELAPSED = 5_000_000L
    }
}
