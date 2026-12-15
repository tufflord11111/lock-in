package com.lockin.android.domain

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs

/**
 * Outside sessions: daily limits, the pause before opening, and the day they're counted in. Local only, never
 * uploaded; the Firebase session shape is unchanged.
 */
internal val GuardJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

// ─ The day

/**
 * Which local day it is, for limits. Anchored on the first day seen; its end is counted on elapsedRealtime, so moving
 * the clock back, or forward, or changing the time zone mid-day can't end today early or start it again.
 * [endElapsed] is this day's local midnight in elapsedRealtime of boot [boot].
 */
@Serializable
data class DayState(val day: String, val endElapsed: Long, val boot: Int, val lastElapsed: Long, val lastWall: Long) {
    val date: LocalDate get() = LocalDate.parse(day)
}

/** [jumpMs]: how far the wall clock moved against elapsed time since the last step, when it's suspicious. */
data class DayStep(val state: DayState, val rolled: Boolean, val jumpMs: Long? = null, val note: String? = null)

object DayClock {
    const val DAY_MS = 24 * 60 * 60_000L
    const val JUMP_MS = 60_000L

    fun dateAt(wall: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(wall).atZone(zone).toLocalDate()

    /** From [wall] to the next local midnight in [zone] (23 or 25 h days on DST changes). */
    fun msToMidnight(wall: Long, zone: ZoneId): Long {
        val next = dateAt(wall, zone).plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        return (next - wall).coerceIn(1, 26 * 60 * 60_000L)
    }

    fun start(elapsed: Long, wall: Long, zone: ZoneId, boot: Int) =
        DayState(dateAt(wall, zone).toString(), elapsed + msToMidnight(wall, zone), boot, elapsed, wall)

    fun advance(s: DayState?, elapsed: Long, wall: Long, zone: ZoneId, boot: Int): DayStep {
        if (s == null) return DayStep(start(elapsed, wall, zone, boot), rolled = false)
        val old = s.date
        val wallDay = dateAt(wall, zone)
        val sameBoot = boot == s.boot && elapsed >= s.lastElapsed
        if (sameBoot) {
            val drift = (wall - s.lastWall) - (elapsed - s.lastElapsed)
            val jump = drift.takeIf { abs(it) >= JUMP_MS }
            if (elapsed < s.endElapsed) {
                return DayStep(s.copy(lastElapsed = elapsed, lastWall = wall), rolled = false, jumpMs = jump)
            }
            // Midnight passed by our own count. Our count says which day; the wall clock may only move it forward.
            val k = (elapsed - s.endElapsed) / DAY_MS + 1
            val ownDay = old.plusDays(k)
            val next = if (!wallDay.isBefore(ownDay)) {
                DayState(wallDay.toString(), elapsed + msToMidnight(wall, zone), boot, elapsed, wall)
            } else {
                DayState(ownDay.toString(), s.endElapsed + k * DAY_MS, boot, elapsed, wall)
            }
            return DayStep(next, rolled = true, jumpMs = jump, note = if (wallDay.isBefore(ownDay)) "clock behind our day" else null)
        }
        // A reboot: elapsed time restarted, so only the wall clock is left. It may move the day forward, never back.
        return when {
            wallDay.isAfter(old) -> DayStep(DayState(wallDay.toString(), elapsed + msToMidnight(wall, zone), boot, elapsed, wall), rolled = true)
            wallDay == old -> DayStep(DayState(old.toString(), elapsed + msToMidnight(wall, zone), boot, elapsed, wall), rolled = false)
            else -> DayStep(
                DayState(old.toString(), elapsed + msToMidnight(wall, zone), boot, elapsed, wall),
                rolled = false,
                note = "clock behind our day after a restart",
            )
        }
    }
}

// ─ Limits

/** [minutes] a day across [members] (one app, or a group's apps). */
@Serializable
data class LimitRule(val minutes: Int, val members: Set<String>)

/**
 * What applies [today] and what applies from [tomorrow]. Tightening (fewer minutes, a new limit, more apps) takes
 * effect at once; loosening (more minutes, fewer apps, removing a limit) waits for the next local midnight.
 * Targets are a package name or [Limits.GROUP] + a group name.
 */
@Serializable
data class LimitBook(
    val day: String,
    val today: Map<String, LimitRule> = emptyMap(),
    val tomorrow: Map<String, LimitRule> = emptyMap(),
)

enum class Notice { Half, FiveLeft }

object Limits {
    const val GROUP = "group:"
    val MINUTES = listOf(15, 30, 45, 60, 90, 120)
    private const val FIVE_MIN = 5 * 60_000L

