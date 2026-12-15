package com.lockin.android.cloud

import com.lockin.android.cloud.SharedSession.EndDecision
import com.lockin.android.cloud.SharedSession.EndHow
import com.lockin.android.cloud.SharedSession.Here
import com.lockin.android.cloud.SharedSession.PendingEnd
import com.lockin.android.cloud.SharedSession.StartOutcome
import com.lockin.android.cloud.SharedSession.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

/** Cross-device sessions (DESIGN a): the laptop's sync.ts semantics, in the phone's pure code. */
class SharedSessionTest {

    private val min = 60_000L
    private val now = 1_800_000_000_000L
    private val me = "android-11111111-2222-3333-4444-555555555555"
    private val laptop = "0f8fad5b-d9cb-469f-a165-70867728950e"
    private val none = emptySet<String>()

    /** A session the laptop (desktop-sync) wrote: v 2, an id, server times. */
    private fun laptopNode(over: Map<String, Any?> = emptyMap()): Map<String, Any?> = linkedMapOf<String, Any?>(
        "isActive" to true, "guard" to 2L, "v" to 2L, "id" to "laptop-s-1",
        "startedAt" to now - 5 * min, "endTime" to now + 40 * min, "lengthMs" to 45 * min,
        "kind" to "manual", "objective" to "revise", "originDeviceId" to laptop,
        "blockedUrls" to listOf("youtube.com", "news.ycombinator.com"),
    ).apply { putAll(over) }

    /** A 1.3.1 laptop's session: no v, no id. */
    private fun legacyNode() = mapOf("isActive" to true, "endTime" to now + 30 * min, "objective" to "", "originDeviceId" to laptop, "guard" to 2L)

    // ── ids ──

    @Test fun `ids are android plus a uuid, letters digits and dashes, at most 64`() {
        val id = SharedSession.newId()
        assertTrue(id.startsWith("android-"))
        assertTrue(SharedSession.validId(id))
        assertEquals(44, id.length)
        assertFalse(SharedSession.validId("android-a/b"))
        assertFalse(SharedSession.validId("a.b"))
        assertFalse(SharedSession.validId(""))
        assertFalse(SharedSession.validId("x".repeat(65)))
        assertTrue(SharedSession.validId("x".repeat(64)))
    }

    // ── the start ──

    @Test fun `a phone start writes the contract's shape in server time`() {
        val s = SharedSession.startState("android-s1", now, 25 * min, "manual", "", listOf("youtube.com"), me)
        assertEquals(
            mapOf(
                "isActive" to true, "guard" to 2L, "v" to 2L, "id" to "android-s1", "startedAt" to now,
                "endTime" to now + 25 * min, "lengthMs" to 25 * min, "kind" to "manual", "objective" to "",
                "blockedUrls" to listOf("youtube.com"), "originDeviceId" to me,
            ),
            s,
        )
        SessionWrites.guardStart("u", SessionWrites.sessionState("u"), s)
        assertEquals(SharedSession.MAX_LENGTH_MS, SharedSession.startState("android-s1", now, 30 * 3_600_000L, "scheduled", "", emptyList(), me)["lengthMs"])
        assertEquals(500, (SharedSession.startState("android-s1", now, min, "manual", "x".repeat(900), emptyList(), me)["objective"] as String).length)
        assertFalse(runCatching { SharedSession.startState("android-s1", now, min, "daily", "", emptyList(), me) }.isSuccess)
    }

    @Test fun `the start transaction aborts for a live session and joins it, like the laptop`() {
        val mine = SharedSession.startState("android-s1", now, 25 * min, "manual", "", emptyList(), me)
        assertNull(SharedSession.startUpdate(laptopNode(), mine, now))
        val out = SharedSession.startOutcome(false, laptopNode(), now, now + 25 * min)
        assertTrue(out is StartOutcome.Join)
        assertEquals(laptop, (out as StartOutcome.Join).session.originDeviceId)
    }

