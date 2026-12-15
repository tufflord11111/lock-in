package com.lockin.android.domain

import java.net.URLDecoder
import java.net.URLEncoder
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Desktop's statuses (Phase 0 decision 1). [SessionEntry.reason] says why. */
object Status {
    const val COMPLETED = "completed"
    const val ABORTED = "aborted"
    const val BAILED_OUT = "bailed-out"
}

// The engine's reasons (GapRules), as plain strings so this file stays free of Android and the engine.
private const val R_COMPLETE = "complete"
private const val R_BAILED = "bailed-out"
private const val R_KILLED = "killed"
private const val R_RESTRICTED = "restricted"
private const val R_NO_RESTART = "reboot-no-restart"
private const val R_ENDED = "reboot-ended"
private const val R_SUSPECT = "reboot-clock-suspect"
private const val R_PERMISSION = "permission-removed"

/**
 * A session's or schedule's length in minutes, to the nearest one: a schedule fires a few seconds late, so a 10-minute
 * one runs 9:57 and is still 10 min. Under a full minute is 0, as ever. One rule for every screen, total and
 * record (SYNC_SPEC 1).
 */
fun wholeMinutes(ms: Long): Long = if (ms < 60_000) 0 else (ms + 30_000) / 60_000

/**
 * One finished session, as the history keeps it. Times are wall clock (for display and days); [creditedMs] is what
 * counts. [shows] is how often the block screen came up; [topApp] is the package that brought it up most.
 */
data class SessionEntry(
    val id: String,
    val endedAt: Long,
    val startedAt: Long?,
    val lengthMs: Long,
    val creditedMs: Long,
    val reason: String,
    val userStop: Boolean = false,
    val shows: Int = 0,
    val topApp: String? = null,
    val topAppShows: Int = 0,
    /** How many apps were on the blocklist. Local only, like [shows]: never uploaded. */
    val blocked: Int = 0,
    /** Another device's session, followed here. Its history is that device's to write, so this one stays local. */
    val follower: Boolean = false,
    /** The cross-device session id (sessionState.id), when the session was shared. */
    val sharedId: String? = null,
    /** "Go home" taps on the block screen during the session. Local only, like [shows]. */
    val resisted: Int = 0,
    /** "Keep going" put out a bail-out fuse in this session. */
    val cameBack: Boolean = false,
    /** "manual" or "scheduled"; null for a session from before this was kept. */
    val kind: String? = null,
    /** The platform it ran on, for a record read from the account (AccountLog); null: this phone's own log. */
    val device: String? = null,
    /** Which schedule started it (ScheduleNames.code), for its own line. */
    val schedule: String? = null,
) {
    /** A schedule started it: in history, but never focus time (Scheduled). */
    val scheduled: Boolean get() = kind == SCHEDULED

    val status: String
        get() = when (reason) {
            R_COMPLETE -> Status.COMPLETED
            R_BAILED -> Status.BAILED_OUT
            else -> Status.ABORTED
        }

    /** The phone closed Lock-In mid-session, not the user. */
    val phoneClosedIt: Boolean get() = !userStop && (reason == R_KILLED || reason == R_RESTRICTED)

    /** Bailed-out sessions earn nothing, whatever ran. */
    val countedMs: Long get() = if (status == Status.BAILED_OUT) 0 else creditedMs

    /** [countedMs] as shown, added up and uploaded: whole minutes per session, so rows, bars and totals always agree. */
    val countedMin: Long get() = wholeMinutes(countedMs)

    fun encode(): String = listOfNotNull(
        "v" to "1",
        "id" to id,
        "endedAt" to endedAt.toString(),
        startedAt?.let { "startedAt" to it.toString() },
        "lengthMs" to lengthMs.toString(),
        "creditedMs" to creditedMs.toString(),
        "reason" to reason,
        "userStop" to userStop.toString(),
        "shows" to shows.toString(),
        topApp?.let { "topApp" to it },
        "topAppShows" to topAppShows.toString(),
        "blocked" to blocked.toString(),
        if (follower) "follower" to "true" else null,
        sharedId?.let { "sharedId" to it },
        if (resisted > 0) "resisted" to resisted.toString() else null,
        if (cameBack) "came_back" to "1" else null,
        kind?.let { "kind" to it },
        device?.let { "device" to it },
        schedule?.let { "schedule" to it },
    ).joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v, "UTF-8")}" }

    companion object {
        /** [reason] of an account record that neither finished nor was a break: it doesn't say why. */
        const val ELSEWHERE = "elsewhere"
        const val SCHEDULED = "scheduled"

        fun idFor(endedAt: Long) = "android-$endedAt"

        fun decode(text: String): SessionEntry? {
            val m = text.split('&').mapNotNull {
                val i = it.indexOf('=')
                if (i <= 0) null else it.substring(0, i) to URLDecoder.decode(it.substring(i + 1), "UTF-8")
            }.toMap()
            if (m["v"] != "1") return null
            return SessionEntry(
                id = m["id"] ?: return null,
                endedAt = m["endedAt"]?.toLongOrNull() ?: return null,
                startedAt = m["startedAt"]?.toLongOrNull(),
                lengthMs = m["lengthMs"]?.toLongOrNull() ?: 0,
                creditedMs = m["creditedMs"]?.toLongOrNull() ?: 0,
                reason = m["reason"] ?: return null,
                userStop = m["userStop"] == "true",
                shows = m["shows"]?.toIntOrNull() ?: 0,
                topApp = m["topApp"],
                topAppShows = m["topAppShows"]?.toIntOrNull() ?: 0,
                blocked = m["blocked"]?.toIntOrNull() ?: 0,
                follower = m["follower"] == "true",
                sharedId = m["sharedId"],
                resisted = m["resisted"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
                cameBack = m["came_back"] == "1",
                kind = m["kind"],
                device = m["device"],
                schedule = m["schedule"],
            )
        }
    }
}

