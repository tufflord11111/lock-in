package com.lockin.android.domain

import java.time.Instant
import java.time.ZoneId

/**
 * Lock-In without a plan (billing on, not entitled): 1 session a day up to 25 min, up to 3 blocked apps, no schedules,
 * no laptop sync, no weekly progress. Nothing the user made is deleted: what's over the limit is paused and comes back
 * with a plan. Pure: whether someone is on the free version is Billing's to say.
 */
object FreeMode {
    const val MINUTES = 25
    const val APPS = 3

    fun lengthOk(minutes: Int): Boolean = minutes <= MINUTES

    /** The length a free session gets for a stored choice of [minutes]. */
    fun minutes(minutes: Int): Int = minOf(minutes, MINUTES)

    /** What a free session blocks, from the whole list in the order the screens show it (AppOrder). */
    fun <T> active(ordered: List<T>): List<T> = ordered.take(APPS)

    /** Room for one more app on a list of [blocked]. */
    fun canAdd(blocked: Int): Boolean = blocked < APPS

    data class Length(val durationMs: Long, val shownMs: Long)

    /** A session's real and shown length (they differ only in demo mode), cut to 25 shown minutes. */
    fun cap(durationMs: Long, shownMs: Long): Length {
        val max = MINUTES * 60_000L
        return if (shownMs <= max) Length(durationMs, shownMs) else Length(durationMs * max / shownMs, max)
    }

    /**
     * Today's one session is used: one was started here today, or runs now ([runningSince]), whatever became of it. Not
     * counted: another device's session this phone followed, and one the phone itself closed (not the user).
     */
    fun usedToday(log: List<SessionEntry>, runningSince: Long?, now: Long, zone: ZoneId): Boolean {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        fun isToday(at: Long) = Instant.ofEpochMilli(at).atZone(zone).toLocalDate() == today
        if (runningSince != null && isToday(runningSince)) return true
        return log.any { isToday(it.startedAt ?: it.endedAt) && !it.follower && !it.phoneClosedIt }
    }
}

/** The free version's words. Only a tapped Pro feature opens the sheet. */
object FreeCopy {
    const val PAUSED = "Paused — Pro"
    const val PRO = "Pro"

    /** The first session, after the X. */
    const val FREE_LINE = "Free: 1 session a day, up to 25 min and 3 apps."
    const val SCHEDULES_LINE = "Your schedules are kept, paused until you have Pro."
    const val WEEK_ROW = "Your week, day by day"

    const val SEE_PLANS = "See plans"
    const val NOT_NOW = "Not now"

    const val SESSION_TITLE = "That's today's free session"
    const val SESSION_BODY = "Your next one is tomorrow. With Pro you can start as many as you like."
    const val LENGTH_TITLE = "Longer sessions are Pro"
    const val LENGTH_BODY = "Free sessions run up to 25 min."
    const val APPS_TITLE = "More apps are Pro"
    const val APPS_BODY = "Free sessions block up to 3 apps. Take one off the list to swap it."
    const val SCHEDULES_TITLE = "Schedules are Pro"
    const val SCHEDULES_BODY = "With Pro, Lock-In turns on by itself at the times you set. Any you made are kept."
    const val LIMITS_TITLE = "Daily limits are Pro"
    const val LIMITS_BODY = "Any you set are kept, and work again with Pro."
    const val LAPTOP_TITLE = "Laptop sync is Pro"
    const val LAPTOP_BODY = "With Pro, your phone and laptop lock together when they're online."
    const val WEEK_TITLE = "Weekly progress is Pro"
    const val WEEK_BODY = "See your minutes day by day and set a weekly goal. Your sessions are kept."

    /** Under the blocked apps when there are more than the free version blocks; null: nothing is paused. */
    fun appsNote(total: Int, active: List<String>): String? =
        if (total <= FreeMode.APPS) null else "Free sessions block ${active.joinToString(", ")}. The other ${total - FreeMode.APPS}: ${PAUSED.replaceFirstChar { it.lowercase() }}."
}

/** The Pro features a free user can tap, and what the upgrade sheet says for each. */
enum class ProFeature(val title: String, val body: String) {
    Session(FreeCopy.SESSION_TITLE, FreeCopy.SESSION_BODY),
    Length(FreeCopy.LENGTH_TITLE, FreeCopy.LENGTH_BODY),
    Apps(FreeCopy.APPS_TITLE, FreeCopy.APPS_BODY),
    Schedules(FreeCopy.SCHEDULES_TITLE, FreeCopy.SCHEDULES_BODY),
    Limits(FreeCopy.LIMITS_TITLE, FreeCopy.LIMITS_BODY),
    Laptop(FreeCopy.LAPTOP_TITLE, FreeCopy.LAPTOP_BODY),
    Week(FreeCopy.WEEK_TITLE, FreeCopy.WEEK_BODY),
}
