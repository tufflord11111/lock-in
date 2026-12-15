package com.lockin.android.domain

import androidx.datastore.preferences.core.mutablePreferencesOf
import com.lockin.android.Keys
import com.lockin.android.data.AppKeys
import com.lockin.android.data.accountLog
import com.lockin.android.data.accountSessions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/** docs/sync/SYNC_SPEC.md, "Test cases both apps should pass", and the rest of sections 1 to 3 and 5. */
class AccountLogTest {
    private val zone: ZoneId = ZoneId.of("Asia/Ho_Chi_Minh")
    /** December 2026: the 14th is a Monday. */
    private fun at(day: Int, h: Int, min: Int = 0) = LocalDateTime.of(2026, 12, day, h, min).atZone(zone).toInstant().toEpochMilli()
    private val m = 60_000L

    private fun rec(end: Long, minutes: Number, status: String = "completed", device: String = "windows", id: String? = null) =
        buildMap<String, Any> {
            put("objective", ""); put("minutes", minutes); put("timestamp", end); put("status", status); put("device", device)
            if (status == "bailed-out") put("bailedOut", true)
            id?.let { put("sessionId", it) }
        }

    private fun phone(end: Long, minutes: Int, reason: String = "complete", shared: String? = null, follower: Boolean = false, extraMs: Long = 0) =
        SessionEntry("android-$end", end, end - minutes * m, minutes * m, minutes * m + extraMs, reason, sharedId = shared, follower = follower)

    private fun all(local: List<SessionEntry>, vararg server: Pair<String, Any?>) = AccountLog.merge(local, AccountLog.read(mapOf(*server)))
    private fun week(log: List<SessionEntry>, now: Long) = Progress.weekMinutes(log, now, zone) to Progress.completedThisWeek(log, now, zone)

    // ─ Weekly time ─

    @Test fun `the week adds both devices up, a session that is up and here once`() {
        val mine = phone(at(14, 9), 25)
        val up = mine.id to rec(mine.endedAt, 25, device = "android", id = mine.id)
        val pc = "session-1" to rec(at(15, 10), 50)
        assertEquals(75L to 2, week(all(listOf(mine), up, pc), at(16, 8)))
        assertEquals("not up yet", 75L to 2, week(all(listOf(mine), pc), at(16, 8)))
        assertEquals("a new phone has only the account's", 75L to 2, week(all(emptyList(), up, pc), at(16, 8)))
        assertEquals("signed out: this phone's", 25L to 1, week(all(listOf(mine)), at(16, 8)))
    }

    @Test fun `a followed session counts once, and here until the starter's record arrives`() {
        val followed = phone(at(14, 10), 50, shared = "pc-s1", follower = true)
        assertEquals(50L to 1, week(all(listOf(followed)), at(14, 11)))
        assertEquals(50L to 1, week(all(listOf(followed), "session-1" to rec(at(14, 10) + 3_000, 50, id = "pc-s1")), at(14, 11)))
        // A 1.3.1 laptop gives no id: the record that ended with it.
        val old = followed.copy(sharedId = "legacy-123")
        assertEquals(50L to 1, week(all(listOf(old), "session-1" to rec(at(14, 10) + 90_000, 50)), at(14, 11)))
        assertEquals("an hour apart is another session", 100L to 2, week(all(listOf(old), "session-1" to rec(at(14, 11), 50)), at(14, 12)))
    }

    @Test fun `two records of one session count once`() {
        val both = arrayOf("android-1" to rec(at(14, 10), 48, "aborted", "android", "s"), "session-1" to rec(at(14, 10), 50, id = "s"))
        assertEquals(50L to 1, week(all(emptyList(), *both), at(14, 11)))
    }

    @Test fun `breaks count nothing, an early end its minutes, and neither makes a streak day`() {
        val log = all(listOf(phone(at(14, 9), 12, reason = "aborted")), "session-1" to rec(at(14, 10), 0, "bailed-out"))
        assertEquals(12L to 0, week(log, at(14, 11)))
        assertEquals(0, Streak.days(log, at(14, 11), zone))
    }

    @Test fun `last week's, an overnight session on the day it ends, and whole minutes`() {
        val log = all(listOf(phone(at(14, 7), 510, extraMs = 29_000), phone(at(14, 12), 10, extraMs = 29_000)), "session-1" to rec(at(13, 23, 59), 84))
        assertEquals(520L, Progress.weekMinutes(log, at(14, 13), zone))
        assertEquals(84L, Progress.weekMinutes(log, at(13, 23, 59), zone))
    }

    @Test fun `You, the bars, the recap and the Pack say the same number`() {
        val log = all(listOf(phone(at(14, 7), 509)), "session-1" to rec(at(15, 10), 50), "session-2" to rec(at(16, 10), 25, "aborted"))
        val now = at(17, 8)
        assertEquals(584L, Progress.weekMinutes(log, now, zone))
        assertEquals(584L, Pack.weekMinutes(log, now, zone))
        assertEquals(584L, WeekBars.week(log, now, zone).sumOf { it.minutes.toLong() })
        assertEquals(584L, Recap.lastComplete(log, emptyList(), at(22, 8), zone).focusedMin.toLong())
    }