/** How often the block screen came up per app this session: "pkg=n,pkg=n". */
object ShowCounts {
    fun decode(text: String?): Map<String, Int> = text.orEmpty().split(',').mapNotNull {
        val i = it.lastIndexOf('=')
        if (i <= 0) null else it.substring(0, i) to (it.substring(i + 1).toIntOrNull() ?: return@mapNotNull null)
    }.toMap()

    fun encode(counts: Map<String, Int>): String = counts.entries.joinToString(",") { "${it.key}=${it.value}" }

    fun add(text: String?, pkg: String): String {
        val m = decode(text).toMutableMap()
        m[pkg] = (m[pkg] ?: 0) + 1
        return encode(m)
    }

    /** The app that tried most, ties to the name first alphabetically so it doesn't flicker. */
    fun top(counts: Map<String, Int>): Pair<String, Int>? =
        counts.entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }).firstOrNull()?.toPair()
}

/** The spike's pipe records, moved into the log once. Uncredited gaps weren't sessions and are dropped. */
object LogMigration {
    /** ENDED: "endedAt|creditedMs|uncreditedMs|reason". BROKEN: "detectedAt|gapMs|reason|detail" (credit unknown: 0). */
    fun migrate(ended: Set<String>, broken: Set<String>): List<SessionEntry> {
        val fromEnded = ended.mapNotNull { r ->
            val p = r.split('|')
            if (p.size < 4) return@mapNotNull null
            val at = p[0].toLongOrNull() ?: return@mapNotNull null
            val credited = p[1].toLongOrNull() ?: 0
            val uncredited = p[2].toLongOrNull() ?: 0
            SessionEntry(SessionEntry.idFor(at), at, null, credited + uncredited, if (p[3] == R_BAILED) 0 else credited, p[3])
        }
        val fromBroken = broken.mapNotNull { r ->
            val p = r.split('|', limit = 4)
            if (p.size < 3) return@mapNotNull null
            val at = p[0].toLongOrNull() ?: return@mapNotNull null
            SessionEntry(SessionEntry.idFor(at), at, null, 0, 0, p[2], userStop = p.getOrNull(3)?.startsWith("exit ") == true)
        }
        return (fromEnded + fromBroken).distinctBy { it.id }
    }
}

