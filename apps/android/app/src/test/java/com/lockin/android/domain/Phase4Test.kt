package com.lockin.android.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

private val Z: ZoneId = ZoneId.of("Asia/Ho_Chi_Minh")
private fun t(y: Int, mo: Int, d: Int, h: Int, mi: Int = 0): Long = LocalDateTime.of(y, mo, d, h, mi).atZone(Z).toInstant().toEpochMilli()
private const val MIN = 60_000L

private fun entry(
    reason: String,
    end: Long = t(2026, 11, 10, 15, 40),
    length: Int = 45,
    credited: Int = 12,
    userStop: Boolean = false,
    shows: Int = 0,
) = SessionEntry(SessionEntry.idFor(end), end, end - length * MIN, length * MIN, credited * MIN, reason, userStop, shows, if (shows > 0) "com.google.android.youtube" else null, shows)

class HistoryModelTest {

    private fun card(e: SessionEntry) = HistoryModel.card(e, Z, is24h = false)

    @Test fun `completed`() {
        val c = card(entry("complete", length = 25, credited = 25))
        assertEquals(listOf("done", "25 min, start to finish", "25 min counted"), listOf(c.badge, c.title, c.detail))
        assertEquals(Status.COMPLETED, c.status)
        assertEquals("3:15 pm", c.time)
    }

    @Test fun `killed by a force stop, and by the phone`() {
        val c = card(entry("killed", userStop = true))
        assertEquals(listOf("broken", "Lock-In was force-stopped", "12 of 45 min counted · the rest doesn't"), listOf(c.badge, c.title, c.detail))
        assertEquals(Status.ABORTED, c.status)
        assertEquals("Your phone stopped Lock-In", card(entry("killed")).title)
    }

    @Test fun `restricted and reboot-no-restart are broken with the plain cause`() {
        val r = card(entry("restricted"))
        assertEquals(listOf("broken", "Your phone's battery settings stopped Lock-In"), listOf(r.badge, r.title))
        val n = card(entry("reboot-no-restart"))
        assertEquals(listOf("broken", "Your phone restarted and Lock-In couldn't start again"), listOf(n.badge, n.title))
    }

    @Test fun `reboot-ended is ended early`() {
        val c = card(entry("reboot-ended", credited = 30))
        assertEquals(listOf("Ended early", "Your phone restarted and was off past the end", "30 of 45 min counted · the rest doesn't"), listOf(c.badge, c.title, c.detail))
    }

    @Test fun `bailed out is not counted`() {
        val c = card(entry("bailed-out", credited = 20))
        assertEquals(listOf("Took a break", "45 min session", "Not counted"), listOf(c.badge, c.title, c.detail))
        assertEquals(Status.BAILED_OUT, c.status)
        assertEquals(0L, entry("bailed-out", credited = 20).countedMs)
    }

    @Test fun `reboot-clock-suspect is unconfirmed`() {
        val c = card(entry("reboot-clock-suspect", credited = 9))
        assertEquals(listOf("unconfirmed", "Restarted with the clock set by hand", "9 of 45 min counted · the rest doesn't"), listOf(c.badge, c.title, c.detail))
        assertEquals(Status.ABORTED, c.status)
    }

    @Test fun `no raw values anywhere in the history`() {
        val reasons = listOf("complete", "killed", "restricted", "reboot-no-restart", "reboot-ended", "bailed-out", "reboot-clock-suspect", "weird")
        val entries = reasons.mapIndexed { i, r -> entry(r, end = t(2026, 11, 10, 15, 40) - i * 3_600_000L, userStop = i % 2 == 0) }
        val text = HistoryModel.days(entries, t(2026, 11, 10, 20), Z, is24h = false).flatMap { d ->
            listOf(d.label) + d.cards.flatMap { listOf(it.badge, it.time, it.title, it.detail) }
        } + HistoryModel.header(entries, t(2026, 11, 10, 20), Z)
        for (s in text) {
            assertFalse("long number in '$s'", Regex("\\d{5,}").containsMatchIn(s))
            assertFalse("pipe in '$s'", s.contains('|'))
            for (raw in reasons + listOf("exit", "pid", "android-", "com.")) assertFalse("'$raw' in '$s'", s.contains(raw))
        }
    }

    @Test fun `days are grouped newest first with plain labels`() {
        val days = HistoryModel.days(
            listOf(entry("complete", end = t(2026, 11, 8, 9)), entry("complete", end = t(2026, 11, 10, 9)), entry("complete", end = t(2026, 11, 9, 9))),
            t(2026, 11, 10, 20), Z, is24h = false,
        )
        assertEquals(listOf("Today", "Yesterday", "Sunday 8 November"), days.map { it.label })
    }
}

class TotalsTest {

    @Test fun `minutes count completed and partial credit, never bailed-out`() {
        val now = t(2026, 11, 10, 20)
        val log = listOf(
            entry("complete", end = t(2026, 11, 10, 9), length = 25, credited = 25),
            entry("killed", end = t(2026, 11, 10, 11), credited = 12),
            entry("bailed-out", end = t(2026, 11, 10, 12), credited = 20),
        )
        assertEquals(37L, Progress.focusedTodayMinutes(log, now, Z))
        assertEquals(37L, Progress.weekMinutes(log, now, Z))
        assertEquals(1, Progress.completedThisWeek(log, now, Z))
        assertEquals("37 min counted · 3 sessions", HistoryModel.header(log, now, Z))
    }

