package com.lockin.android.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** v0.3 limits, pause and the day they're counted in. */
class GuardTest {

    private val berlin = ZoneId.of("Europe/Berlin")
    private val day = LocalDate.of(2026, 12, 2)
    private fun wallAt(h: Int, m: Int = 0, d: LocalDate = day, zone: ZoneId = berlin) =
        LocalDateTime.of(d, java.time.LocalTime.of(h, m)).atZone(zone).toInstant().toEpochMilli()
    private val yt = "com.google.android.youtube"
    private val ig = "com.instagram.android"
    private fun rule(min: Int, vararg apps: String) = LimitRule(min, apps.toSet())

    // ─ The day

    @Test fun `limit rollover - the day ends at local midnight by elapsed time`() {
        val start = DayClock.start(elapsed = 1_000, wall = wallAt(22), zone = berlin, boot = 1)
        assertEquals("2026-12-02", start.day)
        assertEquals(1_000 + 2 * 3_600_000L, start.endElapsed)
        val before = DayClock.advance(start, 1_000 + 2 * 3_600_000L - 1, wallAt(23, 59), berlin, 1)
        assertFalse(before.rolled)
        val after = DayClock.advance(before.state, 1_000 + 2 * 3_600_000L + 60_000, wallAt(0, 1, day.plusDays(1)), berlin, 1)
        assertTrue(after.rolled)
        assertEquals("2026-12-03", after.state.day)
    }

    @Test fun `moving the clock back mid-day never starts today again`() {
        val s = DayClock.start(0, wallAt(15), berlin, 1)
        // Clock set back to yesterday 15:00.
        val back = DayClock.advance(s, 60_000, wallAt(15, 1, day.minusDays(1)), berlin, 1)
        assertFalse(back.rolled)
        assertEquals("2026-12-02", back.state.day)
        assertTrue(back.jumpMs!! < 0)
        // At the real midnight (9 h later by elapsed time) the next day starts, even though the clock still says the 2nd.
        val night = DayClock.advance(back.state, 9 * 3_600_000L + 1, wallAt(0, 1, day), berlin, 1)
        assertTrue(night.rolled)
        assertEquals("2026-12-03", night.state.day)
    }

    @Test fun `moving the clock forward to tomorrow doesn't reset today early`() {
        val s = DayClock.start(0, wallAt(15), berlin, 1)
        val fwd = DayClock.advance(s, 60_000, wallAt(15, 1, day.plusDays(1)), berlin, 1)
        assertFalse(fwd.rolled)
        assertEquals("2026-12-02", fwd.state.day)
        assertTrue(fwd.jumpMs!! > 0)
    }

    @Test fun `a time zone change mid-day keeps today until the old midnight`() {
        val s = DayClock.start(0, wallAt(20), berlin, 1)
        val tokyo = ZoneId.of("Asia/Tokyo")
        // 20:01 Berlin is 04:01 the next day in Tokyo.
        val moved = DayClock.advance(s, 60_000, wallAt(20, 1), tokyo, 1)
        assertFalse(moved.rolled)
        assertEquals("2026-12-02", moved.state.day)
    }

    @Test fun `after a restart the wall clock may move the day forward, never back`() {
        val s = DayClock.start(500_000_000, wallAt(15), berlin, 1)
        val nextDay = DayClock.advance(s, 10_000, wallAt(8, 0, day.plusDays(1)), berlin, 2)
        assertTrue(nextDay.rolled)
        assertEquals("2026-12-03", nextDay.state.day)
        val behind = DayClock.advance(s, 10_000, wallAt(8, 0, day.minusDays(1)), berlin, 2)
        assertFalse(behind.rolled)
        assertEquals("2026-12-02", behind.state.day)
        assertTrue(behind.note != null)
    }

    @Test fun `a DST day is 23 hours long`() {
        val spring = LocalDate.of(2027, 3, 28)
        assertEquals(23 * 3_600_000L, DayClock.msToMidnight(wallAt(0, 0, spring), berlin))
        val autumn = LocalDate.of(2026, 10, 25)
        assertEquals(25 * 3_600_000L, DayClock.msToMidnight(wallAt(0, 0, autumn), berlin))
    }

    // ─ Limits