/** A history card: badge, time, title, detail. Plain words only, never raw values. */
data class HistoryCard(val badge: String, val time: String, val title: String, val detail: String, val status: String)

data class HistoryDay(val label: String, val cards: List<HistoryCard>)

object HistoryModel {

    fun card(e: SessionEntry, zone: ZoneId, is24h: Boolean): HistoryCard {
        val time = SessionText.clock(e.startedAt ?: e.endedAt, zone, is24h)
        val len = wholeMinutes(e.lengthMs)
        val counted = e.countedMin
        val partial = if (len > 0) "$counted of $len min counted · the rest doesn't" else "$counted min counted · the rest doesn't"
        val (badge, title, detail) = when (e.reason) {
            R_COMPLETE -> Triple("done", "$len min, start to finish", "$counted min counted")
            R_BAILED -> Triple("Took a break", if (len > 0) "$len min session" else "session", "Not counted")
            R_KILLED -> Triple("broken", if (e.userStop) "Lock-In was force-stopped" else "Your phone stopped Lock-In", partial)
            R_RESTRICTED -> Triple("broken", "Your phone's battery settings stopped Lock-In", partial)
            R_NO_RESTART -> Triple("broken", "Your phone restarted and Lock-In couldn't start again", partial)
            R_ENDED -> Triple("Ended early", "Your phone restarted and was off past the end", partial)
            R_SUSPECT -> Triple("unconfirmed", "Restarted with the clock set by hand", partial)
            R_PERMISSION -> Triple("broken", "A permission was turned off", partial)
            SessionEntry.ELSEWHERE -> Triple("Ended early", "The session stopped early", "$counted min counted")
            else -> Triple("broken", "The session stopped early", partial)
        }
        return HistoryCard(badge, time, title, detail, e.status)
    }

    /** Newest first, grouped by local day: "Today", "Yesterday", then "Monday 9 November". */
    fun days(entries: List<SessionEntry>, now: Long, zone: ZoneId, is24h: Boolean): List<HistoryDay> {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return entries.sortedByDescending { it.endedAt }
            .groupBy { Instant.ofEpochMilli(it.endedAt).atZone(zone).toLocalDate() }
            .map { (day, list) -> HistoryDay(dayLabel(day, today), list.map { card(it, zone, is24h) }) }
    }

    fun dayLabel(day: LocalDate, today: LocalDate): String = when (day) {
        today -> "Today"
        today.minusDays(1) -> "Yesterday"
        else -> DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.US).format(day)
    }

    /** "1 h 5 min counted · 3 sessions" for this week (Monday start, local). */
    fun header(entries: List<SessionEntry>, now: Long, zone: ZoneId): String {
        val week = Progress.thisWeek(entries, now, zone)
        val total = week.sumOf { it.countedMin }
        val time = if (total >= 60) "${total / 60} h ${total % 60} min" else "$total min"
        val n = week.size
        return "$time counted · $n ${if (n == 1) "session" else "sessions"}"
    }
}

/** Screen 9 and the done screen after every completed session. */
object DoneCopy {
    fun title(lengthMs: Long): String {
        val m = wholeMinutes(lengthMs)
        return if (m == 1L) "1 minute. Done." else "$m minutes. Done."
    }

    fun tries(n: Int): String = when (n) {
        1 -> "once"
        2 -> "twice"
        else -> "$n times"
    }

    /**
     * "1 of 5 this week · YouTube tried you twice and lost". One app tried: it's named. Two or more different apps:
     * "your blocked apps tried you N times and lost". The block screen never came up: no clause.
     */
    fun line(weekDone: Int, goal: Int?, appLabel: String?, shows: Int, severalApps: Boolean): String {
        val week = FinishCopy.week(weekDone, goal)
        val who = when {
            shows < 1 -> return week
            severalApps -> "your blocked apps"
            appLabel != null -> appLabel
            else -> return week
        }
        return "$week · $who tried you ${tries(shows)} and lost"
    }

    /** More than one different app brought the block screen up. */
    fun severalApps(e: SessionEntry): Boolean = e.shows > e.topAppShows

