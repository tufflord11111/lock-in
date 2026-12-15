package com.lockin.android.domain

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** You keeps today's sessions (or the last 5); the History page has every week. */
class HistoryWeeksTest {
    private val zone = ZoneId.of("Asia/Singapore")
    private val M = 60_000L
    private fun at(d: Int, h: Int, month: Int = 12) = LocalDateTime.of(2026, month, d, h, 0).atZone(zone).toInstant().toEpochMilli()
    private fun done(id: String, end: Long, min: Long = 25, kind: String? = null) =
        SessionEntry(id, end, end - min * M, min * M, min * M, "complete", kind = kind)
    private val now = at(15, 20) // Tuesday 15 December

    @Test fun `You shows today's sessions, at most 5`() {
        val today = (1..7).map { done("t$it", at(15, 8 + it)) }
        val older = done("old", at(14, 9))
        assertEquals((7 downTo 3).map { "t$it" }, RecentSessions.pick(today + older, now, zone).map { it.id })
        assertEquals(listOf("t2", "t1"), RecentSessions.pick(today.take(2) + older, now, zone).map { it.id })
    }

    @Test fun `with none today, the last 5 of any day`() {
        val older = (1..8).map { done("o$it", at(it, 9)) }
        assertEquals(listOf("o8", "o7", "o6", "o5", "o4"), RecentSessions.pick(older, now, zone).map { it.id })
        assertEquals(emptyList<SessionEntry>(), RecentSessions.pick(emptyList(), now, zone))
    }

    @Test fun `weeks run Monday to Sunday, newest first, only weeks with sessions`() {
        val all = listOf(done("a", at(15, 9)), done("b", at(13, 22)), done("c", at(7, 9)), done("d", at(23, 9, month = 11)))
        val weeks = HistoryWeeks.weeks(all, zone)
        assertEquals(listOf(LocalDate.of(2026, 12, 14), LocalDate.of(2026, 12, 7), LocalDate.of(2026, 11, 23)), weeks.map { it.monday })
        assertEquals(listOf("b", "c"), weeks[1].entries.map { it.id })
    }

    @Test fun `a week's minutes are the ones you started, as on You`() {
        val week = HistoryWeeks.Week(LocalDate.of(2026, 12, 7), listOf(done("a", at(8, 9), 82), done("b", at(9, 9), 25), done("n", at(9, 7), 510, SessionEntry.SCHEDULED)))
        assertEquals(107L, HistoryWeeks.minutes(week))
    }

    @Test fun `week titles`() {
        val today = LocalDate.of(2026, 12, 15)
        assertEquals("Mon 7 – Sun 13 · 107 min", HistoryWeeks.title(LocalDate.of(2026, 12, 7), 107, today))
        assertEquals("Mon 30 Nov – Sun 6 Dec · 95 min", HistoryWeeks.title(LocalDate.of(2026, 11, 30), 95, today))
        assertEquals("Mon 2 – Sun 8 Nov · 0 min", HistoryWeeks.title(LocalDate.of(2026, 11, 2), 0, today))
        assertEquals("Mon 29 Dec – Sun 4 Jan · 25 min", HistoryWeeks.title(LocalDate.of(2025, 12, 29), 25, today))
        assertEquals("Mon 1 – Sun 7 Dec 2025 · 25 min", HistoryWeeks.title(LocalDate.of(2025, 12, 1), 25, today))
    }

    @Test fun `schedules kept - every schedule together, this week only, none when none ran`() {
        val broke = SessionEntry("m", at(15, 8), at(15, 7), 60 * M, 10 * M, "bailed-out", kind = SessionEntry.SCHEDULED)
        val nights = (14..15).map { done("n$it", at(it, 7), 510, SessionEntry.SCHEDULED) }
        val lastWeek = done("old", at(10, 7), 510, SessionEntry.SCHEDULED)
        assertEquals(2 to 3, KeptSummary.thisWeek(nights + broke + lastWeek + done("mine", at(15, 9)), now, zone))
        assertEquals(null, KeptSummary.thisWeek(listOf(done("mine", at(15, 9)), lastWeek), now, zone))
    }
}