    fun empty(day: LocalDate) = LimitBook(day.toString())

    /** Set ([rule]) or remove (null) the limit on [target]. */
    fun set(book: LimitBook, target: String, rule: LimitRule?): LimitBook {
        val tomorrow = if (rule == null) book.tomorrow - target else book.tomorrow + (target to rule)
        val today = book.today.toMutableMap()
        if (rule != null) {
            val cur = today[target]
            // The tighter of the two, field by field: fewer minutes, more apps.
            today[target] = if (cur == null) rule else LimitRule(minOf(cur.minutes, rule.minutes), cur.members + rule.members)
        }
        return book.copy(today = today, tomorrow = tomorrow)
    }

    /** At local midnight: tomorrow's limits become today's. */
    fun rollover(book: LimitBook, newDay: LocalDate): LimitBook = LimitBook(newDay.toString(), book.tomorrow, book.tomorrow)

    /** Today's rule differs from the one set for tomorrow: "new limit starts tomorrow". */
    fun changesTomorrow(book: LimitBook, target: String): Boolean = book.today[target] != book.tomorrow[target]

    /** Limits removed today: still on until midnight. */
    fun endingTonight(book: LimitBook): List<String> = book.today.keys.filter { it !in book.tomorrow }

    fun usedMs(rule: LimitRule, usage: Map<String, Long>): Long = rule.members.sumOf { usage[it] ?: 0L }

    fun limitMs(rule: LimitRule): Long = rule.minutes * 60_000L

    fun exhausted(rule: LimitRule, usage: Map<String, Long>): Boolean = usedMs(rule, usage) >= limitMs(rule)

    /** The first of today's limits on [pkg] that's used up, if any. */
    fun exhaustedFor(pkg: String, book: LimitBook, usage: Map<String, Long>): Pair<String, LimitRule>? =
        book.today.entries.firstOrNull { pkg in it.value.members && exhausted(it.value, usage) }?.toPair()

    /** Every app any of today's limits counts. */
    fun tracked(book: LimitBook): Set<String> = book.today.values.flatMapTo(linkedSetOf()) { it.members }

    /** Phone, messages, settings and other unblockable apps never count toward or get a limit. */
    fun clean(book: LimitBook, never: Set<String>): LimitBook {
        fun Map<String, LimitRule>.cleaned() = mapNotNull { (t, r) ->
            if (t in never) return@mapNotNull null
            val m = r.members - never
            if (m.isEmpty()) null else t to r.copy(members = m)
        }.toMap()
        return book.copy(today = book.today.cleaned(), tomorrow = book.tomorrow.cleaned())
    }

    /** Heads-ups crossed between [before] and [after] ms used: half used, and 5 min left (limits of 10 min or more). */
    fun notices(rule: LimitRule, before: Long, after: Long): List<Notice> {
        val limit = limitMs(rule)
        val out = mutableListOf<Notice>()
        if (before < limit / 2 && after >= limit / 2) out += Notice.Half
        if (rule.minutes >= 10 && before < limit - FIVE_MIN && after >= limit - FIVE_MIN && after < limit) out += Notice.FiveLeft
        return out
    }

    fun encode(book: LimitBook): String = GuardJson.encodeToString(book)
    fun decode(text: String?): LimitBook? = text?.let { runCatching { GuardJson.decodeFromString<LimitBook>(it) }.getOrNull() }
}

// ─ Pause before opening

/** [apps]: package → breath seconds. [cooldownMin]: after "open anyway", no pause for that app for this long. */
@Serializable
data class PauseSettings(val apps: Map<String, Int> = emptyMap(), val cooldownMin: Int = 5)

object PauseRules {
    /** Seconds. First run offers 10, 30 and 60 (FirstWait); the app's own limit page offers them all. */
    val BREATHS = listOf(3, 6, 10, 30, 60)
    val COOLDOWNS = listOf(1, 5, 10, 15)