    @Test fun `the start goes ahead over nothing, an ended session, or a burnt fuse`() {
        val mine = SharedSession.startState("android-s1", now, 25 * min, "manual", "", emptyList(), me)
        assertEquals(mine, SharedSession.startUpdate(null, mine, now))
        assertEquals(mine, SharedSession.startUpdate(mapOf("isActive" to false), mine, now))
        assertEquals(mine, SharedSession.startUpdate(laptopNode(mapOf("endTime" to now - 1)), mine, now))
        assertEquals(mine, SharedSession.startUpdate(laptopNode(mapOf("bailoutEnd" to now - 1)), mine, now))
        assertEquals(StartOutcome.Started, SharedSession.startOutcome(true, mine, now, now + 25 * min))
    }

    @Test fun `a start that sat queued past its own end is never written`() {
        val mine = SharedSession.startState("android-s1", now - 30 * min, 25 * min, "manual", "", emptyList(), me)
        assertNull(SharedSession.startUpdate(null, mine, now))
        assertEquals(StartOutcome.TooLate, SharedSession.startOutcome(false, null, now, now - 5 * min))
        assertEquals(StartOutcome.Retry, SharedSession.startOutcome(false, null, now, now + 5 * min))
    }

    // ── following (step 4) ──

    @Test fun `a laptop session is followed to its server end, whatever this phone's clock says`() {
        val step = SharedSession.decide(laptopNode(), now, me, Here.Idle, none)
        assertTrue(step is Step.Follow)
        step as Step.Follow
        assertEquals("laptop-s-1", step.key)
        assertEquals(40 * min, step.remainingMs)
        assertNull(step.fuseLeftMs)
        // The phone's clock is 90 s fast: the deadline is the same server moment in elapsed time.
        assertEquals(1_000L + 40 * min, SharedSession.localDeadline(now + 40 * min, now, 1_000L))
    }

    @Test fun `missed push - a session started while offline is picked up by the next tick with the time it has left`() {
        // Started at `now`, 45 min; the push never came. The next tick, 20 min later, reads the node.
        val node = laptopNode(mapOf("startedAt" to now, "endTime" to now + 45 * min))
        val step = SharedSession.decide(node, now + 20 * min, me, Here.Idle, none) as Step.Follow
        assertEquals(25 * min, step.remainingMs)
    }

    @Test fun `missed push - a session whose end passed during the gap is not started`() {
        val node = laptopNode(mapOf("startedAt" to now, "endTime" to now + 45 * min))
        assertEquals(Step.Stay, SharedSession.decide(node, now + 45 * min, me, Here.Idle, none))
        assertEquals(Step.Stay, SharedSession.decide(node, now + 2 * 60 * min, me, Here.Idle, none))
        // Less than a minute left isn't worth a lock either.
        assertEquals(Step.Stay, SharedSession.decide(node, now + 44 * min + 30_000, me, Here.Idle, none))
    }

    @Test fun `missed push - an ended or fuse-burnt session is not followed`() {
        assertEquals(Step.Stay, SharedSession.decide(laptopNode(mapOf("isActive" to false)), now, me, Here.Idle, none))
        assertEquals(Step.Stay, SharedSession.decide(laptopNode(mapOf("bailoutEnd" to now - 1, "bailoutBy" to laptop)), now, me, Here.Idle, none))
        assertEquals(Step.Stay, SharedSession.decide(null, now, me, Here.Idle, none))
    }

    @Test fun `a session with its fuse burning is followed with the fuse lit`() {
        val step = SharedSession.decide(laptopNode(mapOf("bailoutEnd" to now + 3 * min, "bailoutBy" to laptop)), now, me, Here.Idle, none) as Step.Follow
        assertEquals(3 * min, step.fuseLeftMs)
    }