    /** The "back up your sessions" card shows only after the very first completed session. */
    fun showBackupCard(entries: List<SessionEntry>): Boolean = entries.count { it.status == Status.COMPLETED } == 1
}

/** One compact row on the You page: "10:19 am · 25 min · Done", plus why, for a session that broke. */
data class ProgressRow(val line: String, val word: String, val note: String?, val status: String)

data class ProgressDay(val label: String, val rows: List<ProgressRow>)

object ProgressModel {
    fun row(e: SessionEntry, zone: ZoneId, is24h: Boolean): ProgressRow {
        val card = HistoryModel.card(e, zone, is24h)
        val len = wholeMinutes(e.lengthMs)
        val counted = e.countedMin
        val word = card.badge.replaceFirstChar { it.uppercaseChar() }
        val minutes = when (e.reason) {
            // A break read from the account says no length.
            R_COMPLETE, R_BAILED -> if (len > 0) "$len min" else null
            SessionEntry.ELSEWHERE -> "$counted min"
            else -> if (len > 0) "$counted of $len min" else "$counted min"
        }
        // Done and bailed out speak for themselves; anything else says what stopped it.
        val note = when {
            // Why its minutes aren't in the week above.
            e.scheduled -> ScheduleNames.name(e.schedule)
            e.device == "windows" || e.device == "web" -> YouCopy.ON_LAPTOP
            e.reason == R_COMPLETE || e.reason == R_BAILED -> null
            else -> card.title
        }
        return ProgressRow(listOfNotNull(card.time, minutes, word).joinToString(" · "), word, note, e.status)
    }

    /** Newest first, by local day: "Today", "Yesterday", then "Monday 9 november". */
    /** "Today", "Yesterday", or "Saturday 5 December": sentence case keeps the month capitalised. */
    fun dayLabel(day: LocalDate, today: LocalDate): String = when (day) {
        today -> "Today"
        today.minusDays(1) -> "Yesterday"
        else -> DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.US).format(day)
    }

    fun days(entries: List<SessionEntry>, now: Long, zone: ZoneId, is24h: Boolean): List<ProgressDay> {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return entries.sortedByDescending { it.endedAt }
            .groupBy { Instant.ofEpochMilli(it.endedAt).atZone(zone).toLocalDate() }
            .map { (day, list) -> ProgressDay(dayLabel(day, today), list.map { row(it, zone, is24h) }) }
    }

    /** "3 of 5 sessions" (or "3 sessions" with no goal); past the goal, "6 sessions · goal met ✓", never "6 of 5". */
    fun goal(weekDone: Int, goal: Int?): String = when {
        WeekGoal.met(weekDone, goal) -> "$weekDone sessions · ${WeekGoal.MET}"
        goal != null -> "$weekDone of $goal sessions"
        weekDone == 1 -> "1 session"
        else -> "$weekDone sessions"
    }

    /** The one line with no "This week" label beside it: Focus and the widget. */
    fun weekLine(weekDone: Int, goal: Int?): String =
        if (WeekGoal.met(weekDone, goal)) WeekGoal.metLine(weekDone) else "This week: ${goal(weekDone, goal)}"

    fun bailOuts(left: Int): String = if (left == 1) "1 left today" else "$left left today"

    /** "No sessions yet." only when the log is truly empty: no rows and no focused minutes this week. */
    fun noSessions(days: List<ProgressDay>, bars: List<WeekBars.Bar>): Boolean =
        days.all { it.rows.isEmpty() } && bars.all { it.minutes == 0L }
}

/**
 * Past the weekly goal the count stops reading as a fraction: "6 sessions this week · goal met ✓", not "6 of 5".
 * Exactly on the goal it's still "5 of 5". One rule for Focus, Progress, the finish screen and the widget.
 */
object WeekGoal {
    const val MET = "goal met ✓" // after a "·", mid-line

    fun met(done: Int, goal: Int?): Boolean = goal != null && done > goal

    fun metLine(done: Int): String = "$done sessions this week · $MET"
}
