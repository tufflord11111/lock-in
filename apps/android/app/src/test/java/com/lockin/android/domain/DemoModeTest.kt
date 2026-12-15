package com.lockin.android.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DemoModeTest {

    @Test fun `demo mode cannot exist in a release build, whatever the switch says`() {
        assertFalse(DemoMode.active(debugBuild = false, switchOn = true))
        assertFalse(DemoMode.active(debugBuild = false, switchOn = false))
        assertFalse(DemoMode.active(debugBuild = true, switchOn = false))
        assertTrue(DemoMode.active(debugBuild = true, switchOn = true))
        // Off means real lengths: release builds always run the full 25 minutes and 5-minute fuse.
        assertEquals(SessionLength.Classic.ms, DemoMode.realSessionMs(SessionLength.Classic.ms, active = DemoMode.active(false, true)))
        assertEquals(5 * 60_000L, DemoMode.realFuseMs(5 * 60_000L, active = DemoMode.active(false, true)))
    }

    @Test fun `in demo mode the quick session runs 2 minutes and the fuse 30 seconds`() {
        assertEquals(2 * 60_000L, DemoMode.realSessionMs(SessionLength.Classic.ms, active = true))
        assertEquals(50 * 60_000L, DemoMode.realSessionMs(SessionLength.Flow.ms, active = true))
        assertEquals(30_000L, DemoMode.realFuseMs(5 * 60_000L, active = true))
    }

    @Test fun `screens still say 25 minutes and 5 minutes`() {
        val s = DemoMode.scale(SessionLength.Classic.ms, DemoMode.REAL_SESSION_MS)
        assertEquals(12.5, s, 0.0)
        assertEquals(SessionLength.Classic.ms, DemoMode.shown(DemoMode.REAL_SESSION_MS, s))
        assertEquals("25:00", SessionText.countdown(DemoMode.shown(DemoMode.REAL_SESSION_MS, s)))
        val f = DemoMode.scale(5 * 60_000L, DemoMode.REAL_FUSE_MS)
        assertEquals("5:00", SessionText.countdown(DemoMode.shown(DemoMode.REAL_FUSE_MS, f)))
        assertEquals(1.0, DemoMode.scale(1000, 1000), 0.0)
    }

    @Test fun `the countdown never shows more than the session's length`() {
        val quick = SessionLength.Classic.ms
        // Normal mode: a tick of lag right at the start would read 25:01 without the cap.
        assertEquals("25:00", SessionText.countdown(DemoMode.shownCapped(quick + 400, 1.0, quick)))
        // Demo mode multiplies the lag by 12.5: 120.4 s real would show 25:05.
        val s = DemoMode.scale(quick, DemoMode.REAL_SESSION_MS)
        assertEquals("25:05", SessionText.countdown(DemoMode.shown(DemoMode.REAL_SESSION_MS + 400, s)))
        assertEquals("25:00", SessionText.countdown(DemoMode.shownCapped(DemoMode.REAL_SESSION_MS + 400, s, quick)))
        // The fuse has its own cap of 5:00.
        val f = DemoMode.scale(5 * 60_000L, DemoMode.REAL_FUSE_MS)
        assertEquals("5:00", SessionText.countdown(DemoMode.shownCapped(DemoMode.REAL_FUSE_MS + 900, f, 5 * 60_000L)))
        // Never below zero, and normal values pass through.
        assertEquals(0L, DemoMode.shownCapped(-5_000, s, quick))
        assertEquals(12 * 60_000L, DemoMode.shownCapped(12 * 60_000L, 1.0, quick))
    }
}
