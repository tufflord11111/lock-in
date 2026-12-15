package com.lockin.android.domain

import com.lockin.android.domain.GoalChange.Goal
import com.lockin.android.domain.GoalChange.Next
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

/** A higher weekly goal counts now; a lower one, or None, from next Monday, on every device (SYNC_SPEC 7). */
class GoalChangeTest {
    private val tue = LocalDate.of(2026, 12, 15)
    private val mon = LocalDate.of(2026, 12, 21)

    @Test fun `raising counts now, lowering and None wait for next Monday`() {
        assertEquals(Goal(7, null), GoalChange.pick(Goal(5, null), 7, tue))
        assertEquals("one where there was none", Goal(3, null), GoalChange.pick(Goal(null, null), 3, tue))
        assertEquals(Goal(5, Next(3, mon)), GoalChange.pick(Goal(5, null), 3, tue))
        assertEquals(Goal(5, Next(null, mon)), GoalChange.pick(Goal(5, null), null, tue))
        assertEquals("on a Monday, the next one", Goal(5, Next(3, mon.plusDays(7))), GoalChange.pick(Goal(5, null), 3, mon))
    }

    @Test fun `picking the goal now takes a change back, and a raise replaces it`() {
        assertEquals(Goal(5, null), GoalChange.pick(Goal(5, Next(3, mon)), 5, tue))
        assertEquals(Goal(7, null), GoalChange.pick(Goal(5, Next(3, mon)), 7, tue))
        assertEquals(Goal(5, Next(null, mon)), GoalChange.pick(Goal(5, Next(3, mon)), null, tue))
    }

    @Test fun `the change counts from its Monday`() {
        val waiting = Goal(5, Next(3, mon))
        assertEquals(waiting, GoalChange.due(waiting, mon.minusDays(1)))
        assertEquals(Goal(3, null), GoalChange.due(waiting, mon))
        assertEquals(Goal(null, null), GoalChange.due(Goal(5, Next(null, mon)), mon.plusDays(3)))
    }

    @Test fun `kept on the phone and in config`() {
        assertEquals(Next(3, mon), GoalChange.decode(GoalChange.encode(Next(3, mon))))
        assertEquals(Next(null, mon), GoalChange.decode("0|2026-12-21"))
        for (bad in listOf(null, "", "4|2026-12-21", "3|monday", "3")) assertNull(bad, GoalChange.decode(bad))
        assertEquals(mapOf("goal" to 0L, "from" to "2026-12-21"), GoalChange.toConfig(Next(null, mon)))
        assertEquals(Next(5, mon), GoalChange.fromConfig(mapOf("goal" to 5L, "from" to "2026-12-21")))
        assertNull(GoalChange.fromConfig(mapOf("goal" to 5L)))
    }

    private fun s(goal: Int?, next: Next? = null) = SharedSettings(goal, true, next)
    private val drop = mapOf("goal" to 3L, "from" to "2026-12-21")

    @Test fun `sync - a drop here sends what waits and leaves the goal`() {
        assertEquals(mapOf("weeklyGoalNext" to drop), SharedSettings.step(s(5), s(5, Next(3, mon)), mapOf("weeklyGoal" to 5L), tue).write)
    }

    @Test fun `sync - a drop there is taken, and its Monday applies it once`() {
        val there = mapOf("weeklyGoal" to 5L, "weeklyGoalNext" to drop)
        assertEquals(SharedSettings.Step(emptyMap(), s(5, Next(3, mon))), SharedSettings.step(s(5), s(5), there, tue))
        assertEquals(SharedSettings.Step(mapOf("weeklyGoal" to 3, "weeklyGoalNext" to null), s(3)), SharedSettings.step(s(5, Next(3, mon)), s(5, Next(3, mon)), there, mon))
        assertEquals("already done there", SharedSettings.Step(emptyMap(), s(3)), SharedSettings.step(s(5, Next(3, mon)), s(5, Next(3, mon)), mapOf("weeklyGoal" to 3L), mon))
    }

    @Test fun `sync - a goal set by an app that knows nothing of the change replaces it`() {
        val step = SharedSettings.step(s(5, Next(3, mon)), s(5, Next(3, mon)), mapOf("weeklyGoal" to 7L, "weeklyGoalNext" to drop), tue)
        assertEquals(SharedSettings.Step(mapOf("weeklyGoalNext" to null), s(7)), step)
    }

    @Test fun `what was agreed - with the change, and as an older version kept it`() {
        assertEquals(s(5, Next(3, mon)), SharedSettings.decode(s(5, Next(3, mon)).encode("u"), "u"))
        assertEquals(s(5), SharedSettings.decode("u|5|true", "u"))
    }
}