    // ─ Streak ─

    @Test fun `a streak day is a completed session on any device`() {
        val log = all(listOf(phone(at(12, 20), 25)), "session-1" to rec(at(13, 20), 50), "session-0" to rec(at(10, 20), 50))
        assertEquals("Sat on the phone, Sun on the laptop, none yet today", 2, Streak.days(log, at(14, 9), zone))
        assertEquals("a day without one ends it", 0, Streak.days(log, at(15, 9), zone))
        assertEquals("this phone alone had none on Sunday", 0, Streak.days(all(listOf(phone(at(12, 20), 25))), at(14, 9), zone))
    }

    // ─ Reading and keeping ─

    @Test fun `odd records are left out, and old ones without a device or an id still count`() {
        val node = mapOf("a" to null, "b" to "x", "c" to mapOf("minutes" to 5), "d" to mapOf("minutes" to 25L, "timestamp" to at(14, 9), "status" to "completed"))
        assertEquals(listOf("d"), AccountLog.read(node).map { it.id })
        assertEquals(emptyList<SessionEntry>(), AccountLog.read(null))
        assertEquals(1440 * m, AccountLog.read(mapOf("x" to rec(at(14, 9), 99_999))).single().creditedMs)
    }

    @Test fun `what is kept on the phone reads back the same`() {
        val read = AccountLog.read(mapOf("session-1" to rec(at(14, 9), 50, id = "pc"), "session-2" to rec(at(14, 10), 0, "bailed-out"), "session-3" to rec(at(14, 11), 7, "aborted")))
        val p = mutablePreferencesOf(AppKeys.ACCOUNT_SESSIONS to read.mapTo(hashSetOf()) { it.encode() }, Keys.LOG to setOf(phone(at(14, 8), 25).encode()))
        assertEquals(read.toSet(), p.accountSessions().toSet())
        assertEquals(listOf("completed", "bailed-out", "aborted"), read.sortedBy { it.endedAt }.map { it.status })
        assertEquals(82L to 2, week(p.accountLog(), at(14, 12)))
    }

    @Test fun `a laptop session in You's list says where, and a break with no length shows none`() {
        val days = ProgressModel.days(all(emptyList(), "a" to rec(at(14, 9), 50), "b" to rec(at(14, 10), 0, "bailed-out")), at(14, 12), zone, true)
        val rows = days.flatMap { it.rows }
        assertTrue(rows.toString(), rows.all { it.note == YouCopy.ON_LAPTOP })
        assertTrue(rows.toString(), rows.none { "0 min" in it.line.replace("50 min", "") })
    }

    // ─ Schedules aren't focus time ─

    private val night = Schedule("first-run-night", (1..7).toSet(), 22 * 60 + 30, 7 * 60)
    private val me = Schedule("first-run-me", (1..7).toSet(), 19 * 60, 20 * 60)
    private fun lock(end: Long, reason: String = "complete", code: String = "night") = phone(end, 510, reason).copy(kind = "scheduled", schedule = code)

    @Test fun `a 10-30 pm to 7 am night lock adds 0 to the leaderboard, the week, the goal and the streak`() {
        val log = listOf(lock(at(14, 7)), lock(at(15, 7)))
        val now = at(15, 8)
        assertEquals(0L, Pack.weekMinutes(log, now, zone))
        assertEquals(0L to 0, week(log, now))
        assertEquals(0L, WeekBars.week(log, now, zone).sumOf { it.minutes })
        assertEquals(0, Streak.days(log, now, zone))
        assertEquals(0, WidgetModel.bestStreak(log, zone))
        assertEquals(0L, FinishA.totalMinutes(log))
        assertNull("it can't reach the goal", GoalCelebration.due(lock(at(14, 7)), log, 1, null, zone))
        val started = log + phone(at(15, 7, 40), 25)
        assertEquals(25L, Pack.weekMinutes(started, now, zone))
        assertEquals(25L to 1, week(started, now))
        assertEquals(1, Streak.days(started, now, zone))
        assertEquals("from another phone's record too", 0L to 0, week(all(emptyList(), "android-1" to rec(at(15, 7), 510, device = "android") + ("kind" to "scheduled")), now))
    }