    @Test fun `a session that ended here for good, or one running here, is not followed again`() {
        assertEquals(Step.Stay, SharedSession.decide(laptopNode(), now, me, Here.Idle, setOf("laptop-s-1")))
        assertEquals(Step.Stay, SharedSession.decide(laptopNode(mapOf("id" to "android-s1", "originDeviceId" to me)), now, me, Here.Idle, setOf("android-s1")))
        assertEquals(Step.Stay, SharedSession.decide(laptopNode(), now, me, Here.Running("laptop-s-1", now + 40 * min, false), none))
        // A session on this phone only (signed out, or an offline start that lost): left alone.
        assertEquals(Step.Stay, SharedSession.decide(laptopNode(), now, me, Here.Running(null, null, false), none))
    }

    @Test fun `rejoin - a copy that broke here rejoins the account's session as a follower, even one this phone started`() {
        // Force stop, permission removed, process death: not an ending for good, so not in done.
        for (reason in listOf("killed", "restricted", "permission-removed", "reboot-no-restart", "reboot-clock-suspect")) {
            assertFalse(reason, SharedSession.endsForGood(reason))
        }
        assertTrue(SharedSession.endsForGood("complete"))
        assertTrue(SharedSession.endsForGood("bailed-out"))
        // The phone started it, its copy broke, the laptop still runs it: the next tick rejoins with the time left.
        val mine = laptopNode(mapOf("id" to "android-s1", "originDeviceId" to me, "endTime" to now + 30 * min))
        val step = SharedSession.decide(mine, now + 10 * min, me, Here.Idle, done = none) as Step.Follow
        assertEquals("android-s1", step.key)
        assertEquals(20 * min, step.remainingMs)
        // A followed session that broke here: rejoined the same way.
        assertTrue(SharedSession.decide(laptopNode(), now, me, Here.Idle, none) is Step.Follow)
        // Rejoined means follower: its own end isn't owed, and the origin's owed end (already queued) stays.
        assertNull(SharedSession.endOwed(bailedOut = false, origin = false, fuseByMe = false))
        // Over by now: nothing to rejoin.
        assertEquals(Step.Stay, SharedSession.decide(mine, now + 30 * min, me, Here.Idle, none))
    }

    @Test fun `owed writes are kept as a small set, newest kept`() {
        var set = emptySet<String>()
        for (i in 1..10) set = SharedSession.capped(set, "k$i", 8)
        assertEquals((3..10).map { "k$it" }, set.toList())
        assertEquals(listOf("k4", "k5", "k6", "k7", "k8", "k9", "k10", "k3"), SharedSession.capped(set, "k3", 8).toList())
    }

    @Test fun `a fuse held offline lands only on its session, and is dropped if that session ended meanwhile`() {
        // Sent after the reconnect: the session has ended, or was replaced. The transaction aborts; the write is dropped.
        assertNull(SharedSession.fuseUpdate(laptopNode(mapOf("endTime" to now - 1)), "laptop-s-1", me, now))
        assertNull(SharedSession.fuseUpdate(laptopNode(mapOf("isActive" to false)), "laptop-s-1", me, now))
        assertNull(SharedSession.fuseUpdate(laptopNode(mapOf("id" to "laptop-s-2")), "laptop-s-1", me, now))
        assertEquals(SharedSession.FuseResult(shared = false, byMe = false), SharedSession.fuseSettled(false, laptopNode(mapOf("id" to "laptop-s-2")), "laptop-s-1", me))
        // Still running: it goes on with the server's now, so it's 5 minutes from when it lands.
        val late = SharedSession.fuseUpdate(laptopNode(), "laptop-s-1", me, now + 10 * min)!!
        assertEquals(now + 15 * min, late["bailoutEnd"])
        assertEquals(SharedSession.FuseResult(shared = true, byMe = true), SharedSession.fuseSettled(true, late, "laptop-s-1", me))
        // Another device's fuse got there first: shared, not this phone's.
        val theirs = laptopNode(mapOf("bailoutEnd" to now + min, "bailoutBy" to laptop))
        assertEquals(SharedSession.FuseResult(shared = true, byMe = false), SharedSession.fuseSettled(false, theirs, "laptop-s-1", me))
    }

