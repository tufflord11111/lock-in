package com.lockin.android

import org.junit.Assert.assertEquals
import org.junit.Test

private const val MIN = 60_000L
private const val WALL = 1_000_000 * MIN

class GapRulesTest {

    // A 25-minute session that started 1000 min into boot 1. Times read as minutes into the session.
    private val start = 1000 * MIN
    private fun at(minutes: Double) = start + (minutes * MIN).toLong()
    private fun wall(minutes: Double) = WALL + (minutes * MIN).toLong()
    private fun afterBoot(minutes: Double) = (minutes * MIN).toLong()

    private fun session(
        heartbeat: Double,
        uncredited: Long = 0,
        creditedBefore: Long = 0,
        segmentStart: Double = 0.0,
        bootWaitSince: Long? = null,
    ) = ArmedSession(
        deadline = at(25.0),
        heartbeat = at(heartbeat),
        heartbeatWall = wall(heartbeat),
        bootCount = 1,
        segmentStart = at(segmentStart),
        creditedBeforeMs = creditedBefore,
        uncreditedMs = uncredited,
        bootWaitSince = bootWaitSince,
    )

    // Same boot as the session, clock in step, in a newer process than its heartbeat, unless a test says otherwise.
    private fun facts(
        now: Double,
        clock: Double = now,
        restricted: Boolean = false,
        bootBroadcast: Boolean = false,
        userStop: String? = null,
        checkGap: Boolean = true,
        processStartedAt: Double = now - 0.1,
    ) = GapFacts(at(now), wall(clock), 1, at(processStartedAt), restricted, bootBroadcast, userStop, checkGap)

    // In boot 2, [uptime] minutes after it began, with the clock showing [clock] minutes into the session.
    private fun rebootFacts(
        uptime: Double,
        clock: Double,
        bootBroadcast: Boolean = false,
        userStop: String? = null,
        autoTime: Boolean = true,
    ) = GapFacts(afterBoot(uptime), wall(clock), 2, afterBoot(uptime - 0.1), false, bootBroadcast, userStop, true, autoTime)

    // Boot 2, [uptime] minutes in, with the clock reading exactly [nowWall].
    private fun rebootAt(uptime: Double, nowWall: Long, autoTime: Boolean = false) =
        GapFacts(afterBoot(uptime), nowWall, 2, afterBoot(uptime - 0.1), bootBroadcast = true, autoTime = autoTime)

    @Test fun `reboot seen resumes and leaves the off-time uncredited`() {
        val outcome = decideGap(session(10.0), rebootFacts(uptime = 0.5, clock = 11.0, bootBroadcast = true))
        assertEquals(GapOutcome.Resumed(MIN, afterBoot(0.5) + 14 * MIN, 10 * MIN, null), outcome)
    }

    @Test fun `a reboot gap over the limit still resumes`() {
        val outcome = decideGap(session(10.0), rebootFacts(uptime = 0.5, clock = 18.0, bootBroadcast = true))
        assertEquals(GapOutcome.Resumed(8 * MIN, afterBoot(0.5) + 7 * MIN, 10 * MIN, null), outcome)
    }

    @Test fun `opened before the broadcast resumes and waits for it`() {
        val outcome = decideGap(session(10.0), rebootFacts(uptime = 0.5, clock = 18.0))
        assertEquals(GapOutcome.Resumed(8 * MIN, afterBoot(0.5) + 7 * MIN, 10 * MIN, afterBoot(0.5)), outcome)
    }

    @Test fun `the broadcast ends the wait`() {
        val waiting = session(18.5, uncredited = 8 * MIN, bootWaitSince = at(18.0))
        assertEquals(GapOutcome.Running(), decideGap(waiting, facts(now = 19.0, bootBroadcast = true)))
    }

    @Test fun `the broadcast ends the wait even with a live poller`() {
        val waiting = session(18.5, bootWaitSince = at(18.0))
        assertEquals(GapOutcome.Running(), decideGap(waiting, facts(now = 19.0, bootBroadcast = true, checkGap = false)))
    }

    @Test fun `still waiting inside the window`() {
        val waiting = session(19.0, bootWaitSince = at(18.0))
        assertEquals(GapOutcome.Running(at(18.0)), decideGap(waiting, facts(now = 19.5)))
    }

