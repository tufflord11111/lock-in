package com.lockin.android

import org.junit.Assert.assertEquals
import org.junit.Test

/** Partial credit: a broken session earns its minutes up to the last heartbeat. */
class BrokenCreditTest {

    private val min = 60_000L
    private val session = ArmedSession(
        deadline = 45 * min,
        heartbeat = 12 * min,
        heartbeatWall = 1_000_000L,
        bootCount = 3,
        segmentStart = 0,
    )

    @Test fun `a kill credits what ran up to the heartbeat`() {
        val broken = GapOutcome.Broken(5 * min, REASON_KILLED, "exit 10")
        assertEquals(12 * min, brokenCreditMs(session, broken))
    }

    @Test fun `credit from before a reboot carries over`() {
        val resumed = session.copy(segmentStart = 20 * min, heartbeat = 26 * min, creditedBeforeMs = 9 * min)
        assertEquals(15 * min, creditedToHeartbeat(resumed))
    }

    @Test fun `a heartbeat past the deadline never credits more than the session`() {
        assertEquals(45 * min, creditedToHeartbeat(session.copy(heartbeat = 50 * min)))
    }

    @Test fun `the engine's own figure wins where it's larger`() {
        val suspect = GapOutcome.Broken(0, REASON_REBOOT_CLOCK_SUSPECT, "clock", creditedMs = 20 * min)
        assertEquals(20 * min, brokenCreditMs(session, suspect))
    }
}
