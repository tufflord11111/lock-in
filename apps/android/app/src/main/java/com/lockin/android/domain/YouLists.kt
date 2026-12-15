package com.lockin.android.domain

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/** You's own list stays short: today's sessions, or the last few. The rest is on the History page ([HistoryWeeks]). */
object RecentSessions {
    const val MAX = 5

    /** Today's sessions, newest first, at most [MAX]; none today, the last [MAX] of any day. */
    fun pick(entries: List<SessionEntry>, now: Long, zone: ZoneId): List<SessionEntry> {
        val newest = entries.sortedByDescending { it.endedAt }
        val today = newest.filter { it.endedAt in Progress.dayStart(now, zone)..now }
        return (today.ifEmpty { newest }).take(MAX)
    }

    fun days(entries: List<SessionEntry>, now: Long, zone: ZoneId, is24h: Boolean): List<ProgressDay> =
        ProgressModel.days(pick(entries, now, zone), now, zone, is24h)
}

/** The History page: every session, a week at a time (Monday to Sunday), newest week first, only weeks with any. */
object HistoryWeeks {
    /** How many weeks show at first, and how many more come as the list nears its end. */
    const val PAGE = 4

    data class Week(val monday: LocalDate, val entries: List<SessionEntry>)

    fun weeks(entries: List<SessionEntry>, zone: ZoneId): List<Week> = entries
        .groupBy { monday(Instant.ofEpochMilli(it.endedAt).atZone(zone).toLocalDate()) }
        .toSortedMap(compareByDescending { it })
        .map { (m, list) -> Week(m, list.sortedByDescending { it.endedAt }) }

    fun monday(day: LocalDate): LocalDate = day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

    /** The week's locked-in minutes: as on You's bars, only sessions the user started (a schedule's add nothing). */
    fun minutes(week: Week): Long = week.entries.filter { !it.scheduled }.sumOf { it.countedMin }

    /**
     * "Mon 7 – Sun 13 · 107 min" in this month; another month names it, "Mon 2 – Sun 8 Nov", and a week across two
     * "Mon 30 Nov – Sun 6 Dec"; another year adds it.
     */
    fun title(monday: LocalDate, minutes: Long, today: LocalDate): String {
        val sunday = monday.plusDays(6)
        val month = DateTimeFormatter.ofPattern("MMM", Locale.US)
        val thisMonth = monday.month == today.month && sunday.month == today.month && monday.year == today.year
        val start = "Mon ${monday.dayOfMonth}" + if (monday.month != sunday.month) " ${month.format(monday)}" else ""
        val end = "Sun ${sunday.dayOfMonth}" + if (thisMonth) "" else " ${month.format(sunday)}"
        val year = if (sunday.year != today.year) " ${sunday.year}" else ""
        return "$start – $end$year · $minutes min"
    }

    fun days(week: Week, now: Long, zone: ZoneId, is24h: Boolean): List<ProgressDay> = ProgressModel.days(week.entries, now, zone, is24h)
}

/** You's one line for the schedules that ran this week; the per-schedule lines ([Scheduled.lines]) are behind it. */
object KeptSummary {
    /** Kept and ran, every schedule together; null when none ran. Kept: not ended early with a break. */
    fun of(entries: List<SessionEntry>): Pair<Int, Int>? {
        val ran = entries.filter { it.scheduled }
        if (ran.isEmpty()) return null
        return ran.count { it.status != Status.BAILED_OUT } to ran.size
    }

    fun thisWeek(entries: List<SessionEntry>, now: Long, zone: ZoneId): Pair<Int, Int>? =
        of(entries.filter { it.endedAt in Progress.weekStart(now, zone)..now })
}

/**
 * The weekly goal changes at once only upwards: raising it can only ask more of this week. Lowering it, or None, starts
 * next Monday, so a week can't be made "met" by dropping the bar in it. Until then the goal now stays and [Next] waits
 * (config/weeklyGoalNext, SYNC_SPEC 7).
 */
object GoalChange {
    /** [sessions] null: None. [from]: the Monday it starts. */
    data class Next(val sessions: Int?, val from: LocalDate)

    /** The goal and what waits, as kept. */
    data class Goal(val sessions: Int?, val next: Next?)

    /** "3|2026-12-21", 0 for None; null for nothing or anything unreadable. */
    fun encode(next: Next?): String? = next?.let { "${it.sessions ?: 0}|${it.from}" }

    fun decode(text: String?): Next? = text?.split('|')?.takeIf { it.size == 2 }?.let { (n, d) ->
        val from = runCatching { LocalDate.parse(d) }.getOrNull() ?: return null
        val sessions = n.toIntOrNull() ?: return null
        Next(if (sessions == 0) null else sessions.takeIf { WeeklyGoal.forSessions(it) != null } ?: return null, from)
    }

    /** config/weeklyGoalNext: {goal: 3 | 5 | 7 | 0 for None, from: "2026-12-21"}. */
    fun fromConfig(node: Any?): Next? {
        val m = node as? Map<*, *> ?: return null
        return decode("${(m["goal"] as? Number)?.toInt() ?: return null}|${m["from"] as? String ?: return null}")
    }

    fun toConfig(next: Next?): Map<String, Any>? = next?.let { mapOf("goal" to (it.sessions ?: 0).toLong(), "from" to it.from.toString()) }

    /** Picking [pick] (null: None) on [today] with [now] in place. Picking the goal now takes back a change waiting. */
    fun pick(now: Goal, pick: Int?, today: LocalDate): Goal = when {
        pick == now.sessions -> Goal(pick, null)
        (pick ?: 0) > (now.sessions ?: 0) -> Goal(pick, null)
        else -> Goal(now.sessions, Next(pick, today.with(TemporalAdjusters.next(DayOfWeek.MONDAY))))
    }

    /** What counts on [today]: the change waiting, once its Monday has come. */
    fun due(goal: Goal, today: LocalDate): Goal =
        if (goal.next != null && !today.isBefore(goal.next.from)) Goal(goal.next.sessions, null) else goal
}
