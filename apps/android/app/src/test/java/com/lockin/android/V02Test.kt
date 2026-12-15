package com.lockin.android

import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.android.play.core.review.ReviewInfo
import com.google.android.play.core.review.ReviewManager
import com.google.android.play.core.review.testing.FakeReviewManager
import com.lockin.android.cloud.CloudRecord
import com.lockin.android.domain.FeedbackMail
import com.lockin.android.domain.FinishCopy
import com.lockin.android.domain.FinishKind
import com.lockin.android.domain.GoalCelebration
import com.lockin.android.domain.Progress
import com.lockin.android.domain.ReviewRules
import com.lockin.android.domain.SessionEntry
import com.lockin.android.domain.Status
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.time.LocalDateTime
import java.time.ZoneId

private val Z: ZoneId = ZoneId.of("Asia/Singapore")
private fun at(d: Int, h: Int, mi: Int = 0): Long = LocalDateTime.of(2026, 11, d, h, mi).atZone(Z).toInstant().toEpochMilli()
private const val MIN = 60_000L

private fun session(reason: String, end: Long, credited: Int = 25, shows: Int = 0, blocked: Int = 3) =
    SessionEntry(SessionEntry.idFor(end), end, end - 25 * MIN, 25 * MIN, credited * MIN, reason, shows = shows, blocked = blocked)

/** v0.2 "peak-end": the finish screen, the weekly-goal screen, the review card, the plan screen, screen-off pauses. */
class FinishRoutingTest {

    @Test fun `completed gets the celebration, bail-out and nothing-counted get the calm screen`() {
        assertEquals(FinishKind.Completed, FinishCopy.kind(session("complete", at(23, 10))))
        // A bail-out never counts, whatever ran.
        assertEquals(FinishKind.NotCounted, FinishCopy.kind(session("bailed-out", at(23, 10), credited = 20)))
        assertEquals(FinishKind.NotCounted, FinishCopy.kind(session("killed", at(23, 10), credited = 0)))
        assertEquals(FinishKind.NotCounted, FinishCopy.kind(session("permission-removed", at(23, 10), credited = 0)))
    }

    @Test fun `stopped early keeps its minutes, a break, or under a minute, doesn't count`() {
        assertEquals(FinishKind.StoppedEarly(12), FinishCopy.kind(session("killed", at(23, 10), credited = 12)))
        for (credited in listOf(0, 1, 12, 24)) {
            assertEquals(FinishKind.NotCounted, FinishCopy.kind(session("bailed-out", at(23, 10), credited = credited)))
        }
        for (reason in listOf("killed", "restricted", "permission-removed", "reboot-ended")) {
            assertEquals(FinishKind.StoppedEarly(12), FinishCopy.kind(session(reason, at(23, 10), credited = 12)))
        }
        assertEquals(FinishKind.NotCounted, FinishCopy.kind(SessionEntry("x", at(23, 10), at(23, 9), 25 * MIN, 59_000, "killed")))
        assertEquals("3 of 5 this week", FinishCopy.week(3, 5))
        assertEquals("3 this week", FinishCopy.week(3, null))
    }

    @Test fun `the block-screen count and app count stay local - the upload shape is unchanged`() {
        val e = session("complete", at(23, 10), shows = 9, blocked = 4)
        assertEquals(e, SessionEntry.decode(e.encode()))
        assertEquals(setOf("minutes", "timestamp", "status", "reason", "device"), CloudRecord.of(e).keys)
        assertEquals(setOf("minutes", "timestamp", "status", "reason", "device", "bailedOut"), CloudRecord.of(session("bailed-out", at(23, 10), shows = 2)).keys)
        // Records saved before v0.2 read as 0 apps.
        assertEquals(0, SessionEntry.decode(e.encode().replace("&blocked=4", ""))!!.blocked)
    }
}

class GoalCelebrationTest {
    // Monday 23 November 2026 is the week's start.
    private val week = Progress.weekStart(at(25, 12), Z)
    private val earlier = listOf(23, 24, 25, 26).map { session("complete", at(it, 9)) }

