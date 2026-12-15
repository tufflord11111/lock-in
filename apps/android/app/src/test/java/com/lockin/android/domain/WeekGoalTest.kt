package com.lockin.android.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Past the weekly goal the count reads "6 sessions this week · goal met ✓", never "6 of 5"; on the goal, "5 of 5". */
class WeekGoalTest {
    @Test fun `met only once the sessions go past the goal`() {
        assertTrue(WeekGoal.met(6, 5))
        assertFalse(WeekGoal.met(5, 5))
        assertFalse(WeekGoal.met(4, 5))
        assertFalse(WeekGoal.met(9, null))
    }

    @Test fun `focus says goal met past the goal`() {
        assertEquals("6 sessions this week · goal met ✓", Greeting.week(6, 5))
        assertEquals("This week: 5 of 5 sessions", Greeting.week(5, 5))
        assertEquals("This week: 4 of 5 sessions", Greeting.week(4, 5))
        assertEquals("This week: 6 sessions", Greeting.week(6, null))
    }

    @Test fun `progress, under its This week label, drops the fraction past the goal`() {
        assertEquals("6 sessions · goal met ✓", ProgressModel.goal(6, 5))
        assertEquals("5 of 5 sessions", ProgressModel.goal(5, 5))
    }

    @Test fun `the finish screen card says goal met past the goal`() {
        assertEquals("6 sessions this week · goal met ✓", FinishCopy.week(6, 5))
        assertEquals("5 of 5 this week", FinishCopy.week(5, 5))
        assertEquals("6 sessions this week · goal met ✓ · YouTube tried you once and lost", DoneCopy.line(6, 5, "YouTube", 1, false))
    }

    @Test fun `the widget says goal met past the goal`() {
        assertEquals("7 sessions this week · goal met ✓", ProgressModel.weekLine(7, 5))
        assertEquals("This week: 2 of 5 sessions", ProgressModel.weekLine(2, 5))
    }
}
