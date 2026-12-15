package com.lockin.android.domain

import java.time.Instant
import java.time.ZoneId

/** The home-screen widget's three sizes. A bigger one shows everything the smaller one does, and more. */
enum class WidgetSize { Small, Medium, Large }

/** The panels medium and large flip between outside a session. Small has none: it always shows Today. */
enum class WidgetPanel { Today, Streak, Week }

/** Everything the widget says outside a session. Words only; the Android side lays them out. */
data class WidgetView(
    /** "4-day streak". */
    val streak: String,
    /** "25 min today". */
    val today: String,
    /** "Best: 6 days". */
    val best: String,
    /** "This week: 2 of 5 sessions" ("This week: 2 sessions" with no goal; "6 sessions this week · goal met ✓" past it). */
    val week: String,
    /** "1 h 35 min focused this week". Never "saved". */
    val weekFocused: String,
    /** "Next: Mon 9:00 am", or null with no schedule. */
    val next: String?,
    /** "Last: 9:47 am · 25 min · Done", or null before the first session. */
    val last: String?,
    val bars: List<WeekBars.Bar>,
)

/** During a session: the title, what's blocked, and when it ends. The countdown itself is a Chronometer. */
data class WidgetSessionView(val title: String, val blocked: String, val endsAt: String)

object WidgetModel {
    /** How often medium and large flip panels: about 3 minutes. Launchers may pause it while the screen is off. */
    const val FLIP_MS = 180_000

    // Cut-offs in dp. 2 cells is the provider's minimum; 4 cells wide is medium. Large needs real room: Pixel's 2 rows
    // measure about 223dp and its 3 rows about 335dp, so 4x2 stays medium there and 4x3 is large.
    const val MIN_DP = 110
    const val WIDE_DP = 250
    const val TALL_DP = 260

    /** What the large layout spends outside its week bars: padding, the top row, the two text lines, Start, the gaps. */
    private const val LARGE_FIXED_DP = 188
    private const val BARS_MIN_DP = 44

    /** The week bars' height in a large widget of [heightDp]: everything the rest of the layout leaves. */
    fun largeBarsDp(heightDp: Int): Int = (heightDp - LARGE_FIXED_DP).coerceAtLeast(BARS_MIN_DP)

    /** The size for a widget [widthDp] by [heightDp]: the biggest layout that fits, like Android 12's size map. */
    fun sizeFor(widthDp: Int, heightDp: Int): WidgetSize = when {
        widthDp < WIDE_DP -> WidgetSize.Small
        heightDp >= TALL_DP -> WidgetSize.Large
        else -> WidgetSize.Medium
    }

    fun panels(size: WidgetSize): List<WidgetPanel> = if (size == WidgetSize.Small) emptyList() else WidgetPanel.entries

    /** Medium and large add this week's sessions and the next scheduled block. */
    fun showsWeekLine(size: WidgetSize): Boolean = size != WidgetSize.Small

    /** Large adds the Monday–Sunday bars and the last session. */
    fun showsBars(size: WidgetSize): Boolean = size == WidgetSize.Large

    fun showsLast(size: WidgetSize): Boolean = size == WidgetSize.Large

    fun of(log: List<SessionEntry>, now: Long, zone: ZoneId, is24h: Boolean, goal: Int?, nextLabel: String?): WidgetView {
        val bars = WeekBars.week(log, now, zone)
        return WidgetView(
            streak = Streak.label(Streak.days(log, now, zone)),
            today = "${Progress.focusedTodayMinutes(log, now, zone)} min today",
            best = best(bestStreak(log, zone)),
            week = ProgressModel.weekLine(Progress.completedThisWeek(log, now, zone), goal),
            weekFocused = focused(WeekTotal.of(bars)),
            next = nextLabel?.let { "Next: $it" },
            last = log.maxByOrNull { it.endedAt }?.let { "Last: ${last(it, zone, is24h, now)}" },
            bars = bars,
        )
    }

    /** The longest run of days in a row with a completed session. */
    fun bestStreak(log: List<SessionEntry>, zone: ZoneId): Int {
        val days = log.filter { !it.scheduled && it.status == Status.COMPLETED }
            .map { Instant.ofEpochMilli(it.endedAt).atZone(zone).toLocalDate() }
            .toSortedSet()
        var best = 0
        var run = 0
        var prev: java.time.LocalDate? = null
        for (d in days) {
            run = if (prev != null && prev.plusDays(1) == d) run + 1 else 1
            best = maxOf(best, run)
            prev = d
        }
        return best
    }

    fun best(days: Int): String = when (days) {
        0 -> "Best: none yet"
        1 -> "Best: 1 day"
        else -> "Best: $days days"
    }

    /** "1 h 35 min focused this week", "2 h focused this week", "35 min focused this week". */
    fun focused(minutes: Long): String {
        val h = minutes / 60
        val m = minutes % 60
        val amount = when {
            h == 0L -> "$m min"
            m == 0L -> "$h h"
            else -> "$h h $m min"
        }
        return "$amount focused this week"
    }

    /**
     * "9:47 am · 25 min · Done": when it started, how long it was set for, how it ended. A session from another day
     * says which: "Thu 9:47 am · 25 min · Done".
     */
    fun last(e: SessionEntry, zone: ZoneId, is24h: Boolean, now: Long): String {
        val start = e.startedAt ?: (e.endedAt - e.lengthMs)
        val day = Instant.ofEpochMilli(start).atZone(zone)
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val prefix = if (day.toLocalDate() == today) "" else "${ScheduleMath.dayName(day.dayOfWeek).replaceFirstChar { it.uppercaseChar() }} "
        val word = when (e.status) {
            Status.COMPLETED -> "Done"
            Status.BAILED_OUT -> "Took a break"
            else -> "Ended early"
        }
        return "$prefix${SessionText.clock(start, zone, is24h)}${if (e.lengthMs > 0) " · ${wholeMinutes(e.lengthMs)} min" else ""} · $word"
    }

    /** "YouTube +2": the first blocked app and how many more. */
    fun blocked(labels: List<String>): String = when (labels.size) {
        0 -> "Nothing blocked"
        1 -> labels[0]
        else -> "${labels[0]} +${labels.size - 1}"
    }

    /** Session mode. While the bail-out fuse burns the title says so; the countdown then runs to the fuse's end. */
    /** [from]: a followed session's source ("pc"/"phone"), so the title reads "Locked in from your PC". */
    fun session(labels: List<String>, endsAtClock: String, fuse: Boolean, from: String? = null, fuseShared: Boolean = false): WidgetSessionView = WidgetSessionView(
        title = if (fuse) "Taking a break" else SessionText.lockedIn(from),
        blocked = blocked(labels),
        endsAt = when {
            // A break on the account can't be undone, so nothing offers it.
            fuse && fuseShared -> "Ends on all your devices"
            fuse -> "Open Lock-In to keep going"
            else -> "Until $endsAtClock"
        },
    )
}