    @Test fun `the session that reaches the goal is celebrated`() {
        val fifth = session("complete", at(27, 9))
        assertEquals(week, GoalCelebration.due(fifth, earlier + fifth, 5, null, Z))
        assertEquals("Goal done: 5 sessions this week.", GoalCelebration.copy(5))
    }

    @Test fun `once per week`() {
        val fifth = session("complete", at(27, 9))
        assertNull(GoalCelebration.due(fifth, earlier + fifth, 5, celebratedWeek = week, zone = Z))
        // Past the goal: the 6th doesn't celebrate again.
        val sixth = session("complete", at(28, 9))
        assertNull(GoalCelebration.due(sixth, earlier + fifth + sixth, 5, null, Z))
    }

    @Test fun `next week celebrates again, last week's sessions don't count toward it`() {
        val nextMonday = Progress.weekStart(at(30, 12), Z)
        val log = earlier + session("complete", at(27, 9)) + listOf(30).map { session("complete", at(it, 9)) }
        val first = session("complete", at(30, 18))
        assertNull(GoalCelebration.due(first, log + first, 5, celebratedWeek = week, zone = Z))
        val three = listOf(at(30, 9), at(30, 12), at(30, 18)).map { session("complete", it) }
        assertEquals(nextMonday, GoalCelebration.due(three.last(), earlier + three, 3, celebratedWeek = week, zone = Z))
    }

    @Test fun `bail-outs, broken sessions and no goal never celebrate`() {
        val bail = session("bailed-out", at(27, 9))
        assertNull(GoalCelebration.due(bail, earlier + bail, 5, null, Z))
        val broken = session("killed", at(27, 9), credited = 20)
        assertNull(GoalCelebration.due(broken, earlier + broken, 5, null, Z))
        val fifth = session("complete", at(27, 9))
        assertNull(GoalCelebration.due(fifth, earlier + fifth, null, null, Z))
    }
}

class ReviewEligibilityTest {
    private val now = at(29, 12)
    private val day = 24 * 60 * MIN

    @Test fun `only after a completed session, from the 2nd on`() {
        assertFalse(ReviewRules.eligible(Status.COMPLETED, 1, null, now, sessionRunning = false))
        assertTrue(ReviewRules.eligible(Status.COMPLETED, 2, null, now, sessionRunning = false))
        assertFalse(ReviewRules.eligible(Status.BAILED_OUT, 5, null, now, sessionRunning = false))
        assertFalse(ReviewRules.eligible(Status.ABORTED, 5, null, now, sessionRunning = false))
    }

    @Test fun `never during a session`() {
        assertFalse(ReviewRules.eligible(Status.COMPLETED, 5, null, now, sessionRunning = true))
    }

    @Test fun `at most once in 30 days`() {
        assertFalse(ReviewRules.eligible(Status.COMPLETED, 5, now - 29 * day, now, false))
        assertTrue(ReviewRules.eligible(Status.COMPLETED, 5, now - 30 * day, now, false))
        // A launch time far in the future (clock was wrong) doesn't block it forever.
        assertTrue(ReviewRules.eligible(Status.COMPLETED, 5, now + 400 * day, now, false))
        assertFalse(ReviewRules.eligible(Status.COMPLETED, 5, now + 2 * day, now, false))
    }

    @Test fun `at most one request of ours in 7 days, whether Play answered or not`() {
        assertFalse(ReviewRules.eligible(Status.COMPLETED, 5, null, now, false, lastAskWall = now - 6 * day))
        assertTrue(ReviewRules.eligible(Status.COMPLETED, 5, null, now, false, lastAskWall = now - 7 * day))
        // Both rules hold: a flow Play returned 10 days ago still blocks, though the ask was over 7 days back.
        assertFalse(ReviewRules.eligible(Status.COMPLETED, 5, now - 10 * day, now, false, lastAskWall = now - 10 * day))
        assertTrue(ReviewRules.eligible(Status.COMPLETED, 5, now - 31 * day, now, false, lastAskWall = now - 8 * day))
        // A wrong clock back then doesn't block it forever.
        assertTrue(ReviewRules.eligible(Status.COMPLETED, 5, null, now, false, lastAskWall = now + 400 * day))
    }

