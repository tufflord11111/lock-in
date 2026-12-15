package com.lockin.android.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

/** The free version's limits (RULES F1-F3). */
class FreeModeTest {
    private val zone = ZoneId.of("Asia/Singapore")
    private fun at(day: Int, hour: Int, min: Int = 0) = ZonedDateTime.of(2026, 12, day, hour, min, 0, 0, zone).toInstant().toEpochMilli()
    private fun entry(started: Long?, ended: Long, reason: String = "complete", userStop: Boolean = false, follower: Boolean = false) =
        SessionEntry("s$ended", ended, started, 25 * 60_000L, 25 * 60_000L, reason, userStop = userStop, follower = follower)
    private fun used(vararg e: SessionEntry, running: Long? = null, now: Long = at(13, 20)) = FreeMode.usedToday(e.toList(), running, now, zone)

    @Test fun `one session a day`() {
        assertFalse("none yet", used())
        assertTrue("finished today", used(entry(at(13, 9), at(13, 9, 25))))
        assertTrue("a break counts", used(entry(at(13, 9), at(13, 9, 5), "bailed-out")))
        assertTrue("force-stopped by the user counts", used(entry(at(13, 9), at(13, 9, 5), "killed", userStop = true)))
        assertTrue("running now", used(running = at(13, 19, 50)))
        assertFalse("yesterday's", used(entry(at(12, 9), at(12, 9, 25))))
        assertTrue("no start kept: its end says the day", used(entry(null, at(13, 9))))
    }

    @Test fun `the day is the one it started on`() {
        val overnight = entry(at(12, 23, 50), at(13, 0, 15))
        assertFalse(used(overnight))
        assertTrue(used(overnight, now = at(12, 23, 59)))
    }

    @Test fun `not counted - the phone closed it, or it was another device's`() {
        assertFalse(used(entry(at(13, 9), at(13, 9, 5), "killed")))
        assertFalse(used(entry(at(13, 9), at(13, 9, 5), "restricted")))
        assertFalse(used(entry(at(13, 9), at(13, 9, 25), follower = true)))
    }

    @Test fun `25 minutes`() {
        assertTrue(FreeMode.lengthOk(25)); assertFalse(FreeMode.lengthOk(30))
        assertEquals(25, FreeMode.minutes(50)); assertEquals(10, FreeMode.minutes(10))
        val m = 60_000L
        assertEquals(FreeMode.Length(25 * m, 25 * m), FreeMode.cap(50 * m, 50 * m))
        assertEquals(FreeMode.Length(10 * m, 10 * m), FreeMode.cap(10 * m, 10 * m))
        assertEquals("demo: 50 shown as 2 real", FreeMode.Length(1 * m, 25 * m), FreeMode.cap(2 * m, 50 * m))
    }

    @Test fun `3 apps`() {
        assertEquals(listOf("a", "b", "c"), FreeMode.active(listOf("a", "b", "c", "d")))
        assertEquals(listOf("a"), FreeMode.active(listOf("a")))
        assertTrue(FreeMode.canAdd(2)); assertFalse(FreeMode.canAdd(3)); assertFalse(FreeMode.canAdd(7))
        assertNull(FreeCopy.appsNote(3, listOf("A", "B", "C")))
        assertEquals("Free sessions block A, B, C. The other 4: paused — Pro.", FreeCopy.appsNote(7, listOf("A", "B", "C")))
    }
}