    @Test fun `no broadcast after the wait breaks the session`() {
        val waiting = session(21.0, uncredited = 8 * MIN, bootWaitSince = at(18.0))
        val outcome = decideGap(waiting, facts(now = 21.5))
        assertEquals(REASON_REBOOT_NO_RESTART, (outcome as GapOutcome.Broken).reason)
        assertEquals(8 * MIN, outcome.gapMs)
    }

    @Test fun `deadline passed while off ends the session with only the minutes before the gap`() {
        val outcome = decideGap(session(10.0), rebootFacts(uptime = 1.0, clock = 40.0, bootBroadcast = true))
        assertEquals(GapOutcome.Ended(10 * MIN, 15 * MIN, REASON_REBOOT_ENDED), outcome)
    }

    @Test fun `off-time from an earlier reboot stays uncredited when a later one ends the session`() {
        val second = session(10.0, uncredited = 2 * MIN, creditedBefore = 5 * MIN, segmentStart = 7.0)
        val outcome = decideGap(second, rebootFacts(uptime = 1.0, clock = 40.0))
        assertEquals(GapOutcome.Ended(8 * MIN, 17 * MIN, REASON_REBOOT_ENDED), outcome)
    }

    @Test fun `deadline passed while off ends it even before the broadcast`() {
        val outcome = decideGap(session(10.0), rebootFacts(uptime = 1.0, clock = 40.0))
        assertEquals(REASON_REBOOT_ENDED, (outcome as GapOutcome.Ended).reason)
    }

    @Test fun `frozen process breaks as restricted even with the setting turned off`() {
        val outcome = decideGap(session(10.0), facts(now = 13.0, processStartedAt = 1.0))
        assertEquals(GapOutcome.Broken(3 * MIN, REASON_RESTRICTED, "heartbeat ${wall(10.0)}"), outcome)
    }

    @Test fun `restricted setting breaks as restricted in a new process`() {
        val outcome = decideGap(session(10.0), facts(now = 13.0, restricted = true))
        assertEquals(REASON_RESTRICTED, (outcome as GapOutcome.Broken).reason)
    }

    @Test fun `dead process with no reboot breaks as killed`() {
        val outcome = decideGap(session(10.0), facts(now = 13.0))
        assertEquals(GapOutcome.Broken(3 * MIN, REASON_KILLED, "heartbeat ${wall(10.0)}"), outcome)
    }

    @Test fun `a boot broadcast without a reboot does not excuse a gap`() {
        val outcome = decideGap(session(10.0), facts(now = 13.0, bootBroadcast = true))
        assertEquals(REASON_KILLED, (outcome as GapOutcome.Broken).reason)
    }

    @Test fun `moving the clock past the deadline keeps the session running`() {
        val outcome = decideGap(session(10.0), facts(now = 10.5, clock = 500.0))
        assertEquals(GapOutcome.Running(), outcome)
    }

    @Test fun `moving the clock is not a reboot or a gap for a dead process`() {
        val outcome = decideGap(session(10.0), facts(now = 11.0, clock = 500.0))
        assertEquals(GapOutcome.Running(), outcome)
    }

    @Test fun `a real gap is measured without the clock`() {
        val outcome = decideGap(session(10.0), facts(now = 13.0, clock = 500.0))
        assertEquals(GapOutcome.Broken(3 * MIN, REASON_KILLED, "heartbeat ${wall(10.0)}"), outcome)
    }

    @Test fun `moving the clock back does not hide a real gap`() {
        val outcome = decideGap(session(10.0), facts(now = 13.0, clock = -500.0))
        assertEquals(REASON_KILLED, (outcome as GapOutcome.Broken).reason)
    }

    @Test fun `a session past its real end earns the real minutes whatever the clock says`() {
        val outcome = decideGap(session(24.5), facts(now = 25.5, clock = 500.0))
        assertEquals(GapOutcome.Ended(25 * MIN, 0, REASON_COMPLETE), outcome)
    }

    @Test fun `a forward jump with a reboot ends the session early with only real minutes`() {
        val outcome = decideGap(session(10.0), rebootFacts(uptime = 1.0, clock = 500.0))
        assertEquals(GapOutcome.Ended(10 * MIN, 15 * MIN, REASON_REBOOT_ENDED), outcome)
    }

