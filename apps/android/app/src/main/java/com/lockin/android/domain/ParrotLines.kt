package com.lockin.android.domain

import java.time.Duration
import java.time.ZonedDateTime

/** What L.White says on Home when the app opens (docs/spec/PARROT.md, "He says one line"). */
object ParrotLines {
    /** A schedule this close is worth saying. */
    const val SOON_HOURS = 12L
    /** "A quick 25 first?" only with room for it before the schedule starts. */
    private const val QUICK_MIN = 30L

    const val QUICK = "A quick 25 first?"
    /** In turn, one each time the app opens. */
    val FRIENDLY = listOf("Ready when you are.", "Good to see you.", "One short session?", "I'll keep watch.")

    /**
     * The first that fits: [friend] (one who just locked in, Pack.justLockedIn: it's only true for half an hour), [ask]
     * (Pack.ask: once a week at most; after the schedule it would never get a turn), the next schedule within 12 hours, the
     * sessions left to the weekly goal, else a short friendly one. [schedules] and [goal] are empty on the free version, where
     * neither runs.
     */
    fun pick(now: ZonedDateTime, schedules: List<Schedule>, is24h: Boolean, weekDone: Int, goal: Int?, opens: Int, friend: String? = null, ask: String? = null): String =
        friend ?: ask ?: schedule(now, schedules, is24h) ?: goal(weekDone, goal) ?: FRIENDLY[Math.floorMod(opens, FRIENDLY.size)]

    /** "Night lock at 11:30. A quick 25 first?" No am or pm: it's the next time the clock says so. */
    fun schedule(now: ZonedDateTime, schedules: List<Schedule>, is24h: Boolean): String? {
        val next = ScheduleMath.next(schedules, now) ?: return null
        val away = Duration.between(now, next.start)
        if (away > Duration.ofHours(SOON_HOURS)) return null
        val clock = ScheduleMath.clock(next.start.hour * 60 + next.start.minute, is24h).substringBefore(' ')
        val line = "${ScheduleNames.of(next.scheduleId)} at $clock."
        return if (away >= Duration.ofMinutes(QUICK_MIN)) "$line $QUICK" else line
    }

    fun goal(weekDone: Int, goal: Int?): String? = when (val left = (goal ?: 0) - weekDone) {
        in Int.MIN_VALUE..0 -> null
        1 -> "1 session to your goal!"
        else -> "$left sessions to your goal!"
    }
}

/** What a schedule is called: first run's by their place in the plan, anyone's own plainly. */
object ScheduleNames {
    const val OWN = "own"
    /** What a history record says started it (SYNC_SPEC 1), in the order they are listed. */
    val CODES = listOf("night", "morning", "focus", "me", OWN)

    fun code(id: String): String = id.removePrefix(V2Plan.PREFIX).takeIf { id.startsWith(V2Plan.PREFIX) && it in CODES } ?: OWN

    fun of(id: String): String = name(code(id))

    fun name(code: String?): String = when (code) {
        "night" -> "Night lock"
        "morning" -> "Morning lock"
        "focus" -> OnboardingV2Copy.AUTO_FOCUS
        "me" -> OnboardingV2Copy.AUTO_ME
        else -> "Your schedule"
    }
}
