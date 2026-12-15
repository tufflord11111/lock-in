package com.lockin.android.domain

import com.lockin.android.cloud.CloudRecord
import com.lockin.android.cloud.SharedHistory
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/** A schedule fires a few seconds late: its 10 minutes run 9:57, and are 10 min on every screen and in the record. */
class WholeMinutesTest {
    private val zone: ZoneId = ZoneId.of("Asia/Ho_Chi_Minh")
    private val end = LocalDateTime.of(2026, 12, 14, 9, 10).atZone(zone).toInstant().toEpochMilli()
    private val ran = 9 * 60_000L + 57_000

    private fun entry(ms: Long = ran, reason: String = "complete", id: String = "android-1", at: Long = end) =
        SessionEntry(id, at, at - ms, ms, ms, reason)

    @Test fun `to the nearest minute, halves up, and nothing under a full one`() {
        assertEquals(listOf(0L, 0L, 1L, 2L, 10L, 10L, 10L), listOf(-5L, 59_999L, 60_000L, 90_000L, ran, 600_000L, 629_999L).map(::wholeMinutes))
    }

    @Test fun `a 10-minute schedule is 10 min everywhere it shows`() {
        val e = entry()
        assertEquals("9:00 am · 10 min · Done", ProgressModel.row(e, zone, is24h = false).line)
        assertEquals("10 min, start to finish", HistoryModel.card(e, zone, is24h = false).title)
        assertEquals("10 minutes. Done.", DoneCopy.title(e.lengthMs))
        assertEquals(10L, Progress.weekMinutes(listOf(e), end, zone))
        assertEquals(10L, WeekTotal.of(WeekBars.week(listOf(e), end, zone)))
        assertEquals(10L, Recap.week(listOf(e), emptyList(), java.time.LocalDate.of(2026, 12, 14), zone).focusedMin)
        assertEquals(10L, CloudRecord.of(e)["minutes"])
        assertEquals(10L, SharedHistory.of("u", e, end, zone).minutes)
        assertEquals(FinishKind.StoppedEarly(10), FinishCopy.kind(entry(reason = "killed")))
    }

    @Test fun `rows, bars and totals agree, here and once the account has them`() {
        // Two of 10:20: each row says 10, so the week is 20 and not 21.
        val two = listOf(entry(620_000), entry(620_000, id = "android-2", at = end + 1_800_000))
        assertEquals(20L, Progress.weekMinutes(two, end + 1_800_000, zone))
        assertEquals(20L, Progress.weekMinutes(AccountLog.merge(two, emptyList()), end + 1_800_000, zone))
    }
}