    @Test fun `a backward jump with a reboot counts no off-time and no extra credit`() {
        val outcome = decideGap(session(10.0), rebootFacts(uptime = 1.0, clock = -500.0))
        assertEquals(GapOutcome.Resumed(0, afterBoot(1.0) + 15 * MIN, 10 * MIN, afterBoot(1.0)), outcome)
    }

    @Test fun `elapsed time running backwards is a reboot even with no boot counter`() {
        val noCounter = GapFacts(afterBoot(1.0), wall(11.0), 1, afterBoot(0.9), bootBroadcast = true)
        val outcome = decideGap(session(10.0), noCounter)
        assertEquals(GapOutcome.Resumed(MIN, afterBoot(1.0) + 14 * MIN, 10 * MIN, null), outcome)
    }

    @Test fun `a user stop breaks even across a reboot`() {
        val outcome = decideGap(session(10.0), rebootFacts(uptime = 0.5, clock = 18.0, bootBroadcast = true, userStop = "exit 10"))
        assertEquals(GapOutcome.Broken(8 * MIN, REASON_KILLED, "exit 10"), outcome)
    }

    private fun exit(pid: Int, stamp: Long, userStop: Boolean = true) = ExitRecord(exitId(pid, stamp), userStop, "exit $pid")

    @Test fun `a new user stop counts even with a stamp older than the ones seen`() {
        val records = listOf(exit(200, 5000), exit(100, 1000))
        assertEquals(records[1], findUserStop(records, setOf(exitId(200, 5000))))
    }

    @Test fun `a new user stop counts even with a stamp newer than the clock says it is`() {
        val records = listOf(exit(300, 9000), exit(200, 5000))
        assertEquals(records[0], findUserStop(records, setOf(exitId(200, 5000))))
    }

    @Test fun `user stops already seen do not count`() {
        val records = listOf(exit(200, 5000), exit(100, 1000))
        assertEquals(null, findUserStop(records, setOf(exitId(200, 5000), exitId(100, 1000))))
    }

    @Test fun `a new exit that is not a user stop does not count`() {
        assertEquals(null, findUserStop(listOf(exit(200, 5000, userStop = false)), emptySet()))
    }

    @Test fun `the same pid and a new stamp is a new record`() {
        val records = listOf(exit(200, 6000))
        assertEquals(records[0], findUserStop(records, setOf(exitId(200, 5000))))
    }

    @Test fun `a record Android dropped and brought back at a reboot still counts as seen`() {
        val beforeDrop = rememberExits(emptySet(), listOf(exit(100, 1000), exit(200, 5000)))
        val afterDrop = rememberExits(beforeDrop, listOf(exit(200, 5000)))
        assertEquals(null, findUserStop(listOf(exit(100, 1000)), afterDrop))
    }

    @Test fun `remembered exits stop at the limit and drop the oldest stamps`() {
        val records = (1..MAX_SEEN_EXITS + 5).map { exit(it, it.toLong()) }
        val seen = rememberExits(emptySet(), records)
        assertEquals(MAX_SEEN_EXITS, seen.size)
        assertEquals(true, exitId(MAX_SEEN_EXITS + 5, (MAX_SEEN_EXITS + 5).toLong()) in seen)
        assertEquals(false, exitId(1, 1) in seen)
    }

    @Test fun `a forward jump of 490 min leaves the saved deadline and the credit alone`() {
        val before = session(10.0)
        val facts = facts(now = 10.5, clock = 500.5)
        val outcome = decideGap(before, facts)
        assertEquals(GapOutcome.Running(), outcome)
        // nextSession is what reconcile writes back to DataStore.
        val saved = nextSession(before, outcome, facts)!!
        assertEquals(before.deadline, saved.deadline)
        assertEquals(25 * MIN, creditedToDeadline(saved))
    }

    @Test fun `a hand-set clock that ends the session at a reboot is a break, with the minutes to the heartbeat`() {
        val before = session(10.0)
        val facts = rebootFacts(uptime = 1.0, clock = 500.0, autoTime = false)
        val outcome = decideGap(before, facts)
        assertEquals(
            GapOutcome.Broken(490 * MIN, REASON_REBOOT_CLOCK_SUSPECT, "clock set by hand, credited ${10 * MIN}, heartbeat ${wall(10.0)}", 10 * MIN),
            outcome,
        )
        assertEquals(null, nextSession(before, outcome, facts))
    }

