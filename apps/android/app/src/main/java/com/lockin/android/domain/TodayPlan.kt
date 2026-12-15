package com.lockin.android.domain

import java.time.ZonedDateTime

object TodayCopy {
    const val TITLE = "Today"
    const val NONE = "Nothing planned today."
    const val NEW = "+ New schedule"
    const val EARLIER = "Earlier"
    const val NOW = "Now"
    const val NEXT = "Next"

    /** Last night's schedule, which ends this morning: "Until 7:00 am". */
    fun until(clock: String) = "Until $clock"
}

/**
 * The Plan tab's "Today": this phone's schedules that are on and fall on today, in order, with last night's if it runs
 * into this morning. Sessions planned on the laptop aren't here: they stay in the laptop's app and don't sync.
 */
object TodayPlan {
    /** [label]: Earlier, Now or, for the first one still to come, Next. Later ones have none. */
    data class Row(val id: String, val time: String, val name: String, val label: String?)

    fun rows(schedules: List<Schedule>, now: ZonedDateTime, is24h: Boolean): List<Row> {
        val today = now.toLocalDate()
        val midnight = today.atStartOfDay(now.zone)
        val all = schedules.filter { it.enabled }.flatMap { s ->
            listOf(today.minusDays(1), today).filter { it.dayOfWeek.value in s.days }.map { s to ScheduleMath.occurrence(s, it, now.zone) }
        }.filter { (_, o) -> o.end.isAfter(o.start) && o.end.isAfter(midnight) }.sortedBy { (_, o) -> o.startMs }
        val next = all.firstOrNull { (_, o) -> o.start.isAfter(now) }
        return all.map { pair ->
            val (s, o) = pair
            Row(
                s.id,
                if (o.start.isBefore(midnight)) TodayCopy.until(ScheduleMath.clock(s.endMin, is24h)) else ScheduleMath.range(s.startMin, s.endMin, is24h),
                ScheduleNames.of(s.id),
                when {
                    !o.end.isAfter(now) -> TodayCopy.EARLIER
                    !o.start.isAfter(now) -> TodayCopy.NOW
                    pair === next -> TodayCopy.NEXT
                    else -> null
                },
            )
        }
    }
}
