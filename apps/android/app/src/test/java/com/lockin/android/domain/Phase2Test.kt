package com.lockin.android.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

private val ZONE: ZoneId = ZoneId.of("Asia/Ho_Chi_Minh")
private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int = 0): Long =
    LocalDateTime.of(y, mo, d, h, mi).atZone(ZONE).toInstant().toEpochMilli()

class SessionLengthTest {

    @Test fun `release builds offer 15 quick, 25 and 50 flow (custom is its own chip)`() {
        assertEquals(listOf(15, 25, 50), SessionLength.choices(debug = false).map { it.minutes })
        assertEquals(listOf("quick", "", "flow"), SessionLength.choices(debug = false).map { it.label })
    }

    @Test fun `DEV 2 min exists only in debug builds`() {
        assertTrue(SessionLength.Dev in SessionLength.choices(debug = true))
        assertNull(SessionLength.forMinutes(2, debug = false))
        assertEquals(SessionLength.Dev, SessionLength.forMinutes(2, debug = true))
        assertEquals(2 * 60_000L, SessionLength.Dev.ms)
    }
}

class SessionTextTest {

    @Test fun `ends at is now plus what's left, on the clock as it reads now`() {
        val deadline = 100_000L + 25 * 60_000L
        val wall = at(2026, 11, 10, 15, 15)
        assertEquals(at(2026, 11, 10, 15, 40), SessionText.endsAtWall(deadline, 100_000L, wall))
    }

    @Test fun `a clock jump moves ends-at but not the time left`() {
        val deadline = 25 * 60_000L
        val before = SessionText.endsAtWall(deadline, 60_000L, at(2026, 11, 10, 15, 16))
        // Ten seconds later the clock has been set an hour ahead; elapsedRealtime moved ten seconds.
        val after = SessionText.endsAtWall(deadline, 70_000L, at(2026, 11, 10, 16, 16) + 10_000)
        assertEquals("3:40 pm", SessionText.clock(before, ZONE, is24h = false))
        assertEquals("4:40 pm", SessionText.clock(after, ZONE, is24h = false))
        assertEquals(SessionText.countdown(deadline - 60_000L - 10_000), SessionText.countdown(deadline - 70_000L))
    }

    @Test fun `clock follows the phone's 12 or 24 hour setting`() {
        assertEquals("3:40 pm", SessionText.clock(at(2026, 11, 10, 15, 40), ZONE, is24h = false))
        assertEquals("15:40", SessionText.clock(at(2026, 11, 10, 15, 40), ZONE, is24h = true))
        assertEquals("9:05 am", SessionText.clock(at(2026, 11, 10, 9, 5), ZONE, is24h = false))
    }

    @Test fun `countdown rounds up to the second and shows hours past 60 minutes`() {
        assertEquals("18:42", SessionText.countdown(18 * 60_000L + 41_001))
        assertEquals("0:01", SessionText.countdown(1))
        assertEquals("0:00", SessionText.countdown(-5))
        assertEquals("1:30:00", SessionText.countdown(90 * 60_000L))
    }

    @Test fun `minutes left for the block screen and the notification`() {
        // Account check: the session and block screens round up like the notification, then "under a minute".
        assertEquals("19 minutes left", SessionText.minutesLeft(18 * 60_000L + 42_000))
        assertEquals("2 minutes left", SessionText.minutesLeft(115_000)) // the run's 1:55 read "1 minute left"
        assertEquals("2 minutes left", SessionText.minutesLeft(60_001))
        assertEquals("Under a minute left", SessionText.minutesLeft(60_000))
        assertEquals("Under a minute left", SessionText.minutesLeft(30_000))
        assertEquals("Under a minute left", SessionText.minutesLeft(0))
        assertEquals("25 minutes left", SessionText.minutesLeft(25 * 60_000L))
        // QA item 10: the notification rounds up, then says "under a minute".
        assertEquals("19 min left · blocking 4 apps", SessionText.notificationText(18 * 60_000L + 42_000, 4))
        assertEquals("2 min left · blocking 1 app", SessionText.notificationText(60_001, 1))
        assertEquals("Under a minute left · blocking 1 app", SessionText.notificationText(60_000, 1))
        assertEquals("Under a minute left · blocking 1 app", SessionText.notificationText(30_000, 1))
    }

    @Test fun `bail-out lines`() {
        assertEquals("Taking a break · 4:12 left", SessionText.fuseTitle(4 * 60_000L + 12_000))
        assertEquals("Taking a break: this session ends in 0:30", SessionText.overlayFuse(30_000))
        assertEquals("Hold 2 s, then 5 min. Doesn't count. 1 left today.", SessionText.bailCaption(1))
        assertEquals("Hold 2 s, then 5 min. Doesn't count. 0 left today.", SessionText.bailCaption(0))
        assertEquals("After 5 minutes your apps open. Today's session won't count. You have 1 break left today.", SessionText.breakSheet(1))
        assertEquals("After 5 minutes your apps open. Today's session won't count. You have 2 breaks left today.", SessionText.breakSheet(2))
        assertEquals("After 5 minutes your apps open. Today's session won't count. You have no breaks left today.", SessionText.breakSheet(0))
    }

    @Test fun `app lists show two names then a count`() {
        assertEquals("TikTok", SessionText.apps(listOf("TikTok")))
        assertEquals("TikTok, YouTube", SessionText.apps(listOf("TikTok", "YouTube")))
        assertEquals("TikTok, YouTube +2", SessionText.apps(listOf("TikTok", "YouTube", "Chrome", "Zalo")))
    }

