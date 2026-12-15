package com.lockin.android.domain

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * A repeating session: on [days] (ISO 1 = Monday … 7 = Sunday) from [startMin] to [endMin], minutes after local
 * midnight. An end at or before the start runs past midnight into the next day.
 */
@Serializable
data class Schedule(val id: String, val days: Set<Int>, val startMin: Int, val endMin: Int, val enabled: Boolean = true) {
    val overnight: Boolean get() = endMin <= startMin
}

data class Occurrence(val scheduleId: String, val start: ZonedDateTime, val end: ZonedDateTime) {
    val startMs: Long get() = start.toInstant().toEpochMilli()
    val endMs: Long get() = end.toInstant().toEpochMilli()
}

object ScheduleMath {
    /** A late start (the phone was off at the start, say) only if this much is left. */
    const val MIN_LATE_MS = 5 * 60_000L

    /**
     * [minuteOfDay] on [date] as a moment. In a DST gap (the clock skips 2:00–3:00) it moves to the first valid
     * minute, 3:00; in a repeated hour (1:00–2:00 twice) the first one counts.
     */
    fun resolve(date: LocalDate, minuteOfDay: Int, zone: ZoneId): ZonedDateTime {
        val local = date.atStartOfDay().plusMinutes(minuteOfDay.toLong())
        val transition = zone.rules.getTransition(local)
        if (transition != null && transition.isGap) return transition.instant.atZone(zone)
        return ZonedDateTime.ofLocal(local, zone, null)
    }

    fun occurrence(s: Schedule, date: LocalDate, zone: ZoneId): Occurrence {
        val start = resolve(date, s.startMin, zone)
        val end = resolve(if (s.overnight) date.plusDays(1) else date, s.endMin, zone)
        return Occurrence(s.id, start, end)
    }

    private fun around(schedules: List<Schedule>, now: ZonedDateTime, back: Long, ahead: Long): List<Occurrence> {
        val today = now.toLocalDate()
        return (-back..ahead).flatMap { d ->
            val date = today.plusDays(d)
            schedules.filter { it.enabled && date.dayOfWeek.value in it.days }.map { occurrence(it, date, now.zone) }
        }.filter { it.end.isAfter(it.start) }
    }

    /** The next start strictly after [now], within a week. */
    fun next(schedules: List<Schedule>, now: ZonedDateTime): Occurrence? =
        around(schedules, now, 1, 8).filter { it.start.isAfter(now) }.minByOrNull { it.start.toInstant() }

    /** A scheduled session that should be running at [now], if any. */
    fun current(schedules: List<Schedule>, now: ZonedDateTime): Occurrence? =
        around(schedules, now, 2, 0).filter { !it.start.isAfter(now) && it.end.isAfter(now) }.minByOrNull { it.end.toInstant() }

    /** How long a session started now for [occ] should run, or null if less than [MIN_LATE_MS] is left. */
    fun runMs(occ: Occurrence, nowMs: Long): Long? = (occ.endMs - nowMs).takeIf { it >= MIN_LATE_MS }

    private val DAY_NAMES = listOf("mon", "tue", "wed", "thu", "fri", "sat", "sun")

    fun dayName(day: DayOfWeek) = DAY_NAMES[day.value - 1]

    fun clock(minuteOfDay: Int, is24h: Boolean): String {
        val h = minuteOfDay / 60 % 24
        val m = minuteOfDay % 60
        return if (is24h) "%d:%02d".format(h, m) else "%d:%02d %s".format(if (h % 12 == 0) 12 else h % 12, m, if (h < 12) "am" else "pm")
    }

    /**
     * A schedule's time on one line: "9–10 am", "9:30–11 am", "11 am–1 pm" (12-hour: the minutes only when not :00,
     * am/pm once when both ends share it); "9:00–10:00" with a 24-hour clock. Non-breaking spaces, so it never wraps.
     */
    fun range(startMin: Int, endMin: Int, is24h: Boolean): String {
        if (is24h) return "${clock(startMin, true)}–${clock(endMin, true)}"
        fun part(minuteOfDay: Int): Pair<String, String> {
            val h = minuteOfDay / 60 % 24
            val m = minuteOfDay % 60
            val h12 = if (h % 12 == 0) 12 else h % 12
            return (if (m == 0) "$h12" else "%d:%02d".format(h12, m)) to (if (h < 12) "am" else "pm")
        }
        val (a, ap) = part(startMin)
        val (b, bp) = part(endMin)
        val nb = '\u00A0'
        return if (ap == bp) "$a–$b$nb$bp" else "$a$nb$ap–$b$nb$bp"
    }

    /** "mon 9:00" (today and tomorrow by name too, so it's never ambiguous). */
    fun nextLabel(occ: Occurrence, is24h: Boolean): String =
        "${dayName(occ.start.dayOfWeek)} ${clock(occ.start.hour * 60 + occ.start.minute, is24h)}"

    /** "mon–fri" style days for the list. */
    fun daysLabel(days: Set<Int>): String = when (days) {
        (1..7).toSet() -> "Every day"
        (1..5).toSet() -> "weekdays"
        setOf(6, 7) -> "weekends"
        else -> days.sorted().joinToString(" ") { DAY_NAMES[it - 1] }
    }

    fun readyLine(occ: Occurrence, is24h: Boolean) = "Your ${clock(occ.start.hour * 60 + occ.start.minute, is24h)} session is ready — tap to start"

    fun encode(list: List<Schedule>): String = GuardJson.encodeToString(list)
    fun decode(text: String?): List<Schedule> = text?.let { runCatching { GuardJson.decodeFromString<List<Schedule>>(it) }.getOrNull() } ?: emptyList()

    fun at(ms: Long, zone: ZoneId): ZonedDateTime = Instant.ofEpochMilli(ms).atZone(zone)
}
