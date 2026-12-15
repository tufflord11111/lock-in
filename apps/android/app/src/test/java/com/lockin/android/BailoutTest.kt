package com.lockin.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Phase 3: every path of the bail-out fuse. Times are elapsedRealtime unless named wall. */
class BailoutTest {

    private val min = 60_000L
    private val start = 1_000_000L
    private val wall0 = 1_800_000_000_000L

    /** A 25-minute session, 10 minutes in, heartbeat fresh. */
    private fun session(fuseEnd: Long? = null) = ArmedSession(
        deadline = start + 25 * min,
        heartbeat = start + 10 * min,
        heartbeatWall = wall0 + 10 * min,
        bootCount = 7,
        segmentStart = start,
        fuseEnd = fuseEnd,
    )

    private fun facts(now: Long, nowWall: Long = wall0 + (now - start), bootCount: Int = 7, userStop: String? = null) =
        GapFacts(now = now, nowWall = nowWall, bootCount = bootCount, processStartedAt = start - min, userStop = userStop)

    private fun lit(at: Long = start + 10 * min): ArmedSession =
        (Bailout.arm(session(), at, FUSE_MS, allowed = true) as ArmResult.Armed).session

    @Test fun `holding lights a 5-minute fuse and leaves the deadline alone`() {
        val s = lit()
        assertEquals(start + 15 * min, s.fuseEnd)
        assertEquals(start + 25 * min, s.deadline)
    }

    @Test fun `a second bail-out the same day is refused`() {
        assertEquals(ArmResult.Refused, Bailout.arm(session(), start + 10 * min, FUSE_MS, allowed = false))
    }

    @Test fun `arming twice, or with no session, changes nothing`() {
        assertEquals(ArmResult.Ignored, Bailout.arm(lit(), start + 11 * min, FUSE_MS, true))
        assertEquals(ArmResult.Ignored, Bailout.arm(null, start, FUSE_MS, true))
    }

    @Test fun `apps stay blocked while the fuse burns`() {
        val s = lit().copy(heartbeat = start + 14 * min)
        assertFalse(Bailout.ranOut(s, start + 14 * min))
        assertEquals(GapOutcome.Running(null), Bailout.apply(s, facts(start + 14 * min), decideGap(s, facts(start + 14 * min))))
    }

    @Test fun `keep going puts the fuse out and the original deadline stands`() {
        val s = Bailout.keepGoing(lit())
        assertEquals(null, s.fuseEnd)
        assertEquals(start + 25 * min, s.deadline)
        assertFalse(Bailout.ranOut(s, start + 20 * min))
    }

    @Test fun `the fuse running out ends the session as bailed out with 0 minutes`() {
        val s = lit().copy(heartbeat = start + 15 * min)
        val f = facts(start + 15 * min + 1)
        val out = Bailout.apply(s, f, decideGap(s, f))
        assertEquals(REASON_BAILED_OUT, (out as GapOutcome.Ended).reason)
        assertEquals(0L, out.creditedMs)
    }

    @Test fun `the session's own end during the fuse completes it`() {
        // A fuse that would run out at 27, after the 25-minute deadline (lit by an older version: arming now refuses
        // it in the last 5 minutes).
        assertEquals(ArmResult.TooLate, Bailout.arm(session(), start + 22 * min, FUSE_MS, allowed = true))
        val s = session().copy(fuseEnd = start + 27 * min, heartbeat = start + 25 * min)
        assertFalse(Bailout.ranOut(s, start + 25 * min))
        val f = facts(start + 25 * min)
        val out = Bailout.apply(s, f, decideGap(s, f))
        assertEquals(REASON_COMPLETE, (out as GapOutcome.Ended).reason)
        assertEquals(25 * min, out.creditedMs)
        assertEquals(3 * min, Bailout.endsIn(s, start + 22 * min))
    }

    @Test fun `past the deadline, a fuse that would have gone first still bails out`() {
        val s = lit().copy(heartbeat = start + 25 * min)
        val f = facts(start + 25 * min)
        assertEquals(REASON_BAILED_OUT, (Bailout.apply(s, f, decideGap(s, f)) as GapOutcome.Ended).reason)
    }

    @Test fun `a reboot during the fuse resumes it with what was left, less the off-time`() {
        // Lit at 10 min (runs out at 15), heartbeat at 11, phone off for 1 minute, back 20 s into the new boot.
        val s = lit().copy(heartbeat = start + 11 * min, heartbeatWall = wall0 + 11 * min)
        val f = facts(now = 20_000, nowWall = wall0 + 12 * min, bootCount = 8)
        val out = Bailout.apply(s, f, decideGap(s, f))
        assertTrue(out is GapOutcome.Resumed)
        val next = nextSession(s, out, f)!!
        // 4 minutes were left at the heartbeat; 1 minute was off.
        assertEquals(20_000 + 3 * min, next.fuseEnd)
        assertEquals(20_000 + 13 * min, next.deadline)
    }

    @Test fun `a fuse that ran out while the phone was off bails out at the reboot`() {
        val s = lit().copy(heartbeat = start + 11 * min, heartbeatWall = wall0 + 11 * min)
        val f = facts(now = 20_000, nowWall = wall0 + 16 * min, bootCount = 8)
        assertEquals(REASON_BAILED_OUT, (Bailout.apply(s, f, decideGap(s, f)) as GapOutcome.Ended).reason)
    }

    @Test fun `a force stop during the fuse is broken as killed, not bailed out`() {
        val s = lit()
        val f = facts(start + 12 * min, userStop = "exit 10")
        val out = Bailout.apply(s, f, decideGap(s, f))
        assertEquals(REASON_KILLED, (out as GapOutcome.Broken).reason)
    }

    @Test fun `moving the clock doesn't move the fuse`() {
        val s = lit()
        // An hour forward on the wall clock, one minute on elapsedRealtime.
        val f = facts(start + 11 * min, nowWall = wall0 + 71 * min)
        assertFalse(Bailout.ranOut(s, f.now))
        assertEquals(GapOutcome.Running(null), Bailout.apply(s, f, decideGap(s, f)))
        assertEquals(4 * min, Bailout.endsIn(s, f.now))
    }
}
