package com.lockin.android.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime

/** Schedule math: next start, DST gaps and repeats, time zone changes, late starts. */
class ScheduleTest {
    private val berlin = ZoneId.of("Europe/Berlin")
    private val weekdays9to17 = Schedule("w", setOf(1, 2, 3, 4, 5), 9 * 60, 17 * 60)
    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int = 0, zone: ZoneId = berlin) = ZonedDateTime.of(LocalDateTime.of(y, mo, d, h, mi), zone)

    @Test fun `next start - later today, then the next weekday`() {
        // Wed 2 Dec 2026, 08:00.
        assertEquals(at(2026, 12, 2, 9), ScheduleMath.next(listOf(weekdays9to17), at(2026, 12, 2, 8))!!.start)
        // Fri 4 Dec, 10:00: next is Monday the 7th.
        assertEquals(at(2026, 12, 7, 9), ScheduleMath.next(listOf(weekdays9to17), at(2026, 12, 4, 10))!!.start)
        assertNull(ScheduleMath.next(listOf(weekdays9to17.copy(enabled = false)), at(2026, 12, 2, 8)))
        assertEquals("mon 9:00", ScheduleMath.nextLabel(ScheduleMath.next(listOf(weekdays9to17), at(2026, 12, 4, 10))!!, true))
        assertEquals("mon 9:00 am", ScheduleMath.nextLabel(ScheduleMath.next(listOf(weekdays9to17), at(2026, 12, 4, 10))!!, false))
    }

    @Test fun `DST gap - a 2-30 start on the spring-forward night moves to 3-00`() {
        // Berlin skips 02:00-03:00 on Sun 28 Mar 2027.
        val s = Schedule("n", setOf(7), 2 * 60 + 30, 4 * 60)
        val occ = ScheduleMath.next(listOf(s), at(2027, 3, 27, 12))!!
        assertEquals(LocalDateTime.of(2027, 3, 28, 3, 0), occ.start.toLocalDateTime())
        assertEquals(ZoneOffset.ofHours(2), occ.start.offset)
        assertEquals(60 * 60_000L, occ.endMs - occ.startMs)
    }

    @Test fun `DST repeat - a 2-30 start on the fall-back night uses the first 2-30`() {
        // Berlin repeats 02:00-03:00 on Sun 25 Oct 2026.
        val s = Schedule("n", setOf(7), 2 * 60 + 30, 3 * 60 + 30)
        val occ = ScheduleMath.next(listOf(s), at(2026, 10, 24, 12))!!
        assertEquals(ZoneOffset.ofHours(2), occ.start.offset)
        // 02:30 CEST to 03:30 CET is two real hours.
        assertEquals(2 * 60 * 60_000L, occ.endMs - occ.startMs)
    }

    @Test fun `a time zone change moves the next start to 9-00 in the new zone`() {
        val tokyo = ZoneId.of("Asia/Tokyo")
        val now = at(2026, 12, 2, 8)
        val inBerlin = ScheduleMath.next(listOf(weekdays9to17), now)!!
        val inTokyo = ScheduleMath.next(listOf(weekdays9to17), now.withZoneSameInstant(tokyo))!!
        assertEquals(9, inTokyo.start.hour)
        assertEquals(tokyo, inTokyo.start.zone)
        // Same wall time, different moment.
        assert(inBerlin.startMs != inTokyo.startMs)
    }

    @Test fun `overnight schedule runs into the next day`() {
        val s = Schedule("o", setOf(3), 22 * 60, 6 * 60)
        val occ = ScheduleMath.next(listOf(s), at(2026, 12, 2, 12))!!
        assertEquals(LocalDate.of(2026, 12, 3), occ.end.toLocalDate())
        assertEquals(8 * 60 * 60_000L, occ.endMs - occ.startMs)
        // At 01:00 Thursday it's still the Wednesday-night session.
        assertEquals(occ, ScheduleMath.current(listOf(s), at(2026, 12, 3, 1)))
    }

    @Test fun `a late start runs to the end only if at least 5 minutes are left`() {
        val occ = ScheduleMath.current(listOf(weekdays9to17), at(2026, 12, 2, 16, 50))!!
        assertEquals(10 * 60_000L, ScheduleMath.runMs(occ, at(2026, 12, 2, 16, 50).toInstant().toEpochMilli()))
        assertNull(ScheduleMath.runMs(occ, at(2026, 12, 2, 16, 56).toInstant().toEpochMilli()))
        assertNull(ScheduleMath.current(listOf(weekdays9to17), at(2026, 12, 5, 10)))
    }

    @Test fun `labels and storage`() {
        assertEquals("weekdays", ScheduleMath.daysLabel((1..5).toSet()))
        assertEquals("mon wed", ScheduleMath.daysLabel(setOf(3, 1)))
        assertEquals("Your 9:00 session is ready — tap to start", ScheduleMath.readyLine(ScheduleMath.next(listOf(weekdays9to17), at(2026, 12, 2, 8))!!, true))
        assertEquals(listOf(weekdays9to17), ScheduleMath.decode(ScheduleMath.encode(listOf(weekdays9to17))))
    }
}
