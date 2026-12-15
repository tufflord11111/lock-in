package com.lockin.android.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Home's one-time things. */
class HomeGates06Test {
    @Test fun `the streak line shows once at 3, 7 and 30 days`() {
        assertNull(HomeGates06.streakDue(2, 0))
        assertEquals(3, HomeGates06.streakDue(3, 0))
        assertNull(HomeGates06.streakDue(4, 3))
        assertEquals(7, HomeGates06.streakDue(7, 3))
        assertEquals(30, HomeGates06.streakDue(31, 7))
        assertNull(HomeGates06.streakDue(31, 30))
        assertEquals("3 days in a row. L.White noticed.", HomeCopy06.streak(3))
    }
}
