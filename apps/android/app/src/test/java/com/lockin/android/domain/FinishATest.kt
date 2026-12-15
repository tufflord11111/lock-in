package com.lockin.android.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class FinishATest {
    private val zone: ZoneId = ZoneId.of("Asia/Ho_Chi_Minh")
    private fun at(d: Int, h: Int, m: Int = 0) = LocalDateTime.of(2026, 12, d, h, m).atZone(zone).toInstant().toEpochMilli()

    private fun done(endedAt: Long, minutes: Long = 25, reason: String = "complete", startedAt: Long? = endedAt - minutes * 60_000, follower: Boolean = false) =
        SessionEntry(SessionEntry.idFor(endedAt), endedAt, startedAt, minutes * 60_000, minutes * 60_000, reason, follower = follower)

    @Test fun `days back time, under and from an hour`() {
        assertEquals("0 min", FinishA.backTime(0))
        assertEquals("1 min", FinishA.backTime(1))
        assertEquals("59 min", FinishA.backTime(59))
        assertEquals("1 h 0 m", FinishA.backTime(60))
        assertEquals("1 h 1 m", FinishA.backTime(61))
        assertEquals("3 h 20 m", FinishA.backTime(200))
        assertEquals("0 min", FinishA.backTime(-5))
    }

    @Test fun `total minutes leave bail-outs out`() {
        val log = listOf(done(at(9, 10), 25), done(at(9, 12), 50), done(at(9, 14), 25, reason = "bailed-out"))
        assertEquals(75L, FinishA.totalMinutes(log))
    }

    @Test fun `same time tomorrow repeats the start and length`() {
        val e = done(at(9, 10, 5), 25, startedAt = at(9, 9, 40))
        val slot = SameTime.slot(e, zone)!!
        assertEquals(SameTime.Slot(9 * 60 + 40, 25), slot)
        assertEquals(9 * 60 + 65, slot.endMin)
        val weekdays = SameTime.schedule(slot, SameTime.WEEKDAYS, "id")
        assertEquals(setOf(1, 2, 3, 4, 5), weekdays.days)
        assertEquals(580, weekdays.startMin)
        assertEquals(605, weekdays.endMin)
        assertEquals((1..7).toSet(), SameTime.schedule(slot, SameTime.EVERY_DAY, "id").days)
        assertEquals("at 9:40 for 25 min", SameTime.detail(slot, is24h = true))
        assertEquals("at 9:40 am for 25 min", SameTime.detail(slot, is24h = false))
    }

    @Test fun `a late session runs past midnight`() {
        val slot = SameTime.slot(done(at(9, 23, 59), 50, startedAt = at(9, 23, 30)), zone)!!
        assertEquals(23 * 60 + 30, slot.startMin)
        assertEquals(20, slot.endMin)
        assertTrue(SameTime.schedule(slot, SameTime.EVERY_DAY, "x").overnight)
    }

    @Test fun `not offered without a start, for a followed or unfinished session, or when it already exists`() {
        assertNull(SameTime.slot(done(at(9, 10), startedAt = null), zone))
        assertNull(SameTime.slot(done(at(9, 10), follower = true), zone))
        assertNull(SameTime.slot(done(at(9, 10), reason = "bailed-out"), zone))
        val slot = SameTime.Slot(580, 25)
        assertTrue(SameTime.exists(listOf(Schedule("a", setOf(1), 580, 605, enabled = false)), slot))
        assertFalse(SameTime.exists(listOf(Schedule("a", setOf(1), 580, 610)), slot))
    }

    @Test fun `go home taps are kept with the session, old records read 0`() {
        assertEquals(1, Reaches.add(null))
        assertEquals(3, Reaches.add(2))
        val e = done(at(9, 10)).copy(resisted = 3)
        assertEquals(3, SessionEntry.decode(e.encode())!!.resisted)
        val old = done(at(9, 10))
        assertFalse(old.encode().contains("resisted"))
        assertEquals(0, SessionEntry.decode(old.encode())!!.resisted)
    }
}