    @Test fun `waits for the finish screen's entry`() {
        assertEquals(1_500L, ReviewRules.DELAY_MS)
    }
}

/** Play's FakeReviewManager needs a real Context, so these run under Robolectric. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ReviewFlowTest {
    private val context: android.content.Context get() = RuntimeEnvironment.getApplication()


    @Test fun `asks Play through the review manager and hands the flow on`() = runTest {
        val fake = FakeReviewManager(context)
        var launched: ReviewInfo? = null
        var asked = 0
        assertTrue(ReviewFlow.run(fake, onAsk = { asked++ }) { launched = it })
        assertNotNull(launched)
        assertEquals(1, asked)
    }

    @Test fun `a failure shows nothing and throws nothing`() = runTest {
        val failing = object : ReviewManager {
            override fun requestReviewFlow(): Task<ReviewInfo> = Tasks.forException(IllegalStateException("no Play Store"))
            override fun launchReviewFlow(activity: android.app.Activity, info: ReviewInfo): Task<Void> = Tasks.forResult(null)
        }
        var launched = false
        var asked = 0
        // The attempt is recorded even though Play never answered.
        assertFalse(ReviewFlow.run(failing, onAsk = { asked++ }) { launched = true })
        assertFalse(launched)
        assertEquals(1, asked)
        // The launch itself failing is quiet too.
        assertFalse(ReviewFlow.run(FakeReviewManager(context)) { throw IllegalStateException("quota") })
    }
}

class FeedbackMailTest {
    @Test fun `feedback email carries versions only`() {
        val uri = FeedbackMail.uri("0.2.0", "16", 36)
        assertTrue(uri.startsWith("mailto:support@lockinme.com?subject=Lock-In%20feedback&body="))
        assertFalse(uri.contains("+"))
        assertTrue(java.net.URLDecoder.decode(uri, "UTF-8").endsWith("Lock-In 0.2.0\nAndroid 16 (API 36)"))
    }
}

class ScreenOffPauseTest {
    private val deadline = 1_000_000L

    @Test fun `screen off - no usage checks`() {
        assertTrue(PollPlan.queryUsage(screenOn = true))
        assertFalse(PollPlan.queryUsage(screenOn = false))
    }

    @Test fun `screen on - every second`() {
        assertEquals(1_000L, PollPlan.waitMs(true, 0, 500_000, deadline, null, 499_000))
        assertEquals(700L, PollPlan.waitMs(true, 300, 500_000, deadline, null, 499_000))
    }

    @Test fun `screen off - waits for the heartbeat, the fuse or the end, whichever is first`() {
        // Heartbeat due in 20 s.
        assertEquals(20_000L, PollPlan.waitMs(false, 0, 500_000, deadline, null, 490_000))
        // The session ends in 5 s: wake for it.
        assertEquals(5_000L, PollPlan.waitMs(false, 0, deadline - 5_000, deadline, null, deadline - 6_000))
        // The fuse runs out in 3 s.
        assertEquals(3_000L, PollPlan.waitMs(false, 0, 500_000, deadline, 503_000, 499_000))
        // Never longer than a heartbeat, never shorter than a tick.
        assertEquals(HEARTBEAT_MS, PollPlan.waitMs(false, 0, 500_000, deadline, null, 500_000))
        assertEquals(1_000L, PollPlan.waitMs(false, 0, 500_000, deadline, null, 400_000))
        assertEquals(1_000L, PollPlan.waitMs(false, 0, deadline + 10, deadline, null, 499_000))
    }

    @Test fun `screen on or unlock wakes a paused watcher at once`() = runTest {
        val gate = ScreenGate(initiallyOn = true)
        gate.screenOff()
        assertFalse(gate.on)
        // Paused: nothing wakes it.
        assertNull(withTimeoutOrNull(50) { gate.wake.receive() })
        gate.screenOn()
        assertTrue(gate.on)
        assertNotNull(withTimeoutOrNull(50) { gate.wake.receive() })
    }
}
