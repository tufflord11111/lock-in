package com.lockin.android.domain

import com.lockin.android.BuildConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The fixes from the independent QA pass of 33131b6. */
class UnblockableTest {

    private val phone = listOf("com.example.dialer", "com.example.sms", "com.example.launcher", null, "com.example.keyboard")

    @Test fun `emergency, telephony, Settings, SystemUI and Lock-In are always unblockable`() {
        val never = Unblockable.all(emptyList())
        for (p in listOf(
            "com.android.phone", "com.android.emergency", "com.android.server.telecom", "com.google.android.dialer",
            "com.android.settings", "com.android.systemui", BuildConfig.APPLICATION_ID,
        )) assertFalse(p, Unblockable.isBlockable(p, never))
        assertTrue(Unblockable.isBlockable("com.google.android.youtube", never))
    }

    @Test fun `the phone's own role holders join the fixed set`() {
        val never = Unblockable.all(phone)
        assertFalse(Unblockable.isBlockable("com.example.dialer", never))
        assertFalse(Unblockable.isBlockable("com.example.sms", never))
        assertFalse(Unblockable.isBlockable("com.example.launcher", never))
        assertFalse(Unblockable.isBlockable("com.example.keyboard", never))
        assertFalse("" in never)
    }

    @Test fun `an old stored list loses the dialer and Settings, and keeps the rest in order`() {
        val stored = linkedSetOf("com.google.android.youtube", "com.google.android.dialer", "com.android.chrome", "com.android.settings")
        assertEquals(listOf("com.google.android.youtube", "com.android.chrome"), Unblockable.clean(stored, Unblockable.all(phone)).toList())
    }

    @Test fun `the picker note`() {
        assertEquals("Phone, messages and settings can't be blocked. Emergency calls and your way out always stay open.", Unblockable.NOTE)
    }
}

class PermissionRemovedTest {

    @Test fun `either permission gone is a break, usage first`() {
        assertNull(PermissionGuard.lost(usageAccess = true, canDrawOverlays = true))
        assertEquals("usage", PermissionGuard.lost(usageAccess = false, canDrawOverlays = true))
        assertEquals("overlay", PermissionGuard.lost(usageAccess = true, canDrawOverlays = false))
        assertEquals("usage", PermissionGuard.lost(usageAccess = false, canDrawOverlays = false))
    }

    @Test fun `the alert names the permission, the time and what still counts, with a way to turn it back on`() {
        val u = AlertText.forPermission("usage", 7 * 60_000L + 5_000, "3:12 pm")
        assertEquals("Your session broke", u.title)
        assertEquals("Usage access was turned off at 3:12 pm. The 7 minutes before that still count.", u.text)
        assertEquals(Alert.Fix.UsageAccess, u.fix)
        assertEquals("Turn it back on", u.fix.label)
        val o = AlertText.forPermission("overlay", 60_000, "3:12 pm")
        assertEquals("Display over other apps was turned off at 3:12 pm. The 1 minute before that still counts.", o.text)
        assertEquals(Alert.Fix.Overlay, o.fix)
    }

    @Test fun `history calls it broken with partial credit, never done`() {
        val e = SessionEntry("android-1", 1, null, 25 * 60_000L, 7 * 60_000L, "permission-removed")
        val c = HistoryModel.card(e, java.time.ZoneId.of("UTC"), is24h = true)
        assertEquals(listOf("broken", "A permission was turned off", "7 of 25 min counted · the rest doesn't"), listOf(c.badge, c.title, c.detail))
        assertEquals(Status.ABORTED, e.status)
        // Not a completed session: the weekly goal doesn't count it.
        assertEquals(0, Progress.completedThisWeek(listOf(e), 10, java.time.ZoneId.of("UTC")))
    }
}

class QaCopyTest {

    @Test fun `fuse ring label for screen readers`() {
        assertEquals("Break ends in 5 minutes", SessionText.fuseLabel(4 * 60_000L + 12_000))
        assertEquals("Break ends in 1 minute", SessionText.fuseLabel(30_000))
    }
}

