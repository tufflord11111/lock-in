package com.lockin.android.domain

import com.lockin.android.main.Tab
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** 0.4.0 redesign: the Focus tab's strip, the streak, the 7-day bars and the tabs. Views only; no rule changes. */
class RedesignTest {

    private val zone = ZoneId.of("Asia/Singapore")
    private fun at(day: String, hour: Int = 10) = LocalDate.parse(day).atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()
    private fun done(day: String, min: Long = 25, hour: Int = 10) =
        SessionEntry("android-${at(day, hour)}", at(day, hour), at(day, hour) - min * 60_000, min * 60_000, min * 60_000, "complete")
    private fun bailed(day: String) = SessionEntry("b-${at(day)}", at(day), null, 25 * 60_000, 3 * 60_000, "bailed-out")

    @Test fun `streak counts completed days in a row up to today`() {
        val log = listOf(done("2026-12-05"), done("2026-12-06"), done("2026-12-07"))
        assertEquals(3, Streak.days(log, at("2026-12-07", 20), zone))
    }

    @Test fun `today not done yet keeps yesterday's streak`() {
        val log = listOf(done("2026-12-05"), done("2026-12-06"))
        assertEquals(2, Streak.days(log, at("2026-12-07", 9), zone))
    }

    @Test fun `a missed day ends the streak, and bail-outs don't count`() {
        val log = listOf(done("2026-12-04"), bailed("2026-12-05"), done("2026-12-06"))
        assertEquals(1, Streak.days(log, at("2026-12-07", 9), zone))
        assertEquals(0, Streak.days(listOf(done("2026-12-04")), at("2026-12-07"), zone))
    }

    @Test fun `greeting and strip`() {
        assertEquals("Good morning", Greeting.now(8))
        assertEquals("Good afternoon", Greeting.now(13))
        assertEquals("Good evening", Greeting.now(22))
        assertEquals("Good evening", Greeting.now(23))
        assertEquals("4-day streak · 25 min today", Greeting.strip(4, 25))
        assertEquals("No streak yet · 0 min today", Greeting.strip(0, 0))
    }

    @Test fun `00 00 to 04 59 is Hi, then morning from 05 00`() {
        assertEquals("Hi", Greeting.now(0))
        assertEquals("Hi", Greeting.now(2))
        assertEquals("Hi", Greeting.now(4))
        assertEquals("Hi", Greeting.now(2))
        assertEquals("Hi", Greeting.now(3))
        assertEquals("Good morning", Greeting.now(5))
        assertEquals("Good afternoon", Greeting.now(12))
        assertEquals("Good evening", Greeting.now(18))
    }

    @Test fun `this week's line under the start card`() {
        assertEquals("This week: 3 of 5 sessions", Greeting.week(3, 5))
        assertEquals("This week: 0 of 5 sessions", Greeting.week(0, 5))
        assertEquals("This week: 1 session", Greeting.week(1, null))
        assertEquals("This week: 2 sessions", Greeting.week(2, null))
    }

    @Test fun `week total under the bars`() {
        // Monday 7 Dec 2026: Sunday's 45 min is last week; today's 25 + 30 count.
        val log = listOf(done("2026-12-06", 45), done("2026-12-07", 25, 9), done("2026-12-07", 30, 14))
        assertEquals("55 min", appTime(WeekTotal.of(WeekBars.week(log, at("2026-12-07", 23), zone))))
    }

    @Test fun `bars are this week, Monday to Sunday, counted minutes only`() {
        // Wednesday 9 Dec 2026, 20:00. Monday 7 is the week's first bar; Sunday 6 (last week) is in no bar.
        val log = listOf(
            done("2026-12-06", 90), done("2026-12-07", 25), done("2026-12-09", 25), done("2026-12-09", 45, hour = 15), bailed("2026-12-08"),
        )
        val bars = WeekBars.week(log, at("2026-12-09", 20), zone)
        assertEquals(7, bars.size)
        assertEquals((7..13).map { LocalDate.parse("2026-12-%02d".format(it)) }, bars.map { it.day })
        assertEquals(listOf(25L, 0L, 70L, 0L, 0L, 0L, 0L), bars.map { it.minutes })
        assertEquals(listOf(false, false, false, true, true, true, true), bars.map { it.future })
    }

