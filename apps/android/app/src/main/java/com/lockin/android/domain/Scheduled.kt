package com.lockin.android.domain

import java.time.Instant
import java.time.ZoneId

/**
 * Sessions a schedule started (SYNC_SPEC 2). They lock every device and stay in history, but they aren't focus time:
 * no weekly minutes, no goal, no streak, no Pack. What they get is their own line, [lines].
 */
object Scheduled {
    /** How far a session may be from a schedule's clock and still be that schedule's: alarms run late, minutes are whole. */
    private const val NEAR_MS = 3 * 60_000L

    /**
     * [e] with its kind filled in, for a session from before the kind was kept: scheduled when it ran as one of
     * [schedules] does, else manual. Only this kind of phone has schedules, so a laptop's or a followed one is manual.
     */
    fun stamp(e: SessionEntry, schedules: List<Schedule>, zone: ZoneId): SessionEntry {
        if (e.kind != null) return e
        val ours = !e.follower && (e.device == null || e.device == AccountLog.PHONE)
        val s = if (ours) fit(e, schedules, zone) else null
        return if (s == null) e.copy(kind = "manual") else e.copy(kind = SessionEntry.SCHEDULED, schedule = ScheduleNames.code(s.id))
    }

    private fun fit(e: SessionEntry, schedules: List<Schedule>, zone: ZoneId): Schedule? {
        // A break read from the account has no start: nothing to go by.
        val start = e.startedAt ?: return null
        // A sleeping phone can notice the end long after it: the planned end, then, and the length from the record.
        val end = if (e.lengthMs > 0) minOf(e.endedAt, start + e.lengthMs) else e.endedAt
        val day = Instant.ofEpochMilli(start).atZone(zone).toLocalDate()
        return schedules.firstOrNull { s ->
            listOf(day.minusDays(1), day).any { d ->
                if (d.dayOfWeek.value !in s.days) return@any false
                val occ = ScheduleMath.occurrence(s, d, zone)
                if (start < occ.startMs - NEAR_MS || start >= occ.endMs) return@any false
                // As long as the schedule: a record's start is worked out from that late end, so it is late too.
                val whole = end - start in (occ.endMs - occ.startMs - NEAR_MS)..(occ.endMs - occ.startMs + NEAR_MS)
                // Else on time, or late (the phone was off) and run to its end: never with under 5 minutes left.
                whole || end <= occ.endMs + NEAR_MS && (start <= occ.startMs + NEAR_MS || end >= occ.endMs - NEAR_MS && end - start >= ScheduleMath.MIN_LATE_MS - 60_000L)
            }
        }
    }

    /**
     * "Night lock kept: 6 of 7 nights", a line for each kind of schedule that ran in [entries]. Kept: not ended early
     * with a break. Out of the ones that started, so a night the phone was off isn't a broken one.
     */
    fun lines(entries: List<SessionEntry>): List<String> = entries.filter { it.scheduled }
        .groupBy { it.schedule ?: ScheduleNames.OWN }.toSortedMap(compareBy { ScheduleNames.CODES.indexOf(it) }).map { (code, ran) ->
            val unit = when (code) { "night" -> "night"; ScheduleNames.OWN -> "time"; else -> "day" }
            val kept = ran.count { it.status != Status.BAILED_OUT }
            "${ScheduleNames.name(code)} kept: $kept of ${ran.size} $unit${if (ran.size == 1) "" else "s"}"
        }

    /** [lines] for the week so far. */
    fun thisWeek(entries: List<SessionEntry>, now: Long, zone: ZoneId): List<String> =
        lines(entries.filter { it.endedAt in Progress.weekStart(now, zone)..now })
}