    @Test fun `tightening takes effect now - fewer minutes and a new limit`() {
        var b = Limits.empty(day)
        b = Limits.set(b, yt, rule(30, yt))
        assertEquals(30, b.today[yt]!!.minutes)
        b = Limits.set(b, yt, rule(15, yt))
        assertEquals(15, b.today[yt]!!.minutes)
        assertEquals(15, b.tomorrow[yt]!!.minutes)
        assertFalse(Limits.changesTomorrow(b, yt))
    }

    @Test fun `edit-tomorrow - more minutes waits for midnight`() {
        var b = Limits.set(Limits.empty(day), yt, rule(30, yt))
        b = Limits.set(b, yt, rule(60, yt))
        assertEquals(30, b.today[yt]!!.minutes)
        assertEquals(60, b.tomorrow[yt]!!.minutes)
        assertTrue(Limits.changesTomorrow(b, yt))
        assertEquals("30 min today · new limit starts tomorrow (60 min)", LimitStatus.line(b.today[yt], b.tomorrow[yt]))
        val next = Limits.rollover(b, day.plusDays(1))
        assertEquals(60, next.today[yt]!!.minutes)
        assertEquals("2026-12-03", next.day)
    }

    @Test fun `removing a limit waits for midnight, and the watcher keeps running until then (A1)`() {
        var b = Limits.set(Limits.empty(day), yt, rule(30, yt))
        b = Limits.set(b, yt, null)
        assertEquals(30, b.today[yt]!!.minutes)
        assertNull(b.tomorrow[yt])
        assertEquals(listOf(yt), Limits.endingTonight(b))
        assertTrue(GuardPlan.shouldWatch(b, PauseSettings()))
        assertEquals("Your YouTube limit ends at midnight", GuardPlan.endingLine(b, PauseSettings()) { "YouTube" })
        assertEquals("30 min a day · ends at midnight", LimitStatus.line(b.today[yt], b.tomorrow[yt]))
        val next = Limits.rollover(b, day.plusDays(1))
        assertFalse(GuardPlan.shouldWatch(next, PauseSettings()))
    }

    @Test fun `a group - adding an app counts now, taking one out waits for midnight`() {
        val g = Limits.GROUP + "social"
        var b = Limits.set(Limits.empty(day), g, rule(60, yt))
        b = Limits.set(b, g, rule(60, yt, ig))
        assertEquals(setOf(yt, ig), b.today[g]!!.members)
        b = Limits.set(b, g, rule(60, ig))
        assertEquals(setOf(yt, ig), b.today[g]!!.members)
        assertEquals(setOf(ig), b.tomorrow[g]!!.members)
        // A shared budget: 40 + 20 min uses up 60.
        assertTrue(Limits.exhausted(b.today[g]!!, mapOf(yt to 40 * 60_000L, ig to 20 * 60_000L)))
        assertEquals(g, Limits.exhaustedFor(yt, b, mapOf(yt to 40 * 60_000L, ig to 20 * 60_000L))!!.first)
    }

    @Test fun `a used-up limit stays used up until the day rolls`() {
        val b = Limits.set(Limits.empty(day), yt, rule(30, yt))
        assertNull(Limits.exhaustedFor(yt, b, mapOf(yt to 29 * 60_000L)))
        assertTrue(Limits.exhaustedFor(yt, b, mapOf(yt to 30 * 60_000L)) != null)
        assertEquals("You've used your 30 min of YouTube today. Back tomorrow.", LimitText.reached(30, "YouTube"))
    }

    @Test fun `no limits on system apps - phone, messages, settings and the launcher are cleaned out`() {
        val never = Unblockable.all(listOf("com.huawei.android.launcher"))
        var b = Limits.empty(day)
        b = Limits.set(b, "com.android.settings", rule(15, "com.android.settings"))
        b = Limits.set(b, Limits.GROUP + "social", rule(30, yt, "com.google.android.dialer", "com.huawei.android.launcher"))
        val clean = Limits.clean(b, never)
        assertFalse("com.android.settings" in clean.today)
        assertEquals(setOf(yt), clean.today[Limits.GROUP + "social"]!!.members)
        assertEquals(emptyMap<String, Int>(), PauseRules.clean(PauseSettings(mapOf("com.android.phone" to 3)), never).apps)
        val apps = listOf(AppFacts("com.android.settings", 4, false), AppFacts(ig, 4, false))
        assertEquals(setOf(ig), Groups.preset(GroupKind.Social, apps, never))
    }