    @Test fun `hours read as N h M min, one session is singular`() {
        val now = t(2026, 11, 10, 20)
        assertEquals("1 h 5 min counted · 1 session", HistoryModel.header(listOf(entry("complete", length = 65, credited = 65)), now, Z))
    }

    @Test fun `Sunday 23_59 is last week, Monday 00_00 is this week`() {
        val monday = t(2026, 11, 16, 10)
        val log = listOf(
            entry("complete", end = t(2026, 11, 15, 23, 59), length = 25, credited = 25),
            entry("complete", end = t(2026, 11, 16, 0, 0), length = 25, credited = 25),
        )
        assertEquals(1, Progress.completedThisWeek(log, monday, Z))
        assertEquals(25L, Progress.weekMinutes(log, monday, Z))
        // Seen from Sunday 23:59 itself, that session is in the week that began Monday 9 Nov.
        assertEquals(t(2026, 11, 9, 0, 0), Progress.weekStart(t(2026, 11, 15, 23, 59), Z))
        assertEquals(1, Progress.completedThisWeek(log.take(1), t(2026, 11, 15, 23, 59), Z))
    }
}

class DoneCopyTest {

    @Test fun `title`() {
        assertEquals("25 minutes. Done.", DoneCopy.title(25 * MIN))
        assertEquals("1 minute. Done.", DoneCopy.title(MIN))
    }

    @Test fun `the clause is left out at 0 and counts once, twice, N times`() {
        assertEquals("1 of 5 this week", DoneCopy.line(1, 5, "YouTube", 0, severalApps = false))
        assertEquals("1 of 5 this week · YouTube tried you once and lost", DoneCopy.line(1, 5, "YouTube", 1, false))
        assertEquals("2 of 5 this week · YouTube tried you twice and lost", DoneCopy.line(2, 5, "YouTube", 2, false))
        assertEquals("3 of 7 this week · TikTok tried you 4 times and lost", DoneCopy.line(3, 7, "TikTok", 4, false))
        assertEquals("3 this week", DoneCopy.line(3, null, null, 0, false))
    }

    @Test fun `two or more different apps are counted together, unnamed`() {
        assertEquals("1 of 5 this week · your blocked apps tried you 3 times and lost", DoneCopy.line(1, 5, "YouTube", 3, severalApps = true))
        assertEquals("1 of 5 this week · your blocked apps tried you twice and lost", DoneCopy.line(1, 5, "YouTube", 2, severalApps = true))
        val one = SessionEntry("a", 1, null, 0, 0, "complete", shows = 3, topApp = "com.a", topAppShows = 3)
        val two = one.copy(topAppShows = 2)
        assertFalse(DoneCopy.severalApps(one))
        assertTrue(DoneCopy.severalApps(two))
    }

    @Test fun `the backup card only after the first completed session`() {
        assertTrue(DoneCopy.showBackupCard(listOf(entry("complete"), entry("killed"))))
        assertFalse(DoneCopy.showBackupCard(listOf(entry("complete"), entry("complete", end = 1))))
    }

    @Test fun `show counts pick the app that tried most`() {
        var c: String? = null
        repeat(2) { c = ShowCounts.add(c, "com.a") }
        c = ShowCounts.add(c, "com.b")
        assertEquals("com.a" to 2, ShowCounts.top(ShowCounts.decode(c)))
        assertEquals(3, ShowCounts.decode(c).values.sum())
        assertNull(ShowCounts.top(ShowCounts.decode(null)))
    }
}

class SessionLogTest {

    @Test fun `entries round-trip, including odd characters`() {
        val e = entry("killed", userStop = true, shows = 3).copy(topApp = "com.x&y=z")
        assertEquals(e, SessionEntry.decode(e.encode()))
        assertNull(SessionEntry.decode("v=2&id=x"))
        assertNull(SessionEntry.decode("1794|0|0|complete"))
    }

    @Test fun `old pipe records migrate into entries`() {
        val migrated = LogMigration.migrate(
            ended = setOf("1000|1500000|0|complete", "2000|0|30000|bailed-out", "3000|600000|300000|reboot-ended", "junk"),
            broken = setOf("4000|17594|killed|exit 10 at 1794294232539 sub=null: [FORCE STOP]", "5000|0|restricted|heartbeat 1"),
        ).associateBy { it.endedAt }
        assertEquals(5, migrated.size)
        assertEquals(Status.COMPLETED, migrated[1000]!!.status)
        assertEquals(25 * MIN, migrated[1000]!!.creditedMs)
        assertEquals(Status.BAILED_OUT, migrated[2000]!!.status)
        assertEquals(0L, migrated[2000]!!.creditedMs)
        assertEquals(15 * MIN, migrated[3000]!!.lengthMs)
        assertEquals("reboot-ended", migrated[3000]!!.reason)
        assertTrue(migrated[4000]!!.userStop)
        assertEquals(Status.ABORTED, migrated[4000]!!.status)
        assertFalse(migrated[5000]!!.userStop)
        assertEquals("android-4000", migrated[4000]!!.id)
    }
}
