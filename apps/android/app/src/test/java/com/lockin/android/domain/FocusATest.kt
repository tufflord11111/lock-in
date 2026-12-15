package com.lockin.android.domain

import com.lockin.android.BuildConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FocusATest {

    @Test fun `this build offers DEV only if it is a debug build`() {
        // Runs in both variants (testDebugUnitTest and testReleaseUnitTest): the release one must have no DEV chip.
        val chips = FocusLengths.presets(BuildConfig.DEBUG)
        assertEquals(BuildConfig.DEBUG, chips.any { it.debugOnly })
        if (!BuildConfig.DEBUG) assertTrue(chips.none { it.label == "DEV" || it.minutes == 2 })
        assertEquals(listOf(15, 25, 50), FocusLengths.presets(false).map { it.minutes })
    }

    @Test fun `a stored preset or custom number comes back, anything else is 25`() {
        assertEquals(25, FocusLengths.minutes(null, debug = false))
        assertEquals(15, FocusLengths.minutes(15, debug = false))
        assertEquals(45, FocusLengths.minutes(45, debug = false))
        // DEV in a release build (or demo mode) isn't offered: back to 25.
        assertEquals(25, FocusLengths.minutes(2, debug = false))
        assertEquals(2, FocusLengths.minutes(2, debug = true))
        assertEquals(25, FocusLengths.minutes(999, debug = false))
    }

    @Test fun `an old 45, 60 or 90 shows on the custom chip`() {
        for (m in listOf(45, 60, 90)) assertTrue(FocusLengths.isCustom(m, debug = false))
        assertFalse(FocusLengths.isCustom(25, debug = false))
    }

    @Test fun `the custom stepper moves in 5s between 5 and 180`() {
        assertEquals(45, FocusLengths.step(40, 1))
        assertEquals(35, FocusLengths.step(40, -1))
        assertEquals(5, FocusLengths.step(5, -1))
        assertEquals(180, FocusLengths.step(180, 1))
        assertEquals(45, FocusLengths.step(42, 1))
        assertEquals(40, FocusLengths.customStart(25, debug = false))
        assertEquals(90, FocusLengths.customStart(90, debug = false))
    }

}