    @Test fun `on Monday only Monday has a bar, on Sunday none is still to come`() {
        val log = listOf(done("2026-12-06", 45), done("2026-12-07", 25))
        val monday = WeekBars.week(log, at("2026-12-07", 12), zone)
        assertEquals(LocalDate.parse("2026-12-07"), monday.first().day)
        assertEquals(listOf(false, true, true, true, true, true, true), monday.map { it.future })
        assertEquals(25L, monday.first().minutes)
        val sunday = WeekBars.week(log, at("2026-12-13", 12), zone)
        assertEquals(LocalDate.parse("2026-12-13"), sunday.last().day)
        assertEquals(0, sunday.count { it.future })
    }

    @Test fun `the total under the bars is the bars added up, and the same week as the goal`() {
        // Odd seconds on two days: the total still equals what the bars show.
        val log = listOf(
            done("2026-12-06", 45),
            SessionEntry("a", at("2026-12-07"), at("2026-12-07") - 1_530_000, 1_530_000, 1_530_000, "complete"), // 25.5 min
            SessionEntry("b", at("2026-12-08"), at("2026-12-08") - 1_530_000, 1_530_000, 1_530_000, "complete"),
            done("2026-12-09", 30, hour = 9),
        )
        val now = at("2026-12-09", 20)
        val bars = WeekBars.week(log, now, zone)
        assertEquals(bars.sumOf { it.minutes }, WeekTotal.of(bars))
        assertEquals("1 h 22 min", appTime(WeekTotal.of(bars)))
        // Every session the goal counts this week lands in exactly one bar, and nothing else does.
        val inWeek = Progress.thisWeek(log, now, zone)
        assertEquals(3, inWeek.size)
        assertEquals(inWeek.count { it.status == Status.COMPLETED }, Progress.completedThisWeek(log, now, zone))
        assertEquals(bars.first().day, java.time.Instant.ofEpochMilli(Progress.weekStart(now, zone)).atZone(zone).toLocalDate())
    }

    @Test fun `old saved tab names open Home`() {
        assertEquals(Tab.Focus, Tab.of("Home"))
        assertEquals(Tab.Focus, Tab.of("History"))
        assertEquals(Tab.Focus, Tab.of("Progress"))
        assertEquals(Tab.Focus, Tab.of(null))
        assertEquals(Tab.Plan, Tab.of("Plan"))
        assertEquals(listOf("Plan", "Lock in", "Pack"), Tab.entries.map { it.label })
    }

    private fun entry(reason: String, start: String, startMin: Int, lenMin: Long, creditedMin: Long): SessionEntry {
        val st = LocalDate.parse(start).atTime(10, startMin).atZone(zone).toInstant().toEpochMilli()
        val end = st + lenMin * 60_000
        return SessionEntry("android-$end", end, st, lenMin * 60_000, creditedMin * 60_000, reason)
    }

    @Test fun `progress rows are one compact line each`() {
        assertEquals("10:19 am · 25 min · Done", ProgressModel.row(entry("complete", "2026-12-07", 19, 25, 25), zone, false).line)
        assertEquals(null, ProgressModel.row(entry("complete", "2026-12-07", 19, 25, 25), zone, false).note)
        assertEquals("10:00 am · 45 min · Took a break", ProgressModel.row(entry("bailed-out", "2026-12-07", 0, 45, 10), zone, false).line)
        val broken = ProgressModel.row(entry("restricted", "2026-12-07", 0, 25, 12), zone, false)
        assertEquals("10:00 am · 12 of 25 min · Broken", broken.line)
        assertEquals("Your phone's battery settings stopped Lock-In", broken.note)
        assertEquals("10:00 · 25 min · Done", ProgressModel.row(entry("complete", "2026-12-07", 0, 25, 25), zone, true).line)
    }

    @Test fun `progress days, newest first, sentence case`() {
        val log = listOf(entry("complete", "2026-12-05", 0, 25, 25), entry("complete", "2026-12-07", 0, 25, 25), entry("complete", "2026-12-06", 0, 25, 25))
        val days = ProgressModel.days(log, at("2026-12-07", 20), zone, false)
        assertEquals(listOf("Today", "Yesterday", "Saturday 5 December"), days.map { it.label })
    }

    @Test fun `weekly goal and bail-outs`() {
        assertEquals("3 of 5 sessions", ProgressModel.goal(3, 5))
        assertEquals("1 session", ProgressModel.goal(1, null))
        assertEquals("1 left today", ProgressModel.bailOuts(1))
        assertEquals("0 left today", ProgressModel.bailOuts(0))
    }
}