    @Test fun `a push whose read is too slow hands the reconcile to one expedited, network-bound job`() {
        assertTrue(WakeWork.afterPush(answered = false))
        assertFalse(WakeWork.afterPush(answered = true))
        assertEquals(WakeWork.Spec("session-wake", keepExisting = true, expedited = true, plainWhenQuotaOut = true, needsNetwork = true), WakeWork.SPEC)
        assertEquals(WakeWork.Outcome.DONE, WakeWork.outcome(answered = true, attempt = 0))
        assertEquals(WakeWork.Outcome.RETRY, WakeWork.outcome(answered = false, attempt = 0))
        assertEquals(WakeWork.Outcome.RETRY, WakeWork.outcome(answered = false, attempt = 1))
        assertEquals(WakeWork.Outcome.DONE, WakeWork.outcome(answered = false, attempt = 2))
    }

    @Test fun `copy for joining and for a bail-out on all devices`() {
        assertEquals("Joined your session from your PC. Ends at 3:40 pm.", com.lockin.android.domain.SessionText.joined("3:40 pm", "pc"))
        assertEquals("Joined your session from your other phone. Ends at 15:40.", com.lockin.android.domain.SessionText.joined("15:40", "phone"))
        assertEquals("It uses today's break on all your devices.", com.lockin.android.domain.SessionText.BAIL_SHARED_WARNING)
    }

    @Test fun `a 1_3_1 laptop's session (no id) is followed by its end`() {
        val step = SharedSession.decide(legacyNode(), now, me, Here.Idle, none) as Step.Follow
        assertEquals("legacy-${now + 30 * min}", step.key)
        assertTrue(SharedSession.same(SharedSession.parse(legacyNode())!!, step.key, now + 30 * min + 20_000))
        assertFalse(SharedSession.same(SharedSession.parse(legacyNode())!!, step.key, now + 32 * min))
        assertEquals(Step.Stay, SharedSession.decide(legacyNode(), now, me, Here.Idle, setOf(step.key)))
    }

    @Test fun `another device's fuse on the session running here is lit here, and it stands down when it burns`() {
        val here = Here.Running("laptop-s-1", now + 40 * min, fuseLit = false)
        val lit = laptopNode(mapOf("bailoutEnd" to now + 5 * min, "bailoutBy" to laptop))
        assertEquals(Step.LightFuse(5 * min), SharedSession.decide(lit, now, me, here, none))
        assertEquals(Step.Stay, SharedSession.decide(lit, now, me, here.copy(fuseLit = true), none))
        assertEquals(Step.StandDown, SharedSession.decide(lit, now + 5 * min, me, here, none))
        // The same on a session this phone started.
        val mine = laptopNode(mapOf("id" to "android-s1", "originDeviceId" to me, "bailoutEnd" to now + 5 * min, "bailoutBy" to laptop))
        assertEquals(Step.LightFuse(5 * min), SharedSession.decide(mine, now, me, Here.Running("android-s1", now + 40 * min, false), none))
        // A fuse that would outlast the session: it completes first.
        val late = laptopNode(mapOf("endTime" to now + 2 * min, "bailoutEnd" to now + 5 * min))
        assertEquals(Step.Stay, SharedSession.decide(late, now + 3 * min, me, Here.Running("laptop-s-1", now + 2 * min, false), none))
    }

