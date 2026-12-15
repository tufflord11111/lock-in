package com.lockin.android.cloud

import com.lockin.android.MAX_HEARTBEAT_GAP_MS
import com.lockin.android.cloud.SessionDevices.Row
import com.lockin.android.cloud.SessionDevices.Tracked
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** The phone reporting in: the desktop's contract (e672eff, 54ff432) from the phone's side. */
class SessionDevicesTest {
    private val uid = "user1"
    private val me = "android-1234"
    private val sid = "android-sess-1"
    private val min = 60_000L
    private val t0 = 1_796_864_400_000L

    // ── Heartbeat ──

    @Test fun `a heartbeat is exactly lastSeen in server time and kind android, on this phone's own row`() {
        val path = SessionDevices.devicePath(uid, me)
        assertEquals("users/user1/devices/android-1234", path)
        val fields = SessionDevices.heartbeat(mapOf(".sv" to "timestamp"))
        assertEquals(setOf("lastSeen", "kind"), fields.keys)
        assertEquals("android", fields["kind"])
        SessionDevices.guardHeartbeat(uid, me, path, fields)
        // The phone's own clock never goes in lastSeen.
        assertThrows(IllegalArgumentException::class.java) { SessionDevices.guardHeartbeat(uid, me, path, fields + ("lastSeen" to t0)) }
        // Nothing beside it, and never another device's row.
        assertThrows(IllegalArgumentException::class.java) { SessionDevices.guardHeartbeat(uid, me, path, fields + ("name" to "x")) }
        assertThrows(IllegalArgumentException::class.java) { SessionDevices.guardHeartbeat(uid, me, SessionDevices.devicePath(uid, "windows-pc"), fields) }
        assertThrows(IllegalArgumentException::class.java) { SessionDevices.devicePath("a/b", me) }
    }

    @Test fun `another phone reporting in is never taken for the laptop`() {
        val devices = mapOf(
            me to mapOf("platform" to "android", "lastSeen" to t0, "kind" to "android"),
            // A phone row after the desktop's daily reset: only the heartbeat's two fields.
            "android-other" to mapOf("lastSeen" to t0, "kind" to "android"),
        )
        assertEquals(DeviceLinks.Laptop.NotConnected, DeviceLinks.laptop(devices, me, t0))
        val withPc = devices + ("pc" to mapOf("lastSeen" to t0, "kind" to "windows", "platform" to "windows"))
        assertTrue(DeviceLinks.laptop(withPc, me, t0) is DeviceLinks.Laptop.Online)
    }

    // ── The row ──

    @Test fun `the row's path is this phone's, under the session, ids checked`() {
        assertEquals("users/user1/sessionDevices/android-sess-1/android-1234", SessionDevices.rowPath(uid, sid, me))
        assertThrows(IllegalArgumentException::class.java) { SessionDevices.rowPath(uid, "../x", me) }
        assertThrows(IllegalArgumentException::class.java) { SessionDevices.rowPath(uid, sid, "a".repeat(65)) }
    }

    @Test fun `a new row is written whole, its minutes capped to what from to holds`() {
        assertEquals(Row(3, t0, t0 + 3 * min), SessionDevices.merge(null, Row(3, t0, t0 + 3 * min)))
        // Claims 10 minutes in a 2-minute window: capped to 3 (the rules count (to - from) / 60 000 + 1).
        assertEquals(Row(3, t0, t0 + 2 * min), SessionDevices.merge(null, Row(10, t0, t0 + 2 * min)))
    }

    @Test fun `an existing row keeps its from, and to and minutes only grow, in any order`() {
        val cur = mapOf("lockedMinutes" to 5L, "from" to t0, "to" to t0 + 6 * min)
        // A later write moves both forward; its own from is ignored.
        assertEquals(Row(9, t0, t0 + 10 * min), SessionDevices.merge(cur, Row(9, t0 + 3 * min, t0 + 10 * min)))
        // An older write landing late shrinks nothing.
        assertEquals(Row(5, t0, t0 + 6 * min), SessionDevices.merge(cur, Row(2, t0, t0 + 3 * min)))
        // Numbers as the database hands them back (Long or Double) both read.
        assertEquals(Row(5, t0, t0 + 6 * min), SessionDevices.merge(mapOf("lockedMinutes" to 5.0, "from" to t0.toDouble(), "to" to (t0 + 6 * min).toDouble()), Row(0, t0, t0)))
    }

