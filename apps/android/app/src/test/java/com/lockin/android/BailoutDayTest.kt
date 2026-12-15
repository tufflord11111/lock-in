package com.lockin.android

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/** Phase 3 follow-up: the one-a-day limit can't be reset by moving the clock while automatic time is off. */
class BailoutDayTest {

    private val zone: ZoneId = ZoneId.of("Asia/Ho_Chi_Minh")
    private fun wall(d: Int, h: Int, m: Int = 0) = LocalDateTime.of(2026, 11, d, h, m).atZone(zone).toInstant().toEpochMilli()
    private val hour = 3_600_000L

    // Used at 22:00 on 10 Nov, 1 h after boot 7 started.
    private val used = UsedBailout(wall(10, 22), elapsed = hour, bootCount = 7)

    @Test fun `auto time off, clock moved to tomorrow in the same boot, refused`() {
        // Ten real minutes later the clock reads 11 Nov 09:00.
        assertFalse(Bailout.canUse(used, wall(11, 9), hour + 10 * 60_000, bootCount = 7, autoTime = false, zone = zone))
    }

    @Test fun `auto time off, real midnight passed in the same boot, allowed`() {
        // Two real hours later, whatever the clock says (here it was moved back to 10 Nov).
        assertTrue(Bailout.canUse(used, wall(10, 23), hour + 2 * hour, bootCount = 7, autoTime = false, zone = zone))
        assertFalse(Bailout.canUse(used, wall(11, 0, 30), hour + 2 * hour - 1, bootCount = 7, autoTime = false, zone = zone))
    }

    @Test fun `auto time on, the wall date decides`() {
        assertTrue(Bailout.canUse(used, wall(11, 0, 1), hour + 2 * 60_000, bootCount = 7, autoTime = true, zone = zone))
        assertFalse(Bailout.canUse(used, wall(10, 23, 59), hour + 2 * hour, bootCount = 7, autoTime = true, zone = zone))
    }

    @Test fun `auto time off after a reboot falls back to the wall date (accepted gap)`() {
        assertTrue(Bailout.canUse(used, wall(11, 9), 60_000, bootCount = 8, autoTime = false, zone = zone))
        assertFalse(Bailout.canUse(used, wall(10, 23), 60_000, bootCount = 8, autoTime = false, zone = zone))
    }

    @Test fun `never used, or Phase 3's day-only record`() {
        assertTrue(Bailout.canUse(null, wall(10, 9), 0, 7, autoTime = false, zone = zone))
        val legacy = UsedBailout(wall(10, 12), elapsed = null, bootCount = null)
        assertFalse(Bailout.canUse(legacy, wall(10, 20), 0, 7, autoTime = false, zone = zone))
        assertTrue(Bailout.canUse(legacy, wall(11, 8), 0, 7, autoTime = false, zone = zone))
    }
}