    @Test fun `never stands down early - a remote end, a deleted node or another session changes nothing here`() {
        val here = Here.Running("laptop-s-1", now + 40 * min, fuseLit = false)
        // A 1.3.1 end (a set that drops the id), a deleted node, another session: nothing.
        assertEquals(Step.Stay, SharedSession.decide(mapOf("isActive" to false, "originDeviceId" to laptop), now, me, here, none))
        assertEquals(Step.Stay, SharedSession.decide(null, now, me, here, none))
        assertEquals(Step.Stay, SharedSession.decide(laptopNode(mapOf("id" to "laptop-s-2")), now, me, here, none))
        // This session switched off with no endReason (desktop disarm recovery): only noted, never a stand-down.
        assertEquals(Step.StoppedElsewhere, SharedSession.decide(laptopNode(mapOf("isActive" to false)), now, me, here, none))
        assertEquals(Step.Stay, SharedSession.decide(laptopNode(mapOf("isActive" to false)), now, me, here.copy(stoppedElsewhere = true), none))
        // Inside the 2-minute grace too: the phone's own deadline ends it.
        assertEquals(Step.StoppedElsewhere, SharedSession.decide(laptopNode(mapOf("isActive" to false)), now + 39 * min, me, here, none))
        // A real end from the device that owes it (endReason set) is not "stopped elsewhere" either: the phone ends at its own deadline.
        assertEquals(Step.Stay, SharedSession.decide(laptopNode(mapOf("isActive" to false, "endReason" to "completed")), now + 39 * min, me, here, none))
        // But a burnt fuse on this very session does, even after the node went inactive.
        val burnt = laptopNode(mapOf("isActive" to false, "bailoutEnd" to now + 4 * min, "bailoutBy" to laptop))
        assertEquals(Step.StandDown, SharedSession.decide(burnt, now + 5 * min, me, here, none))
    }

    @Test fun `a fuse on a 1_3_1 session is followed too`() {
        val key = "legacy-${now + 30 * min}"
        val node = legacyNode() + ("bailoutEnd" to now + 5 * min)
        assertEquals(Step.LightFuse(5 * min), SharedSession.decide(node, now, me, Here.Running(key, now + 30 * min, false), none))
    }

    // ── bail-out ──

    @Test fun `the phone's fuse adds only bailoutEnd now+5min and bailoutBy`() {
        val before = laptopNode()
        val after = SharedSession.fuseUpdate(before, "laptop-s-1", me, now)!!
        assertEquals(now + 5 * min, after["bailoutEnd"])
        assertEquals(me, after["bailoutBy"])
        assertEquals(before.keys + setOf("bailoutEnd", "bailoutBy"), after.keys)
        SessionWrites.guardFuse("u", SessionWrites.sessionState("u"), before, after)
    }

    @Test fun `no fuse goes to the server for another session, a lit fuse, a 1_3_1 session, or one ending first`() {
        assertNull(SharedSession.fuseUpdate(laptopNode(), "laptop-s-2", me, now))
        assertNull(SharedSession.fuseUpdate(laptopNode(mapOf("bailoutEnd" to now + min)), "laptop-s-1", me, now))
        assertNull(SharedSession.fuseUpdate(laptopNode(mapOf("isActive" to false)), "laptop-s-1", me, now))
        assertNull(SharedSession.fuseUpdate(laptopNode(mapOf("endTime" to now + 4 * min)), "laptop-s-1", me, now))
        assertNull(SharedSession.fuseUpdate(null, "laptop-s-1", me, now))
        assertNull(SharedSession.fuseUpdate(laptopNode(mapOf("v" to null)), "laptop-s-1", me, now))
    }

    @Test fun `canShareFuse - only v2 sessions with an id, a 1_3_1 laptop's bail-out stays on the phone`() {
        assertTrue(SharedSession.canShareFuse(laptopNode()))
        assertFalse(SharedSession.canShareFuse(legacyNode()))
        assertFalse(SharedSession.canShareFuse(laptopNode(mapOf("v" to null))))
        assertFalse(SharedSession.canShareFuse(laptopNode(mapOf("id" to null))))
        assertFalse(SharedSession.canShareFuse(laptopNode(mapOf("id" to "bad/id"))))
        assertFalse(SharedSession.canShareFuse(laptopNode(mapOf("v" to 1L))))
        assertFalse(SharedSession.canShareFuse(null))
    }

