package com.lockin.android.cloud

import com.lockin.android.domain.SessionEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudRulesTest {

    private val min = 60_000L
    private fun entry(reason: String, credited: Long = 25 * min, end: Long = 1_794_300_000_000) =
        SessionEntry(SessionEntry.idFor(end), end, end - 25 * min, 25 * min, credited, reason)

    @Test fun `every uploader write path is under this user's androidSessionHistory`() {
        val e = entry("complete")
        val path = CloudPaths.session("uid123", CloudPaths.key(e))
        assertEquals("users/uid123/androidSessionHistory/android-1794300000000", path)
        assertTrue(path.startsWith("users/uid123/androidSessionHistory/"))
    }

    @Test fun `the guard refuses every other path`() {
        val bad = listOf(
            "users/uid123/sessionHistory/x",
            "users/uid123/sessionState",
            "users/uid123/config/focusActive",
            "users/uid123/config/baselineHoursLost",
            "users/uid123/history/2026-11-10",
            "users/other/androidSessionHistory/x",
            "users/uid123/androidSessionHistory/",
            "users/uid123/androidSessionHistory/x/minutes",
            "users/uid123/androidSessionHistoryX/x",
        )
        for (p in bad) assertFalse(p, runCatching { CloudPaths.guard("uid123", p) }.isSuccess)
        assertFalse(runCatching { CloudPaths.guard("a/b", "users/a/b/androidSessionHistory/x") }.isSuccess)
    }

    @Test fun `the key is the session id, so a retry lands on the same record`() {
        val e = entry("killed")
        assertEquals(CloudPaths.key(e), CloudPaths.key(e.copy(creditedMs = 1)))
        assertFalse(runCatching { CloudPaths.key(e.copy(id = "a.b")) }.isSuccess)
    }

    @Test fun `completed record`() {
        assertEquals(
            mapOf("minutes" to 25L, "timestamp" to 1_794_300_000_000L, "status" to "completed", "reason" to "complete", "device" to "android"),
            CloudRecord.of(entry("complete")),
        )
    }

    @Test fun `aborted keeps its partial credit and reason`() {
        val r = CloudRecord.of(entry("killed", credited = 12 * min + 20_000))
        assertEquals(12L, r["minutes"])
        assertEquals("aborted", r["status"])
        assertEquals("killed", r["reason"])
        assertNull(r["bailedOut"])
    }

    @Test fun `bailed out is bailedOut true with 0 minutes`() {
        val r = CloudRecord.of(entry("bailed-out", credited = 20 * min))
        assertEquals(true, r["bailedOut"])
        assertEquals(0L, r["minutes"])
        assertEquals("bailed-out", r["status"])
    }

    @Test fun `unconfirmed reboots upload as aborted with their reason`() {
        val r = CloudRecord.of(entry("reboot-clock-suspect", credited = 9 * min))
        assertEquals("aborted", r["status"])
        assertEquals("reboot-clock-suspect", r["reason"])
    }

    @Test fun `upload marks are per account and per reason`() {
        val e = entry("reboot-clock-suspect")
        assertTrue(CloudRecord.mark("a", e) != CloudRecord.mark("b", e))
        assertTrue(CloudRecord.mark("a", e) != CloudRecord.mark("a", e.copy(reason = "reboot-ended")))
    }
}

class ServerTimeTest {

    private val min = 60_000L

    @Test fun `true off-time ignores a hand-set clock`() {
        // Heartbeat: clock 10:00, server 10:00 (offset 0). Phone off 3 minutes of real time.
        // After the reboot the clock was set an hour ahead: it reads 11:03, server says 10:03 (offset −60 min).
        val hb = 10 * 60 * min
        val off = ServerTime.trueOffMs(hb, 0, hb + 63 * min, -60 * min)
        assertEquals(3 * min, off)
    }

    @Test fun `without both offsets there is no verdict but unconfirmed`() {
        assertNull(ServerTime.trueOffMs(0, null, 10 * min, 0))
        assertNull(ServerTime.trueOffMs(0, 0, 10 * min, null))
        assertEquals("reboot-clock-suspect", ServerTime.verdict(null, 5 * min))
    }

    @Test fun `off past the end checks out as ended, short of it stays unconfirmed`() {
        assertEquals("reboot-ended", ServerTime.verdict(10 * min, 10 * min))
        assertEquals("reboot-ended", ServerTime.verdict(30 * min, 10 * min))
        assertEquals("reboot-clock-suspect", ServerTime.verdict(10 * min - 1, 10 * min))
    }

    @Test fun `an offset measured later is carried back to the reconcile moment`() {
        // Reconcile at wall 1000, elapsed 50. Two seconds of elapsed later, wall reads 3000 and the offset is +500.
        // Server time then was 3500, so at the reconcile it was 1500: offset +500 at wall 1000.
        assertEquals(500L, ServerTime.offsetAt(1000, 50, 3000, 2050, 500))
        // If the clock was moved between the two moments, the elapsed clock still gives the real answer.
        assertEquals(500L - 60 * min, ServerTime.offsetAt(1000 + 60 * min, 50, 3000, 2050, 500))
    }
}

class RegistrationTest {

    @Test fun `desktop's username rules`() {
        assertEquals("pick a username.", Registration.problem("  "))
        assertEquals("use letters, numbers and underscore only.", Registration.problem("cay den"))
        assertEquals("use letters, numbers and underscore only.", Registration.problem("testuser!"))
        assertEquals("use 20 characters or fewer.", Registration.problem("a".repeat(21)))
        assertNull(Registration.problem("a".repeat(20)))
        assertNull(Registration.problem(" Testuser_01 "))
    }

    @Test fun `exactly desktop's three paths, display in capitals, key in lower case`() {
        val u = Registration.updates("uid9", "c@example.com", " Testuser_01 ", "2026-11-10T09:00:00Z")
        assertEquals(setOf("users/uid9/config", "users/uid9/public", "usernames/testuser_01"), u.keys)
        assertEquals("uid9", u["usernames/testuser_01"])
        assertEquals(mapOf("userName" to "TESTUSER_01"), u["users/uid9/public"])
        @Suppress("UNCHECKED_CAST") val config = u["users/uid9/config"] as Map<String, Any>
        assertEquals(
            mapOf(
                "userName" to "TESTUSER_01", "email" to "c@example.com", "createdAt" to "2026-11-10T09:00:00Z",
                "emailVerified" to false, "onboardingComplete" to false, "usernameSet" to true, "username" to "testuser_01",
            ),
            config,
        )
    }

    @Test fun `never config baselineHoursLost, and never anything else`() {
        val u = Registration.updates("uid9", "c@example.com", "cay", "t")
        @Suppress("UNCHECKED_CAST") val config = u["users/uid9/config"] as Map<String, Any>
        assertFalse("baselineHoursLost" in config)
        assertTrue(u.keys.none { it.contains("baselineHoursLost") || it.contains("sessionHistory") || it.contains("history") })
        for (extra in listOf("users/uid9/config/baselineHoursLost", "users/uid9/sessionState", "usernames/other", "users/uid8/config")) {
            assertFalse(extra, runCatching { Registration.guard("uid9", "cay", u.keys + extra) }.isSuccess)
        }
        assertFalse(runCatching { Registration.updates("uid9", "e", "bad name", "t") }.isSuccess)
    }
}

class ProPathTest {

}
