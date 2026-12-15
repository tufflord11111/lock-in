package com.lockin.android.cloud

import com.lockin.android.domain.SessionEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class SharedHistoryTest {

    private val min = 60_000L
    private val sg = ZoneId.of("Asia/Singapore")
    private val end = 1_794_300_000_000L // 2026-11-10 16:40 Singapore
    private fun entry(reason: String, credited: Long = 25 * min, at: Long = end) =
        SessionEntry(SessionEntry.idFor(at), at, at - 25 * min, 25 * min, credited, reason)

    @Test fun `a completed session writes desktop's shape, tagged android, and adds its minutes to the day`() {
        val w = SharedHistory.of("uid1", entry("complete"), serverNow = end + min, zone = sg)
        assertEquals("android-$end", w.key)
        assertEquals("users/uid1/sessionHistory/android-$end", w.sessionPath)
        assertEquals(
            mapOf(
                "objective" to "", "minutes" to 25L, "timestamp" to end, "status" to "completed",
                "device" to "android", "sessionId" to "android-$end",
            ),
            w.record,
        )
        assertEquals("users/uid1/history/2026-11-10", w.dayPath)
        assertEquals(25L, w.minutes)
    }

    @Test fun `the shared key is the androidSessionHistory key, so a session and its backfill are one record`() {
        val e = entry("complete")
        assertEquals(CloudPaths.key(e), SharedHistory.of("uid1", e, end, sg).key)
        val legacy = CloudRecord.of(e)
        val b = SharedHistory.fromLegacy("uid1", CloudPaths.key(e), legacy, end, sg)!!
        assertEquals(SharedHistory.of("uid1", e, end, sg), b)
    }

    @Test fun `bailed out is bailedOut true, 0 minutes and no day write`() {
        val w = SharedHistory.of("uid1", entry("bailed-out", credited = 20 * min), end, sg)
        assertEquals(0L, w.record["minutes"])
        assertEquals(true, w.record["bailedOut"])
        assertEquals("bailed-out", w.record["status"])
        assertNull(w.dayPath)
        assertEquals(0L, w.minutes)
    }

    @Test fun `an aborted session keeps its partial minutes and has no reason`() {
        val w = SharedHistory.of("uid1", entry("killed", credited = 12 * min + 20_000), end, sg)
        assertEquals(12L, w.record["minutes"])
        assertEquals("aborted", w.record["status"])
        assertFalse(w.record.containsKey("reason"))
        assertFalse(w.record.containsKey("bailedOut"))
    }

    @Test fun `settling an unconfirmed reboot changes nothing in the shared record`() {
        val a = SharedHistory.of("uid1", entry("reboot-clock-suspect", credited = 7 * min), end, sg)
        val b = SharedHistory.of("uid1", entry("reboot-ended", credited = 7 * min), end, sg)
        assertEquals(a, b)
        assertEquals(SharedHistory.mark("uid1", a.key), SharedHistory.mark("uid1", b.key))
    }

    @Test fun `under a minute writes the record but no day`() {
        val w = SharedHistory.of("uid1", entry("killed", credited = 59_000), end, sg)
        assertEquals(0L, w.record["minutes"])
        assertNull(w.dayPath)
    }

    @Test fun `the day is the local date of the end, like desktop`() {
        val lateNight = 1_794_325_140_000L // 2026-11-10 23:39 Singapore, 15:39 UTC
        assertEquals("2026-11-10", SharedHistory.day(lateNight, sg))
        assertEquals("2026-11-10", SharedHistory.day(lateNight, ZoneId.of("UTC")))
        val afterMidnight = lateNight + 30 * min // 00:09 Singapore
        assertEquals("2026-11-11", SharedHistory.day(afterMidnight, sg))
        assertEquals("users/u/history/2026-11-11", SharedHistory.of("u", entry("complete", at = afterMidnight), afterMidnight, sg).dayPath)
    }

    @Test fun `a phone clock ahead of the server is clamped to server time`() {
        val w = SharedHistory.of("uid1", entry("complete"), serverNow = end - 20 * min, zone = sg)
        assertEquals(end - 20 * min, w.record["timestamp"])
    }

    @Test fun `old records the app wrote backfill, anything else is skipped`() {
        val ok = mapOf("minutes" to 25L, "timestamp" to end, "status" to "completed", "reason" to "complete", "device" to "android")
        assertTrue(SharedHistory.fromLegacy("u", "android-1", ok, end, sg) != null)
        // Firebase hands numbers back as Long or Double.
        assertEquals(25L, SharedHistory.fromLegacy("u", "android-1", ok + ("minutes" to 25.0), end, sg)!!.minutes)
        val bad = listOf(
            "android-1" to null,
            "android-1" to "text",
            "android-1" to ok - "minutes",
            "android-1" to ok - "timestamp",
            "android-1" to ok - "status",
            "android-1" to ok + ("status" to "paused"),
            "android-1" to ok + ("minutes" to -1L),
            "android-1" to ok + ("timestamp" to 0L),
            "a.b" to ok,
            "" to ok,
            null to ok,
        )
        for ((k, v) in bad) assertNull("$k $v", SharedHistory.fromLegacy("u", k, v, end, sg))
    }

    @Test fun `a legacy bail-out backfills as 0 minutes even if it carried some`() {
        val v = mapOf("minutes" to 9L, "timestamp" to end, "status" to "bailed-out")
        val w = SharedHistory.fromLegacy("u", "android-2", v, end, sg)!!
        assertEquals(0L, w.record["minutes"])
        assertEquals(true, w.record["bailedOut"])
        assertNull(w.dayPath)
    }

    @Test fun `the guard allows exactly one session and at most one day for this user`() {
        val ok = listOf(
            setOf("users/u/sessionHistory/android-1"),
            setOf("users/u/sessionHistory/android-1", "users/u/history/2026-11-10"),
        )
        for (p in ok) SharedHistory.guard("u", p)
        val bad = listOf(
            emptySet(),
            setOf("users/u/history/2026-11-10"),
            setOf("users/u/sessionHistory/a", "users/u/sessionHistory/b"),
            setOf("users/u/sessionHistory/a", "users/u/history/2026-11-10", "users/u/history/2026-11-11"),
            setOf("users/u/sessionHistory/a", "users/u/sessionState"),
            setOf("users/u/sessionHistory/a", "users/u/config/focusActive"),
            setOf("users/other/sessionHistory/a"),
            setOf("users/u/sessionHistory/a/minutes"),
            setOf("users/u/sessionHistory/"),
            setOf("users/u/sessionHistory/a", "users/u/history/today"),
            setOf("users/u/sessionHistory/a", "users/u/history/2026-11-10/x"),
        )
        for (p in bad) assertFalse("$p", runCatching { SharedHistory.guard("u", p) }.isSuccess)
        assertFalse(runCatching { SharedHistory.guard("a/b", setOf("users/a/b/sessionHistory/x")) }.isSuccess)
    }

    @Test fun `marks are per account and session, apart from the old upload marks`() {
        val e = entry("complete")
        assertEquals("shared|u|android-$end", SharedHistory.mark("u", CloudPaths.key(e)))
        assertTrue(SharedHistory.mark("u", "k") != SharedHistory.mark("v", "k"))
        assertTrue(SharedHistory.mark("u", CloudPaths.key(e)) != CloudRecord.mark("u", e))
        assertEquals("backfill|u", SharedHistory.backfillMark("u"))
    }
    @Test fun `an overnight 22_00 to 06_00 schedule is one record of 480 on the day it ends, not split at midnight`() {
        // 2026-11-11 06:00 Singapore; started 2026-11-10 22:00.
        val ends = java.time.ZonedDateTime.of(2026, 11, 11, 6, 0, 0, 0, sg).toInstant().toEpochMilli()
        val e = SessionEntry(SessionEntry.idFor(ends), ends, ends - 480 * min, 480 * min, 480 * min, "complete")
        val w = SharedHistory.of("uid1", e, serverNow = ends + min, zone = sg)
        assertEquals(480L, w.minutes)
        assertEquals(480L, w.record["minutes"])
        assertEquals("users/uid1/history/2026-11-11", w.dayPath)
        SharedHistory.guard("uid1", setOfNotNull(w.sessionPath, w.dayPath))
    }

    @Test fun `a 24 h schedule writes 1440 minutes`() {
        val e = SessionEntry(SessionEntry.idFor(end), end, end - 1440 * min, 1440 * min, 1440 * min, "complete")
        val w = SharedHistory.of("uid1", e, serverNow = end, zone = sg)
        assertEquals(1440L, w.minutes)
        assertEquals("users/uid1/history/2026-11-10", w.dayPath)
    }

    @Test fun `a followed session never leaves the phone, so the backfill can't bring it into sessionHistory`() {
        val followed = entry("complete").copy(follower = true, sharedId = "laptop-s-1")
        assertFalse(SharedHistory.uploads(followed))
        assertTrue(SharedHistory.uploads(entry("complete")))
        assertTrue(SharedHistory.uploads(entry("complete").copy(sharedId = "android-s1")))
        // The marks survive the log's encoding.
        assertEquals(followed, SessionEntry.decode(followed.encode()))
        assertEquals(entry("complete"), SessionEntry.decode(entry("complete").encode()))
        assertFalse(entry("complete").encode().contains("follower"))
    }
}