    @Test fun `used today - a fuse armed today on the session, or a bailed-out history record today`() {
        val sg = ZoneId.of("Asia/Singapore")
        val dayOf = { ms: Long -> SharedSession.dayOf(ms, sg) }
        val today = dayOf(now)
        assertTrue(SharedSession.bailedOutToday(laptopNode(mapOf("bailoutEnd" to now)), null, today, dayOf))
        assertFalse(SharedSession.bailedOutToday(laptopNode(mapOf("bailoutEnd" to now - 24 * 60 * min)), null, today, dayOf))
        val history = mapOf(
            "session-1" to mapOf("bailedOut" to true, "minutes" to 0L, "timestamp" to now - 60 * min, "status" to "bailed-out"),
        )
        assertTrue(SharedSession.bailedOutToday(null, history, today, dayOf))
        assertTrue(SharedSession.bailedOutToday(null, mapOf("a" to mapOf("status" to "bailed-out", "timestamp" to now)), today, dayOf))
        assertFalse(SharedSession.bailedOutToday(null, mapOf("a" to mapOf("status" to "completed", "timestamp" to now)), today, dayOf))
        assertFalse(SharedSession.bailedOutToday(null, mapOf("a" to mapOf("bailedOut" to true, "timestamp" to now - 48 * 60 * min)), today, dayOf))
        assertFalse(SharedSession.bailedOutToday(laptopNode(), emptyMap<String, Any>(), today, dayOf))
    }

    // ── the end ──

    @Test fun `the origin writes the end only at or after endTime, and only while the node is still its session`() {
        val mine = laptopNode(mapOf("id" to "android-s1", "originDeviceId" to me))
        val p = PendingEnd("android-s1", EndHow.NATURAL)
        assertEquals(EndDecision.Wait(40 * min), SharedSession.endDecision(mine, p, me, now))
        assertEquals(EndDecision.Write("completed"), SharedSession.endDecision(mine, p, me, now + 40 * min))
        assertEquals(EndDecision.Drop, SharedSession.endDecision(laptopNode(), p, me, now + 50 * min))
        assertEquals(EndDecision.Drop, SharedSession.endDecision(mine + ("isActive" to false), p, me, now + 50 * min))
        assertEquals(EndDecision.Drop, SharedSession.endDecision(null, p, me, now + 50 * min))
        // A follower never writes a natural end.
        assertEquals(EndDecision.Drop, SharedSession.endDecision(laptopNode(), PendingEnd("laptop-s-1", EndHow.NATURAL), me, now + 50 * min))
    }

    @Test fun `the bail-out writer writes the end only after its fuse burned down`() {
        val node = laptopNode(mapOf("bailoutEnd" to now + 5 * min, "bailoutBy" to me))
        val p = PendingEnd("laptop-s-1", EndHow.FUSE)
        assertEquals(EndDecision.Wait(5 * min), SharedSession.endDecision(node, p, me, now))
        assertEquals(EndDecision.Write("bailed-out"), SharedSession.endDecision(node, p, me, now + 5 * min))
        assertEquals(EndDecision.Drop, SharedSession.endDecision(laptopNode(mapOf("bailoutEnd" to now, "bailoutBy" to laptop)), p, me, now + 5 * min))
        assertEquals(EndDecision.Drop, SharedSession.endDecision(laptopNode(), p, me, now + 5 * min))
    }

    @Test fun `who owes the end - the origin at endTime, the fuse's lighter after it, a follower never`() {
        assertEquals(EndHow.NATURAL, SharedSession.endOwed(bailedOut = false, origin = true, fuseByMe = false))
        assertEquals(EndHow.FUSE, SharedSession.endOwed(bailedOut = true, origin = false, fuseByMe = true))
        assertEquals(EndHow.FUSE, SharedSession.endOwed(bailedOut = true, origin = true, fuseByMe = true))
        // The other device lit the fuse: it writes the end, even on a session this phone started.
        assertNull(SharedSession.endOwed(bailedOut = true, origin = true, fuseByMe = false))
        assertNull(SharedSession.endOwed(bailedOut = false, origin = false, fuseByMe = false))
        assertNull(SharedSession.endOwed(bailedOut = true, origin = false, fuseByMe = false))
    }

