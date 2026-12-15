package com.lockin.android.domain

import com.lockin.android.ui.CountUp
import com.lockin.android.ui.Motion
import com.lockin.android.ui.MotionSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MotionTest {

    @Test fun `press, arrival and count use the agreed numbers`() {
        val m = MotionSpec.of(animationsOff = false)
        assertEquals(0.96f, m.pressScale, 0f)
        assertEquals(120, m.pressMs)
        assertEquals(220, m.arriveMs)
        assertEquals(8f, m.riseDp, 0f)
        assertEquals(900, m.countMs)
        assertEquals(Motion.Overshoot, m.rewardEasing)
    }

    @Test fun `with animations removed everything is a 120 ms fade`() {
        val m = MotionSpec.of(animationsOff = true)
        assertEquals(1f, m.pressScale, 0f)
        assertEquals(120, m.arriveMs)
        assertEquals(0f, m.riseDp, 0f)
        assertEquals(0, m.countMs)
        assertEquals(1f, m.popFrom, 0f)
        assertEquals(120, m.popMs)
        assertEquals(0, m.staggerMs)
    }

    @Test fun `the reward easing overshoots a little, then lands`() {
        val e = Motion.Overshoot
        assertEquals(0f, e.transform(0f), 0.001f)
        assertEquals(1f, e.transform(1f), 0.001f)
        val peak = (0..100).maxOf { e.transform(it / 100f) }
        assertTrue("peak $peak", peak > 1.0f && peak < 1.15f)
    }

    @Test fun `a count starts at 0, ends on the number and never goes negative`() {
        assertEquals(0L, CountUp.valueAt(76, 0f))
        assertEquals(76L, CountUp.valueAt(76, 1f))
        assertTrue((0..100).any { CountUp.valueAt(76, it / 100f) > 76 })
        assertTrue((0..100).all { CountUp.valueAt(76, it / 100f) >= 0 })
        assertEquals(0L, CountUp.valueAt(0, 0.5f))
        assertEquals(76L, CountUp.valueAt(76, 3f))
    }

}
