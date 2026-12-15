package com.lockin.android.domain

import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/**
 * Home's and History's numbers. Minutes are what counts (completed sessions, aborted ones' partial credit, bailed-out
 * 0); the weekly goal counts completed sessions only. Days and weeks are local; the week starts on Monday.
 */
object Progress {

    fun dayStart(now: Long, zone: ZoneId): Long =
        Instant.ofEpochMilli(now).atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()

    fun weekStart(now: Long, zone: ZoneId): Long =
        Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
            .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            .atStartOfDay(zone).toInstant().toEpochMilli()

    /** This week's sessions that are focus time: the ones the user started (SYNC_SPEC 2), not a schedule's. */
    fun thisWeek(entries: List<SessionEntry>, now: Long, zone: ZoneId): List<SessionEntry> {
        val start = weekStart(now, zone)
        return entries.filter { !it.scheduled && it.endedAt in start..now }
    }

    fun focusedTodayMinutes(entries: List<SessionEntry>, now: Long, zone: ZoneId): Long {
        val start = dayStart(now, zone)
        return entries.filter { !it.scheduled && it.endedAt in start..now }.sumOf { it.countedMin }
    }

    fun completedThisWeek(entries: List<SessionEntry>, now: Long, zone: ZoneId): Int =
        thisWeek(entries, now, zone).count { it.status == Status.COMPLETED }

    fun weekMinutes(entries: List<SessionEntry>, now: Long, zone: ZoneId): Long =
        thisWeek(entries, now, zone).sumOf { it.countedMin }
}

/** The Focus tab's top strip and the You page's streak. Read-only views of the log; nothing here changes a rule. */
object Streak {
    /**
     * Days in a row, ending today or yesterday, with at least one completed session the user started. Today not done yet doesn't break
     * it: the streak still counts up to yesterday until today ends.
     */
    fun days(entries: List<SessionEntry>, now: Long, zone: ZoneId): Int {
        val done = entries.filter { !it.scheduled && it.status == Status.COMPLETED }
            .mapTo(hashSetOf()) { Instant.ofEpochMilli(it.endedAt).atZone(zone).toLocalDate() }
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        var day = if (today in done) today else today.minusDays(1)
        var n = 0
        while (day in done) {
            n++
            day = day.minusDays(1)
        }
        return n
    }

    fun label(days: Int): String = if (days == 0) "No streak yet" else "$days-day streak"
}

/** Home's greeting, by the local hour. 00:00–04:59 is just "Hi": "Good evening" at 3 a.m. reads wrong. */
object Greeting {
    fun now(hour: Int): String = when (hour) {
        in 0..4 -> "Hi"
        in 5..11 -> "Good morning"
        in 12..17 -> "Good afternoon"
        else -> "Good evening"
    }

    /** "4-day streak · 25 min today". */
    fun strip(streakDays: Int, todayMin: Long): String = "${Streak.label(streakDays)} · $todayMin min today"

    /** The quiet line under the start card: "This week: 3 of 5 sessions" ("This week: 3 sessions" with no goal). */
    fun week(weekDone: Int, goal: Int?): String = ProgressModel.weekLine(weekDone, goal)
}

/** The You page's total for the week, above the bars. */
object WeekTotal {
    /** The total is the bars added up, so the line can never disagree with the bars above it. */
    fun of(bars: List<WeekBars.Bar>): Long = bars.sumOf { it.minutes }
}

/**
 * Focused (counted) minutes for each day of this calendar week, Monday to Sunday: the same week as the goal and
 * "N min this week" ([Progress.thisWeek]: from Monday 00:00 up to now). Days after today are [Bar.future], always 0.
 */
object WeekBars {
    data class Bar(val day: java.time.LocalDate, val minutes: Long, val future: Boolean = false)

    fun week(entries: List<SessionEntry>, now: Long, zone: ZoneId): List<Bar> {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val monday = Instant.ofEpochMilli(Progress.weekStart(now, zone)).atZone(zone).toLocalDate()
        val byDay = Progress.thisWeek(entries, now, zone).groupBy { Instant.ofEpochMilli(it.endedAt).atZone(zone).toLocalDate() }
        return (0L..6L).map { i ->
            val d = monday.plusDays(i)
            if (d.isAfter(today)) Bar(d, 0, future = true) else Bar(d, (byDay[d] ?: emptyList()).sumOf { it.countedMin })
        }
    }
}