    /** [openedAnyway]: elapsedRealtime of the last "open anyway" for [pkg]. */
    fun shouldPause(pkg: String, settings: PauseSettings, openedAnyway: Long?, now: Long): Boolean =
        pkg in settings.apps && (openedAnyway == null || now - openedAnyway >= settings.cooldownMin * 60_000L)

    fun clean(settings: PauseSettings, never: Set<String>) = settings.copy(apps = settings.apps.filterKeys { it !in never })

    fun encode(s: PauseSettings): String = GuardJson.encodeToString(s)
    fun decode(text: String?): PauseSettings? = text?.let { runCatching { GuardJson.decodeFromString<PauseSettings>(it) }.getOrNull() }

    fun opensLine(label: String, n: Int) = "You've opened $label ${SessionLogText.times(n)} today"
}

internal object SessionLogText {
    fun times(n: Int) = when (n) {
        1 -> "once"
        2 -> "twice"
        else -> "$n times"
    }
}

// ─ The watcher outside sessions

object GuardPlan {
    /** Runs only while a limit or a pause is set. A limit removed today still counts until midnight. */
    fun shouldWatch(book: LimitBook?, pause: PauseSettings?): Boolean =
        (book?.today?.isNotEmpty() == true) || (pause?.apps?.isNotEmpty() == true)

    const val TITLE = "Lock-In is watching your limits"

    /** The notification's second line, while every remaining limit has been removed and ends tonight. */
    fun endingLine(book: LimitBook?, pause: PauseSettings?, label: (String) -> String): String? {
        val b = book ?: return null
        if (b.today.isEmpty() || b.tomorrow.isNotEmpty() || pause?.apps?.isNotEmpty() == true) return null
        val names = b.today.keys.toList()
        return if (names.size == 1) "Your ${label(names[0])} limit ends at midnight" else "Your limits end at midnight"
    }
}

/** What happened today outside sessions. [limits]: how many limits were on, for the weekly recap. */
@Serializable
data class DayLedger(
    val day: String,
    val usageMs: Map<String, Long> = emptyMap(),
    val opens: Map<String, Int> = emptyMap(),
    val pausesWon: Int = 0,
    val broken: List<LimitBreak> = emptyList(),
    val notified: Set<String> = emptySet(),
    val limits: Int = 0,
)

/** Watching stopped while limits were set: [reason] in plain words, [minutes] unwatched when known. */
@Serializable
data class LimitBreak(val reason: String, val atWall: Long, val minutes: Long? = null)

object Ledgers {
    const val KEEP_DAYS = 21L

    fun add(map: Map<String, Long>, pkg: String, ms: Long) = map + (pkg to ((map[pkg] ?: 0L) + ms))

    fun open(l: DayLedger, pkg: String) = l.copy(opens = l.opens + (pkg to ((l.opens[pkg] ?: 0) + 1)))

    /** Records a break, at most one per reason a day. */
    fun broke(l: DayLedger, b: LimitBreak): DayLedger = if (l.broken.any { it.reason == b.reason }) l else l.copy(broken = l.broken + b)

    fun encode(list: List<DayLedger>): String = GuardJson.encodeToString(list)
    fun decode(text: String?): List<DayLedger> = text?.let { runCatching { GuardJson.decodeFromString<List<DayLedger>>(it) }.getOrNull() } ?: emptyList()

    /** Replace or add [l], keep the last [KEEP_DAYS] days. */
    fun upsert(list: List<DayLedger>, l: DayLedger): List<DayLedger> {
        val cutoff = LocalDate.parse(l.day).minusDays(KEEP_DAYS)
        return (list.filter { it.day != l.day } + l).filter { !LocalDate.parse(it.day).isBefore(cutoff) }.sortedBy { it.day }
    }

    const val BREAK_PERMISSION = "A permission Lock-In needs was turned off"
    const val BREAK_STOPPED = "Lock-In was stopped"
    const val BREAK_FORCE_STOPPED = "Lock-In was force-stopped"
    const val BREAK_CLEARED = "Lock-In's data was cleared"
}

// ─ The limit-reached screen and its heads-ups

object LimitText {
    /** "you've used your 30 min of YouTube today. back tomorrow." */
    fun reached(minutes: Int, name: String) = "You've used your $minutes min of $name today. Back tomorrow."