    @Test fun `whole minutes, server times, and the guard mirrors the rules`() {
        assertEquals(Row(2, t0, t0 + 150_000), SessionDevices.row(t0, t0 + 150_000, 179_999))
        // to never before from.
        assertEquals(t0, SessionDevices.row(t0, t0 - 5_000, 0).to)
        val path = SessionDevices.rowPath(uid, sid, me)
        SessionDevices.guardRow(uid, sid, me, path, Row(3, t0, t0 + 3 * min))
        assertThrows(IllegalArgumentException::class.java) { SessionDevices.guardRow(uid, sid, me, path, Row(9, t0, t0 + 3 * min)) }
        assertThrows(IllegalArgumentException::class.java) { SessionDevices.guardRow(uid, sid, me, path, Row(1, t0, t0 - 1)) }
        assertThrows(IllegalArgumentException::class.java) { SessionDevices.guardRow(uid, sid, "android-other", path, Row(1, t0, t0 + min)) }
    }

    // ── Only time actually enforced ──

    @Test fun `asleep counts, a frozen process doesn't`() {
        // Ticking along, screen on.
        assertEquals(1_000, SessionDevices.enforcedMs(elapsedGap = 1_000, uptimeGap = 1_000))
        // Deep sleep: elapsed moved, uptime didn't. The watcher lived and the phone stayed locked.
        assertEquals(30 * min, SessionDevices.enforcedMs(elapsedGap = 30 * min, uptimeGap = 2_000))
        // Awake but no tick for longer than the watcher allows: frozen, not enforced.
        assertEquals(0, SessionDevices.enforcedMs(elapsedGap = 5 * min, uptimeGap = MAX_HEARTBEAT_GAP_MS + 1))
        assertEquals(0, SessionDevices.enforcedMs(elapsedGap = -5, uptimeGap = 0))
    }

    @Test fun `the tracker - starts with the shared session, counts only while it lasts, hands over when joined`() {
        // On this phone only (no shared id): nothing tracked, nothing counted.
        assertEquals(null to null, SessionDevices.step(null, null, 1_000, t0))
        // Shared: from is the server's now, nothing counted before it.
        val (a, _) = SessionDevices.step(null, sid, 5_000, t0)
        assertEquals(Tracked(sid, t0, 0), a)
        val (b, _) = SessionDevices.step(a, sid, 60_000, t0 + 60_000)
        assertEquals(Tracked(sid, t0, 60_000), b)
        // Joined another device's session: a new row from now, and the old one handed back for its last word.
        val (c, left) = SessionDevices.step(b, "pc-session", 1_000, t0 + 61_000)
        assertEquals(Tracked("pc-session", t0 + 61_000, 0), c)
        assertEquals(b, left)
        // The shared id gone mid-session: kept as it was, not counted.
        assertEquals(c to null, SessionDevices.step(c, null, 9_000, t0 + 70_000))
    }

    @Test fun `no server clock yet - counted all the same, from set once the clock is known, never claiming more`() {
        var t = SessionDevices.step(null, sid, 0, null).first!!
        assertNull(t.fromServer)
        assertNull(SessionDevices.rowFor(t, t0))
        t = SessionDevices.step(t, sid, 90_000, null).first!!
        t = SessionDevices.step(t, sid, 30_000, t0).first!!
        assertEquals(t0 - 120_000, t.fromServer)
        assertEquals(Row(2, t0 - 120_000, t0), SessionDevices.rowFor(t, t0))
    }

    @Test fun `kept for a restarted watcher, junk read as nothing`() {
        val t = Tracked(sid, t0, 123_456)
        assertEquals(t, SessionDevices.decode(SessionDevices.encode(t)))
        assertEquals(Tracked(sid, null, 5), SessionDevices.decode(SessionDevices.encode(Tracked(sid, null, 5))))
        for (junk in listOf(null, "", "x|1", "bad/id|1|2", "$sid|1|-3", "$sid|1|nope")) assertNull(junk, SessionDevices.decode(junk))
    }
}