    @Test fun `heads-ups at half used and at 5 min left`() {
        val r = rule(30, yt)
        assertEquals(listOf(Notice.Half), Limits.notices(r, 14 * 60_000L, 15 * 60_000L))
        assertEquals(listOf(Notice.FiveLeft), Limits.notices(r, 24 * 60_000L + 59_000, 25 * 60_000L))
        assertEquals(emptyList<Notice>(), Limits.notices(r, 16 * 60_000L, 17 * 60_000L))
        // A 5-minute limit: no "5 min left" (it would be at the start).
        assertEquals(listOf(Notice.Half), Limits.notices(rule(5, yt), 0, 3 * 60_000L))
    }

    // ─ The watcher's start and stop

    @Test fun `the watcher runs only while a limit or a pause is set`() {
        assertFalse(GuardPlan.shouldWatch(null, null))
        assertFalse(GuardPlan.shouldWatch(Limits.empty(day), PauseSettings()))
        assertTrue(GuardPlan.shouldWatch(null, PauseSettings(mapOf(yt to 6))))
        assertTrue(GuardPlan.shouldWatch(Limits.set(Limits.empty(day), yt, rule(30, yt)), PauseSettings()))
    }

    @Test fun `turning off the last pause stops the watcher at once`() {
        val on = PauseSettings(mapOf(yt to 6))
        assertTrue(GuardPlan.shouldWatch(Limits.empty(day), on))
        val off = on.copy(apps = on.apps - yt)
        assertFalse(GuardPlan.shouldWatch(Limits.empty(day), off))
    }

    // ─ Pause

    @Test fun `pause cooldown - after open anyway, no pause for that app until it passes`() {
        val s = PauseSettings(mapOf(yt to 6), cooldownMin = 5)
        assertTrue(PauseRules.shouldPause(yt, s, openedAnyway = null, now = 0))
        assertFalse(PauseRules.shouldPause(yt, s, openedAnyway = 1_000, now = 1_000 + 4 * 60_000))
        assertTrue(PauseRules.shouldPause(yt, s, openedAnyway = 1_000, now = 1_000 + 5 * 60_000))
        assertFalse(PauseRules.shouldPause(ig, s, null, 0))
        assertEquals("You've opened YouTube 3 times today", PauseRules.opensLine("YouTube", 3))
        assertEquals("You've opened YouTube once today", PauseRules.opensLine("YouTube", 1))
    }

    // ─ Ledgers, Today, recap

    @Test fun `a break is recorded once per reason a day`() {
        var l = DayLedger(day.toString())
        l = Ledgers.broke(l, LimitBreak(Ledgers.BREAK_STOPPED, 1, 42))
        l = Ledgers.broke(l, LimitBreak(Ledgers.BREAK_STOPPED, 2, 3))
        assertEquals(1, l.broken.size)
        val list = Ledgers.upsert(listOf(DayLedger("2026-10-01"), DayLedger(day.toString(), pausesWon = 1)), l)
        assertEquals(listOf(day.toString()), list.map { it.day })
        assertEquals(l, Ledgers.decode(Ledgers.encode(list)).single())
    }

    @Test fun `Today shows limited apps with the watcher's minutes and others with Android's`() {
        val b = Limits.set(Limits.empty(day), yt, rule(30, yt))
        val l = DayLedger(day.toString(), usageMs = mapOf(yt to 12 * 60_000L), opens = mapOf(yt to 5, ig to 2), pausesWon = 1,
            broken = listOf(LimitBreak(Ledgers.BREAK_STOPPED, 0, 42)))
        val t = TodayView.model(l, b, setOf(ig), mapOf(ig to 7L, yt to 99L), emptyList())
        assertEquals(listOf(yt, ig), t.rows.map { it.pkg })
        assertEquals("12 of 30 min · 5 opens", TodayView.rowLine(t.rows[0]))
        assertEquals("7 min · 2 opens", TodayView.rowLine(t.rows[1]))
        assertEquals(listOf("Limit broken · Lock-In was stopped (42 min)"), t.breaks)
    }