    @Test fun `with automatic time on, the same reboot ends the session as before`() {
        val outcome = decideGap(session(10.0), rebootFacts(uptime = 1.0, clock = 500.0, autoTime = true))
        assertEquals(GapOutcome.Ended(10 * MIN, 15 * MIN, REASON_REBOOT_ENDED), outcome)
    }

    @Test fun `a jump that re-anchored the heartbeat counts only real off-time at a reboot`() {
        val jumpedWall = wall(10.0) + 1000 + 600 * MIN
        assertEquals(true, isClockJump(clockJumpMs(at(10.0), wall(10.0), at(10.0) + 1000, jumpedWall)))
        // The poller saves a heartbeat on the jump. The phone reboots 5 s later and is off for 40 s.
        val anchored = session(10.0).copy(heartbeat = at(10.0) + 1000, heartbeatWall = jumpedWall)
        val facts = rebootAt(uptime = 0.5, nowWall = jumpedWall + 45_000)
        val outcome = decideGap(anchored, facts) as GapOutcome.Resumed
        assertEquals(45_000, outcome.offMs)
        assertEquals(10 * MIN + 1000, outcome.creditedBeforeMs)
        assertEquals(facts.now + (15 * MIN - 1000) - 45_000, outcome.deadline)
    }

    @Test fun `a back jump of 1 h then a reboot resumes with the remaining time less real off-time`() {
        val jumpedWall = wall(10.0) + 1000 - 60 * MIN
        val anchored = session(10.0).copy(heartbeat = at(10.0) + 1000, heartbeatWall = jumpedWall)
        val facts = rebootAt(uptime = 0.5, nowWall = jumpedWall + MIN)
        val outcome = decideGap(anchored, facts)
        assertEquals(GapOutcome.Resumed(MIN, facts.now + (15 * MIN - 1000) - MIN, 10 * MIN + 1000, null), outcome)
    }

    @Test fun `the clock moving under a minute is not a jump`() {
        assertEquals(false, isClockJump(clockJumpMs(0, WALL, 1000, WALL + 1000 + 59_000)))
    }

    @Test fun `the clock moving over a minute either way is a jump`() {
        assertEquals(61_000, clockJumpMs(0, WALL, 1000, WALL + 1000 + 61_000))
        assertEquals(true, isClockJump(61_000))
        assertEquals(true, isClockJump(clockJumpMs(0, WALL, 1000, WALL + 1000 - 61_000)))
    }

    @Test fun `sleep moves both clocks and is not a jump`() {
        assertEquals(0, clockJumpMs(0, WALL, 10 * MIN, WALL + 10 * MIN))
    }

    @Test fun `a gap inside the limit carries on`() {
        assertEquals(GapOutcome.Running(), decideGap(session(10.0), facts(now = 11.5)))
    }

    @Test fun `exactly at the limit carries on`() {
        assertEquals(GapOutcome.Running(), decideGap(session(10.0), facts(now = 12.0)))
    }

    @Test fun `a live poller ignores a stale heartbeat`() {
        assertEquals(GapOutcome.Running(), decideGap(session(10.0), facts(now = 18.0, checkGap = false)))
    }

    @Test fun `gap stops counting at the deadline`() {
        val outcome = decideGap(session(24.5), facts(now = 60.0))
        assertEquals(GapOutcome.Ended(25 * MIN, 0, REASON_COMPLETE), outcome)
    }

    @Test fun `a finished session loses only the off-time`() {
        // 10 min before a reboot, 8 min off, 7 min after it.
        val resumed = ArmedSession(
            deadline = afterBoot(7.5),
            heartbeat = afterBoot(7.0),
            heartbeatWall = wall(24.5),
            bootCount = 2,
            segmentStart = afterBoot(0.5),
            creditedBeforeMs = 10 * MIN,
            uncreditedMs = 8 * MIN,
        )
        assertEquals(17 * MIN, creditedToDeadline(resumed))
    }
}