    @Test fun `the session labels`() {
        assertEquals("Locked in · 25 min", SessionText.label(25))
        assertEquals("Locked in until 3:40 pm", SessionText.until("3:40 pm"))
        assertEquals("You're locked in until 3:40 pm", SessionText.overlayUntil("3:40 pm"))
    }
}

class AlertTextTest {

    @Test fun `battery settings break, with partial credit`() {
        val a = AlertText.forBreak("restricted", 12 * 60_000L + 20_000, "3:12 pm", forceStop = false)!!
        assertEquals("Your session broke", a.title)
        assertEquals("Your phone's battery settings stopped Lock-In at 3:12 pm. The 12 minutes before that still count.", a.text)
        assertTrue(a.fixable)
    }

    @Test fun `a force stop says so, a kill by the phone says that`() {
        assertEquals(
            "Lock-In was force-stopped at 3:12 pm. The 1 minute before that still counts.",
            AlertText.forBreak("killed", 60_000, "3:12 pm", forceStop = true)!!.text,
        )
        assertEquals(
            "Your phone stopped Lock-In at 3:12 pm. It stopped before a full minute counted.",
            AlertText.forBreak("killed", 59_000, "3:12 pm", forceStop = false)!!.text,
        )
    }

    @Test fun `a reboot that couldn't restart`() {
        assertEquals(
            "Your phone restarted and Lock-In couldn't start again. The 7 minutes before the restart still count.",
            AlertText.forBreak("reboot-no-restart", 7 * 60_000L, "3:12 pm", forceStop = false)!!.text,
        )
    }

    @Test fun `a hand-set clock is unconfirmed, not broken, and has no fix button`() {
        val a = AlertText.forBreak("reboot-clock-suspect", 9 * 60_000L, "3:12 pm", forceStop = false)!!
        assertEquals("We couldn't confirm your session", a.title)
        assertEquals(
            "Your phone restarted and its clock was set by hand, so we can't tell how long it was off. " +
                "The 9 minutes before the restart count; the rest doesn't.",
            a.text,
        )
        assertFalse(a.fixable)
    }

    @Test fun `endings that aren't breaks get no alert`() {
        assertNull(AlertText.forBreak("complete", 0, "3:12 pm", forceStop = false))
        assertNull(AlertText.forBreak("reboot-ended", 0, "3:12 pm", forceStop = false))
    }
}

class PhoneMakerTest {

    @Test fun `Xiaomi, Redmi and POCO get the Xiaomi steps`() {
        assertEquals(PhoneMaker.Xiaomi, PhoneMaker.detect("Xiaomi", "Redmi"))
        assertEquals(PhoneMaker.Xiaomi, PhoneMaker.detect("Xiaomi", "POCO"))
        assertEquals(PhoneMaker.Xiaomi, PhoneMaker.detect("xiaomi", "xiaomi"))
    }

    @Test fun `Samsung gets its own variant and everyone else skips the screen`() {
        assertEquals(PhoneMaker.Samsung, PhoneMaker.detect("samsung", "samsung"))
        assertNull(PhoneMaker.detect("Google", "google"))
        assertNull(PhoneMaker.detect(null, null))
        assertEquals(listOf("Settings → Battery → Background usage limits → Never sleeping apps → add Lock-In"), PhoneMaker.Samsung.steps)
        assertEquals(listOf("Autostart on", "Battery saver \"No restrictions\"", "Lock Lock-In in Recents"), PhoneMaker.Xiaomi.steps)
    }

    @Test fun `Huawei and Honor get the App launch step`() {
        assertEquals(PhoneMaker.Huawei, PhoneMaker.detect("HUAWEI", "HUAWEI"))
        assertEquals(PhoneMaker.Huawei, PhoneMaker.detect("HONOR", "HONOR"))
        assertEquals(PhoneMaker.Huawei, PhoneMaker.detect("HUAWEI", "HONOR"))
        assertEquals(
            listOf("Tap App launch, find Lock-In, set it to 'Manage manually' and turn on all three switches, so Huawei doesn't close it mid-session."),
            PhoneMaker.Huawei.steps,
        )
    }
}

class ProgressTest {

    private fun ended(at: Long, minutes: Int, reason: String = "complete") =
        SessionEntry("android-$at", at, null, minutes * 60_000L, minutes * 60_000L, reason)

    @Test fun `focused today counts only today's local day`() {
        val now = at(2026, 11, 10, 15, 0)
        val sessions = listOf(ended(at(2026, 11, 10, 9, 0), 25), ended(at(2026, 11, 10, 0, 5), 45), ended(at(2026, 11, 9, 23, 55), 60))
        assertEquals(70, Progress.focusedTodayMinutes(sessions, now, ZONE))
    }

    @Test fun `the week starts Monday and counts completed sessions only`() {
        // 10 Nov 2026 is a Tuesday; the week began Monday 9 Nov.
        val now = at(2026, 11, 10, 15, 0)
        assertEquals(at(2026, 11, 9, 0, 0), Progress.weekStart(now, ZONE))
        val sessions = listOf(
            ended(at(2026, 11, 9, 8, 0), 25),
            ended(at(2026, 11, 10, 8, 0), 25),
            ended(at(2026, 11, 10, 9, 0), 10, reason = "reboot-ended"),
            ended(at(2026, 11, 8, 22, 0), 25),
        )
        assertEquals(2, Progress.completedThisWeek(sessions, now, ZONE))
    }

    @Test fun `on a Monday the week starts that morning`() {
        assertEquals(at(2026, 11, 16, 0, 0), Progress.weekStart(at(2026, 11, 16, 0, 30), ZONE))
    }
}