    @Test fun `weekly recap counts last Monday to Sunday`() {
        val monday = LocalDate.of(2026, 11, 23)
        val zone = ZoneId.of("UTC")
        fun at(d: LocalDate) = d.atTime(10, 0).atZone(zone).toInstant().toEpochMilli()
        val log = listOf(
            SessionEntry("a", at(monday), at(monday) - 1_500_000, 1_500_000, 1_500_000, "complete"),
            SessionEntry("b", at(monday.plusDays(6)), null, 1_500_000, 600_000, "user-stop", userStop = true),
            SessionEntry("c", at(monday.plusDays(7)), null, 1_500_000, 1_500_000, "complete"),
        )
        val ledgers = listOf(
            DayLedger(monday.toString(), pausesWon = 2, limits = 1),
            DayLedger(monday.plusDays(1).toString(), limits = 1, broken = listOf(LimitBreak("x", 0))),
            DayLedger(monday.plusDays(7).toString(), pausesWon = 5, limits = 1),
        )
        assertEquals(monday, Recap.lastWeekStart(LocalDate.of(2026, 12, 2)))
        val r = Recap.week(log, ledgers, monday, zone)
        assertEquals(2, r.sessions)
        assertEquals(1, r.completed)
        assertEquals(35L, r.focusedMin)
        assertEquals(1, r.limitsKept)
        assertEquals(1, r.limitsBroken)
        assertEquals(2, r.pausesWon)
        assertEquals("Last week: 35 min focused · 2 sessions · 2 pauses won", Recap.notificationLine(r))
    }

    @Test fun `the recap is the last complete week, with its real minutes`() {
        val z = ZoneId.of("Asia/Singapore")
        fun at(d: Int, h: Int, m: Int = 0) = java.time.ZonedDateTime.of(2026, 12, d, h, m, 0, 0, z).toInstant().toEpochMilli()
        fun done(end: Long, min: Long) = SessionEntry("s$end", end, end - min * 60_000, min * 60_000, min * 60_000, "complete")
        val log = listOf(
            done(at(6, 23, 59), 11), // Sunday the 6th: the week before
            done(at(7, 0, 5), 5), done(at(13, 14, 36), 25), done(at(13, 20), 59), // Monday the 7th to Sunday the 13th
            done(at(14, 7), 100), // this week
        )
        val monday = Recap.lastComplete(log, emptyList(), at(14, 9), z)
        assertEquals("Mon 7 – Sun 13", Recap.dates(monday.weekStart))
        assertEquals(89L, monday.focusedMin)
        assertEquals(3, monday.sessions)
        // The whole of this week it stays the same; the first minute of Monday the 14th already shows it.
        assertEquals(monday, Recap.lastComplete(log, emptyList(), at(14, 0), z))
        assertEquals(monday, Recap.lastComplete(log, emptyList(), at(20, 23, 59), z))
        // On Sunday the 13th that week isn't over: the one before.
        val sunday = Recap.lastComplete(log, emptyList(), at(13, 23, 24), z)
        assertEquals("Mon 30 – Sun 6", Recap.dates(sunday.weekStart))
        assertEquals(11L, sunday.focusedMin)
    }

    // ─ Block screen lines, browser tip

    @Test fun `block-screen lines never repeat twice in a row`() {
        assertEquals(12, BlockLines.LINES.size)
        // Sentence case: no line, and no sentence in it, starts with a lower-case letter.
        assertTrue(BlockLines.LINES.none { Regex("(^|[.?!] )[a-z]").containsMatchIn(it) })
        var prev = -1
        for (roll in 0 until 200) {
            val next = BlockLines.next(prev, roll * 7919)
            assertTrue(next in BlockLines.LINES.indices)
            assertNotEquals(prev, next)
            prev = next
        }
    }

    @Test fun `browser tip shows when a web app is limited and the browser isn't`() {
        val chrome = "com.android.chrome"
        assertEquals(chrome, BrowserTip.browserToName(setOf(yt), chrome))
        assertNull(BrowserTip.browserToName(setOf(yt, chrome), chrome))
        assertNull(BrowserTip.browserToName(setOf("com.king.candycrush"), chrome))
        assertEquals("These sites still open in chrome. Add chrome too if that's your loophole.", BrowserTip.line("Chrome"))
    }
}