    @Test fun `schedules get their own line, and stay in the list under their name`() {
        val nights = (8..14).map { lock(at(it, 7), if (it == 10) "bailed-out" else "complete") }
        assertEquals(listOf("Night lock kept: 6 of 7 nights"), Scheduled.lines(nights))
        assertEquals(
            listOf("Night lock kept: 1 of 1 night", "Focus time kept: 0 of 2 days", "Your schedule kept: 1 of 1 time"),
            Scheduled.lines(listOf(lock(at(9, 9), code = "own"), lock(at(8, 16), "bailed-out", "focus"), lock(at(9, 16), "bailed-out", "focus"), nights[0], phone(at(9, 12), 25))),
        )
        assertEquals(emptyList<String>(), Scheduled.lines(listOf(phone(at(9, 12), 25))))
        assertEquals(listOf("Night lock kept: 1 of 1 night"), Scheduled.thisWeek(nights, at(14, 8), zone))
        val r = Recap.lastComplete(nights + phone(at(9, 12), 25), emptyList(), at(14, 8), zone)
        assertEquals(listOf(25L, 1, 1, listOf("Night lock kept: 5 of 6 nights")), listOf(r.focusedMin, r.sessions, r.completed, r.kept))
        assertEquals("Night lock", ProgressModel.row(nights[0], zone, true).note)
    }

    @Test fun `a session from before the kind was kept is told by the schedules, once`() {
        val all = listOf(night, me)
        fun of(e: SessionEntry) = Scheduled.stamp(e, all, zone).let { it.kind to it.schedule }
        assertEquals("scheduled" to "night", of(phone(at(14, 7), 509)))
        assertEquals("scheduled" to "me", of(phone(at(13, 20), 59)))
        assertEquals("late, to the end", "scheduled" to "night", of(phone(at(14, 7), 120)))
        val asleep = phone(at(14, 7), 509).let { it.copy(endedAt = at(14, 7, 40), lengthMs = 510 * m) }
        assertEquals("the phone slept through the end", "scheduled" to "night", of(asleep))
        assertEquals("and its record, which knows only that late end", "scheduled" to "night", of(AccountLog.read(mapOf("android-1" to rec(at(14, 7, 40), 509, device = "android"))).single()))
        assertEquals("2 minutes of one's own, ending near 8 pm", "manual" to null, of(phone(at(13, 19, 58), 2)))
        assertEquals("an hour of one's own in the evening", "manual" to null, of(phone(at(13, 22), 60)))
        assertEquals("stopped early", "scheduled" to "night", of(phone(at(14, 1), 150, "aborted")))
        assertEquals("manual" to null, of(phone(at(13, 14, 36), 25)))
        assertEquals("manual" to null, of(phone(at(14, 7), 509, follower = true)))
        assertEquals("already known", "manual" to null, of(phone(at(14, 7), 509).copy(kind = "manual")))
        // The night lock is moved later: the week that's over stays as it was.
        val node = mapOf("android-1" to rec(at(14, 7), 509, device = "android"), "session-1" to rec(at(13, 20), 59))
        val first = AccountLog.stamp(AccountLog.read(node), emptyList(), emptyList(), all, zone)
        assertEquals(setOf("android-1"), first.filter { it.scheduled }.map { it.id }.toSet())
        assertEquals(first, AccountLog.stamp(AccountLog.read(node), first, emptyList(), emptyList(), zone))
    }

    @Test fun `a friend in a night lock isn't locked in`() {
        assertNull(Pack.shownStart(100, "scheduled"))
        assertEquals(100L, Pack.shownStart(100, "manual"))
        assertEquals(100L, Pack.shownStart(100, null))
        val was = mapOf("a" to mapOf("state" to "locked-in", "lastChanged" to 50L))
        assertEquals("taken down when only a schedule runs", Pack.Say.Away, Pack.say(Pack.shownStart(100, "scheduled"), was, "a"))
        assertEquals(Pack.Say.Nothing, Pack.say(Pack.shownStart(100, "scheduled"), null, "a"))
    }

    // ─ Presence ─

    @Test fun `phone locked in and laptop online is locked in, since the phone's start`() {
        val now = at(14, 12)
        fun row(state: String, at: Long) = mapOf("state" to state, "lastChanged" to at)
        val phone = "android-1" to row("locked-in", now - 18 * m)
        assertEquals(Pack.Status.LockedIn, Pack.status(mapOf(phone, "pc" to row("online", now)), now))
        assertEquals(now - 18 * m, Pack.lockedSince(mapOf(phone, "pc" to row("online", now)), now))
        assertEquals("both: the earlier start", now - 30 * m, Pack.lockedSince(mapOf(phone, "pc" to row("locked-in", now - 30 * m)), now))
        assertEquals("beside a 1.3.x laptop's own fields", Pack.Status.LockedIn, Pack.status(row("online", now) + phone, now))
        assertEquals("a 1.3.x laptop alone", now - 5 * m, Pack.lockedSince(row("locked-in", now - 5 * m), now))
        assertEquals(Pack.Status.Online, Pack.status(mapOf("android-1" to row("offline", now), "pc" to row("online", now)), now))
        assertEquals("25 hours old", Pack.Status.Offline, Pack.status(mapOf("android-1" to row("locked-in", now - 25 * 60 * m), "pc" to row("offline", now)), now))
        assertEquals(Pack.Status.Offline, Pack.status(null, now))
        assertNull(Pack.lockedSince(mapOf("pc" to row("online", now)), now))
    }
}
