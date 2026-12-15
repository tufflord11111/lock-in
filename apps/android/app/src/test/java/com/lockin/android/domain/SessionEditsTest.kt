package com.lockin.android.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** During a session: stricter changes go through, looser ones wait. One block per kind of change. */
class SessionEditsTest {

    // Blocked apps
    @Test fun `adding a blocked app is allowed`() = assertTrue(SessionEdits.blockApp(wasBlocked = false))
    @Test fun `removing a blocked app waits`() = assertFalse(SessionEdits.blockApp(wasBlocked = true))

    // Daily limits
    @Test fun `adding a limit is allowed`() = assertTrue(SessionEdits.limit(current = null, next = 30))
    @Test fun `lowering a limit is allowed`() = assertTrue(SessionEdits.limit(current = 60, next = 15))
    @Test fun `raising a limit waits`() = assertFalse(SessionEdits.limit(current = 30, next = 60))
    @Test fun `removing a limit waits`() = assertFalse(SessionEdits.limit(current = 30, next = null))
    @Test fun `keeping the same limit is fine`() = assertTrue(SessionEdits.limit(current = 30, next = 30))

    // Pause before opening
    @Test fun `turning a pause on is allowed`() = assertTrue(SessionEdits.pause(current = null, next = 3))
    @Test fun `a longer pause is allowed`() = assertTrue(SessionEdits.pause(current = 3, next = 10))
    @Test fun `turning a pause off waits`() = assertFalse(SessionEdits.pause(current = 6, next = null))
    @Test fun `a shorter pause waits`() = assertFalse(SessionEdits.pause(current = 10, next = 3))

    // No pause after "open anyway"
    @Test fun `a shorter wait-free time is allowed`() = assertTrue(SessionEdits.cooldown(current = 5, next = 1))
    @Test fun `a longer wait-free time waits`() = assertFalse(SessionEdits.cooldown(current = 5, next = 15))

    // Limit groups
    @Test fun `adding an app to a group is allowed`() = assertTrue(SessionEdits.groupMembers(setOf("a"), setOf("a", "b")))
    @Test fun `taking an app out of a group waits`() = assertFalse(SessionEdits.groupMembers(setOf("a", "b"), setOf("a")))

    // Schedules
    private val weekday9to10 = Schedule("s", setOf(1, 2, 3, 4, 5), 9 * 60, 10 * 60)

    @Test fun `adding a schedule is allowed`() = assertTrue(SessionEdits.scheduleEdit(null, weekday9to10))
    @Test fun `turning a schedule on is allowed`() = assertTrue(SessionEdits.scheduleSwitch(on = true))
    @Test fun `turning a schedule off waits`() = assertFalse(SessionEdits.scheduleSwitch(on = false))
    @Test fun `deleting a schedule waits`() = assertFalse(SessionEdits.deleteSchedule())

    @Test fun `a schedule with more days or a longer window is allowed`() {
        assertTrue(SessionEdits.scheduleEdit(weekday9to10, weekday9to10.copy(days = (1..7).toSet())))
        assertTrue(SessionEdits.scheduleEdit(weekday9to10, weekday9to10.copy(startMin = 8 * 60, endMin = 11 * 60)))
    }

    @Test fun `a schedule that blocks less waits`() {
        assertFalse(SessionEdits.scheduleEdit(weekday9to10, weekday9to10.copy(days = setOf(1, 2, 3))))
        assertFalse(SessionEdits.scheduleEdit(weekday9to10, weekday9to10.copy(endMin = 9 * 60 + 30)))
        // Moved: same length, different hour.
        assertFalse(SessionEdits.scheduleEdit(weekday9to10, weekday9to10.copy(startMin = 14 * 60, endMin = 15 * 60)))
    }

    @Test fun `an overnight schedule counts the morning after`() {
        val sundayNight = Schedule("n", setOf(7), 23 * 60, 1 * 60)
        // Sunday 23:00 runs into Monday 01:00, across the end of the week.
        assertEquals(120, SessionEdits.covered(sundayNight).size)
        assertFalse(SessionEdits.scheduleEdit(sundayNight, sundayNight.copy(endMin = 0)))
        assertTrue(SessionEdits.scheduleEdit(sundayNight, sundayNight.copy(endMin = 2 * 60)))
    }

    @Test fun `editing a switched-off schedule is fine`() =
        assertTrue(SessionEdits.scheduleEdit(weekday9to10.copy(enabled = false), weekday9to10.copy(enabled = false, days = setOf(1))))

    // Debug switches
    @Test fun `demo mode and the short fuse can be turned off, not on`() {
        assertTrue(SessionEdits.debugShortcut(on = false))
        assertFalse(SessionEdits.debugShortcut(on = true))
    }

    // The bar over the tabs
    @Test fun `session bar names the first app and counts the rest`() {
        assertEquals("Locked in · 18:42 left · YouTube +2", SessionText.bar(18 * 60_000L + 42_000, listOf("YouTube", "Instagram", "TikTok")))
        assertEquals("Locked in · 5:00 left · YouTube", SessionText.bar(5 * 60_000L, listOf("YouTube")))
        assertEquals("Locked in · 5:00 left", SessionText.bar(5 * 60_000L, emptyList()))
        assertEquals("Ending in 0:42 · tap to keep going", SessionText.fuseBar(42_000))
    }
}