    @Test fun `pending ends round-trip and refuse junk`() {
        val p = PendingEnd("android-s1", EndHow.FUSE)
        assertEquals(p, PendingEnd.decode(p.encode()))
        assertNull(PendingEnd.decode("a/b|FUSE"))
        assertNull(PendingEnd.decode("a|LATER"))
        assertNull(PendingEnd.decode(null))
    }

    @Test fun `the end update is isActive false, why, when, and focusActive false - nothing else`() {
        val u = SessionWrites.end("u", "completed", now)
        assertEquals(
            mapOf(
                "users/u/sessionState/isActive" to false, "users/u/sessionState/endReason" to "completed",
                "users/u/sessionState/endedAt" to now, "users/u/config/focusActive" to false,
            ),
            u,
        )
    }

    // ── devices ──

    @Test fun `the phone re-registers when its row is gone, foreign, or holds another token`() {
        val row = mapOf("platform" to "android", "name" to "pixel 8", "fcmToken" to "tok", "fcmUpdatedAt" to now)
        assertFalse(Devices.needsRegister(row, "tok"))
        // Desktop 1.3.1's daily reset deletes the whole devices node.
        assertTrue(Devices.needsRegister(null, "tok"))
        assertTrue(Devices.needsRegister(row, "new-token"))
        assertTrue(Devices.needsRegister(row - "fcmToken", "tok"))
        assertTrue(Devices.needsRegister(row + ("platform" to "windows"), "tok"))
        // No token yet: nothing to write.
        assertFalse(Devices.needsRegister(null, null))
        assertFalse(Devices.needsRegister(null, ""))
    }

    @Test fun `the device row is exactly platform, name, token and the server's stamp`() {
        val r = Devices.record(Devices.name("  Pixel 8 Pro "), "tok", "STAMP")
        assertEquals(mapOf("platform" to "android", "name" to "pixel 8 pro", "fcmToken" to "tok", "fcmUpdatedAt" to "STAMP"), r)
        SessionWrites.guardDevice("u", me, SessionWrites.device("u", me), r)
        assertEquals("android phone", Devices.name(null))
        assertEquals(60, Devices.name("x".repeat(80)).length)
    }

    // ── guards: only these exact writes ──

