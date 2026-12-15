package com.lockin.android.domain

import java.time.Instant
import java.time.ZoneId

/** Finish A: what a completed session's finish screen says, past the minutes. All local. */
object FinishA {
    const val SAME_TIME = "Same time tomorrow?"
    const val WEEKDAYS = "weekdays"
    const val EVERY_DAY = "Every day"
    const val BACKUP = "Back up your sessions"
    const val SIGN_IN = "Sign in"

    /** All focused (counted) minutes on this phone, without what schedules ran. */
    fun totalMinutes(log: List<SessionEntry>): Long = log.filter { !it.scheduled }.sumOf { it.countedMin }

    /** "25 min" under an hour; "1 h 0 m", "3 h 20 m" from one. */
    fun backTime(minutes: Long): String {
        val m = minutes.coerceAtLeast(0)
        return if (m < 60) "$m min" else "${m / 60} h ${m % 60} m"
    }
}

/** "Same time tomorrow?": a schedule at the finished session's start time and length. */
object SameTime {
    val WEEKDAYS = (1..5).toSet()
    val EVERY_DAY = (1..7).toSet()

    /** Start minute of the day and length in minutes, or null when the session can't be repeated as a schedule. */
    data class Slot(val startMin: Int, val lengthMin: Int) {
        val endMin: Int get() = (startMin + lengthMin) % (24 * 60)
    }

    fun slot(entry: SessionEntry, zone: ZoneId): Slot? {
        if (entry.status != Status.COMPLETED || entry.follower) return null
        val started = entry.startedAt ?: return null
        val length = wholeMinutes(entry.lengthMs).toInt()
        if (length <= 0 || length >= 24 * 60) return null
        val t = Instant.ofEpochMilli(started).atZone(zone)
        return Slot(t.hour * 60 + t.minute, length)
    }

    fun schedule(slot: Slot, days: Set<Int>, id: String): Schedule = Schedule(id, days, slot.startMin, slot.endMin)

    /** Already there: a schedule with the same start and end (switched off or not), so don't offer another. */
    fun exists(schedules: List<Schedule>, slot: Slot): Boolean =
        schedules.any { it.startMin == slot.startMin && it.endMin == slot.endMin }

    /** "every weekday at 9:40, 25 min". */
    fun detail(slot: Slot, is24h: Boolean): String = "at ${ScheduleMath.clock(slot.startMin, is24h)} for ${slot.lengthMin} min"
}

/** "Go home" taps on the session's block screen. */
object Reaches {
    fun add(count: Int?): Int = (count ?: 0).coerceAtLeast(0) + 1
}