    fun half(name: String, usedMin: Long, minutes: Int) = "Half your $name time is used: $usedMin of $minutes min."

    fun fiveLeft(name: String) = "5 min of $name left today."

    const val TOMORROW = "new limit starts tomorrow" // after a "·", mid-line
    const val ENDS_TONIGHT = "ends at midnight" // after a "·", mid-line
}

/** The block screen's parrot line: a different one each time, never the same twice in a row. */
object BlockLines {
    val LINES = listOf(
        "It'll still be there later.",
        "You opened this on autopilot. That's normal.",
        "Back to the thing you picked.",
        "I'll keep watch. You keep going.",
        "The urge usually fades in a minute or two.",
        "Past you blocked this for a reason.",
        "Breathe out. Then back to it.",
        "Not now. Later is fine.",
        "Reaching for it is a habit, not a failure.",
        "Stay here with me a sec.",
        "Squawk. Back to work.",
        "You're doing the hard part right now.",
    )

    /** The next line after [previous] (an index, or -1), from [roll] in 0 until LINES.size - 1. */
    fun next(previous: Int, roll: Int): Int {
        val n = LINES.size
        if (previous !in 0 until n) return roll.mod(n)
        return (previous + 1 + roll.mod(n - 1)) % n
    }
}

/** Sites in a limited app still open in a browser that isn't limited. */
object BrowserTip {
    // Apps whose site works fine in a browser.
    val WEB_TWINS = setOf(
        "com.google.android.youtube", "com.instagram.android", "com.zhiliaoapp.musically", "com.ss.android.ugc.trill",
        "com.facebook.katana", "com.facebook.lite", "com.twitter.android", "com.reddit.frontpage", "com.pinterest",
    )

    /** The browser to name, or null: some web twin is limited and [browser] (installed) isn't. */
    fun browserToName(limited: Set<String>, browser: String?): String? =
        browser?.takeIf { limited.any { it in WEB_TWINS } && it !in limited }

    fun line(browserLabel: String): String {
        val b = browserLabel.lowercase()
        return "These sites still open in $b. Add $b too if that's your loophole."
    }
}

// ─ Today, at the top of History

data class TodayRow(val pkg: String, val minutes: Long, val opens: Int, val limitMin: Int?)

data class TodayModel(val sessions: Int, val focusedMin: Long, val pausesWon: Int, val rows: List<TodayRow>, val breaks: List<String>)

object TodayView {
    /**
     * [ledger]: today's outside-session counts; [otherMinutes]: Android's own minutes today for watched apps without a
     * limit (limited apps use the watcher's count, the one the limit uses). [watched]: blocked, limited or paused apps.
     */
    fun model(
        ledger: DayLedger?,
        book: LimitBook?,
        watched: Set<String>,
        otherMinutes: Map<String, Long>,
        sessions: List<SessionEntry>,
    ): TodayModel {
        val limited = book?.let { Limits.tracked(it) } ?: emptySet()
        val rows = (watched + limited + (ledger?.opens?.keys ?: emptySet())).map { pkg ->
            val minutes = if (pkg in limited) (ledger?.usageMs?.get(pkg) ?: 0L) / 60_000 else otherMinutes[pkg] ?: 0L
            val limit = book?.today?.get(pkg)?.minutes
            TodayRow(pkg, minutes, ledger?.opens?.get(pkg) ?: 0, limit)
        }.filter { it.minutes > 0 || it.opens > 0 || it.limitMin != null }.sortedWith(compareByDescending<TodayRow> { it.minutes }.thenByDescending { it.opens })
        return TodayModel(
            sessions = sessions.size,
            focusedMin = sessions.filter { !it.scheduled }.sumOf { it.countedMin },
            pausesWon = ledger?.pausesWon ?: 0,
            rows = rows,
            breaks = ledger?.broken?.map { b -> "Limit broken · ${b.reason}" + (b.minutes?.let { " ($it min)" } ?: "") } ?: emptyList(),
        )
    }