    @Test fun `the new guards refuse other paths, other users and extra fields`() {
        val s = SharedSession.startState("android-s1", now, 25 * min, "manual", "", emptyList(), me)
        val refused = listOf<() -> Unit>(
            { SessionWrites.guardStart("u", "users/other/sessionState", s) },
            { SessionWrites.guardStart("u", "users/u/sessionState/id", s) },
            { SessionWrites.guardStart("u", "users/u/config", s) },
            { SessionWrites.guardStart("u", SessionWrites.sessionState("u"), s + ("bailoutEnd" to now)) },
            { SessionWrites.guardStart("u", SessionWrites.sessionState("u"), s + ("isActive" to false)) },
            { SessionWrites.guardStart("u", SessionWrites.sessionState("u"), s + ("endTime" to now + 99 * min)) },
            { SessionWrites.guardStart("u", SessionWrites.sessionState("u"), s - "kind") },
            { SessionWrites.guardFuse("u", "users/other/sessionState", laptopNode(), SharedSession.fuseUpdate(laptopNode(), "laptop-s-1", me, now)!!) },
            { SessionWrites.guardFuse("u", SessionWrites.sessionState("u"), laptopNode(), SharedSession.fuseUpdate(laptopNode(), "laptop-s-1", me, now)!! + ("endTime" to now)) },
            { SessionWrites.guardFuse("u", SessionWrites.sessionState("u"), laptopNode(), SharedSession.fuseUpdate(laptopNode(), "laptop-s-1", me, now)!! + ("isActive" to false)) },
            { SessionWrites.guardFuse("u", SessionWrites.sessionState("u"), laptopNode(), SharedSession.fuseUpdate(laptopNode(), "laptop-s-1", me, now)!! + ("extra" to 1)) },
            { SessionWrites.guardEnd("u", SessionWrites.end("u", "completed", now) + ("users/u/sessionState/endTime" to now)) },
            { SessionWrites.guardEnd("u", SessionWrites.end("u", "completed", now) - "users/u/config/focusActive") },
            { SessionWrites.guardEnd("u", SessionWrites.end("u", "completed", now) + ("users/u/sessionState/isActive" to true)) },
            { SessionWrites.guardEnd("u", SessionWrites.end("u", "completed", now) + ("users/u/history/2026-01-01" to 5)) },
            { SessionWrites.end("u", "aborted", now) },
            { SessionWrites.guardEnd("u", SessionWrites.end("v", "completed", now)) },
            { SessionWrites.guardFocus("u", "users/u/config/focusActive", false) },
            { SessionWrites.guardFocus("u", "users/u/config", true) },
            { SessionWrites.guardFocus("u", "users/v/config/focusActive", true) },
            { SessionWrites.guardFocus("u", "users/u/config/baselineHoursLost", true) },
            { SessionWrites.guardDevice("u", me, SessionWrites.device("u", "android-other"), Devices.record("p", "t", 1L)) },
            { SessionWrites.guardDevice("u", me, SessionWrites.device("v", me), Devices.record("p", "t", 1L)) },
            { SessionWrites.guardDevice("u", me, SessionWrites.device("u", me), Devices.record("p", "t", 1L) + ("overrides" to true)) },
            { SessionWrites.guardDevice("u", me, SessionWrites.device("u", me), Devices.record("p", "t", 1L) + ("platform" to "windows")) },
            { SessionWrites.device("u", "a/b") },
            { SessionWrites.sessionState("a/b") },
        )
        for ((i, write) in refused.withIndex()) assertFalse("write $i was let through", runCatching { write() }.isSuccess)
        // And the step-3 guards still refuse every one of these paths.
        for (p in listOf("users/u/sessionState", "users/u/config/focusActive", "users/u/devices/$me")) {
            assertFalse(runCatching { CloudPaths.guard("u", p) }.isSuccess)
            assertFalse(runCatching { SharedHistory.guard("u", setOf(p)) }.isSuccess)
        }
    }

    // ── block list ──

    @Test fun `a followed session blocks the phone's whole list and can only add to it`() {
        val own = setOf("com.instagram.android", "com.whatsapp")
        val extra = FollowBlocks.extraApps(listOf("https://www.YouTube.com/watch?v=1", "m.reddit.com", "news.ycombinator.com", "nonsense"))
        assertEquals(setOf("com.google.android.youtube", "com.reddit.frontpage"), extra)
        val blocked = FollowBlocks.blocked(own, extra, never = setOf("com.android.settings"))
        assertTrue(blocked.containsAll(own))
        assertEquals(own + extra, blocked)
        // Nothing the remote session says removes anything, and the unblockable stay unblocked.
        assertEquals(own, FollowBlocks.blocked(own, emptySet(), emptySet()))
        assertEquals(own, FollowBlocks.blocked(own, setOf("com.android.settings"), setOf("com.android.settings")))
        assertTrue(FollowBlocks.blocked(own, setOf("com.whatsapp"), setOf("com.whatsapp")).contains("com.whatsapp"))
    }

    @Test fun `a phone start's blockedUrls are the sites its apps stand for`() {
        assertEquals(listOf("instagram.com", "youtube.com"), FollowBlocks.sitesFor(setOf("com.google.android.youtube", "com.instagram.android", "com.whatsapp")))
        assertEquals(listOf("twitter.com", "x.com"), FollowBlocks.sitesFor(setOf("com.twitter.android")))
        assertEquals(emptyList<String>(), FollowBlocks.sitesFor(emptySet()))
        assertEquals("youtube.com", FollowBlocks.host("http://www.youtube.com:443/x"))
        assertNull(FollowBlocks.host("not a site"))
    }
}