    fun rowLine(r: TodayRow): String {
        val parts = mutableListOf(if (r.limitMin != null) "${r.minutes} of ${r.limitMin} min" else "${r.minutes} min")
        if (r.opens > 0) parts += "${r.opens} ${if (r.opens == 1) "open" else "opens"}"
        return parts.joinToString(" · ")
    }
}

/** How a limit reads on the limits screen. */
object LimitStatus {
    fun line(today: LimitRule?, tomorrow: LimitRule?): String = when {
        today == null && tomorrow == null -> "no limit"
        today != null && tomorrow == null -> "${today.minutes} min a day · ${LimitText.ENDS_TONIGHT}"
        today != null && tomorrow != null && today.minutes != tomorrow.minutes ->
            "${today.minutes} min today · ${LimitText.TOMORROW} (${tomorrow.minutes} min)"
        today != null && tomorrow != null && today != tomorrow -> "${today.minutes} min a day · ${LimitText.TOMORROW}"
        else -> "${(tomorrow ?: today)!!.minutes} min a day"
    }
}

/** The 0.4 limit screen: Off / 15 / 30 / 60 / Custom. Any stored minutes (45, 90, 120 from 0.3) show as Custom, unchanged. */
object LimitChoice {
    val PRESETS = listOf(15, 30, 60)
    const val CUSTOM_MIN = 1
    const val CUSTOM_MAX = 720

    fun isCustom(minutes: Int?): Boolean = minutes != null && minutes !in PRESETS

    /** Whole minutes in range, or null. */
    fun parse(text: String): Int? = text.trim().toIntOrNull()?.takeIf { it in CUSTOM_MIN..CUSTOM_MAX }

    /**
     * "Less time starts now. More time, or off, starts tomorrow." only matters when a limit was raised or removed:
     * today's rule is still on and tomorrow's is looser or gone.
     */
    fun waitsForTomorrow(today: LimitRule?, tomorrow: LimitRule?): Boolean =
        today != null && (tomorrow == null || tomorrow.minutes > today.minutes)

    const val TOMORROW_LINE = "Less time starts now. More time, or off, starts tomorrow."
}

/** One-line rows on the Plan tab. */
object PlanText {
    /** Over the wait-free chips on a paused app (one setting for every paused app). */
    const val SKIP_PAUSE = "After you tap Open anyway, skip the pause for:"
    fun cap(s: String): String = s.replaceFirstChar { it.uppercaseChar() }

    fun apps(n: Int): String = if (n == 1) "1 app" else "$n apps"

    /** "Social · 30 min a day · 5 apps"; a group with no apps yet is "Social · Add apps" (the row opens its picker). */
    fun groupRow(name: String, today: LimitRule?, tomorrow: LimitRule?, members: Int): String =
        if (members == 0) "${cap(name)} · $ADD_APPS" else "${cap(name)} · ${LimitStatus.line(today, tomorrow)} · ${apps(members)}"

    const val ADD_APPS = "Add apps"

    /** "YouTube · 30 min a day · pause 6 s". */
    fun appRow(name: String, today: LimitRule?, tomorrow: LimitRule?, pauseS: Int?): String {
        val parts = mutableListOf(name)
        if (today != null || tomorrow != null) parts += LimitStatus.line(today, tomorrow)
        if (pauseS != null) parts += "pause $pauseS s" // mid-line, after the group's name
        if (parts.size == 1) parts += "no limit"
        return parts.joinToString(" · ")
    }

    /** "4 apps · YouTube, Instagram +2" for the blocklist card. */
    fun blocked(labels: List<String>): String = if (labels.isEmpty()) "Nothing yet" else "${apps(labels.size)} · ${SessionText.apps(labels)}"
}

/** The app picker's sections: with a search, one list of matches; without, "Suggested" first, then "All apps". */
object AppSections {
    data class Section(val title: String?, val apps: List<PickableApp>)

    fun of(apps: List<PickableApp>, suggested: Set<String>, query: String): List<Section> {
        if (query.isNotBlank()) return listOf(Section(null, AppOrder.filter(apps, query)))
        val picks = apps.filter { it.packageName in suggested }
        return listOfNotNull(Section("Suggested", picks).takeIf { picks.isNotEmpty() }, Section("All apps", apps))
    }

    /** Installed social, video and game apps (the ready-made groups' presets) plus browsers. */
    fun suggested(facts: List<AppFacts>, browsers: Set<String>, never: Set<String>): Set<String> =
        GroupKind.entries.flatMapTo(linkedSetOf()) { Groups.preset(it, facts, never) } + (browsers - never)
}
