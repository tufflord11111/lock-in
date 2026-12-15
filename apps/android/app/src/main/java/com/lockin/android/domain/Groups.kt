package com.lockin.android.domain

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/** Ready-made groups, built from installed apps; the user can edit them. */
enum class GroupKind(val label: String) { Social("social"), Video("video"), Games("games") }

/** What we know about an installed app: [category] is ApplicationInfo.category (-1 when undefined); [system]: it came with the phone. */
data class AppFacts(val pkg: String, val category: Int, val isGame: Boolean, val system: Boolean = false)

/** [members]: group name → apps. A group not in the map hasn't been edited and uses its preset. */
@Serializable
data class GroupBook(val members: Map<String, Set<String>> = emptyMap())

object Groups {
    // ApplicationInfo.CATEGORY_*.
    private const val CAT_GAME = 0
    private const val CAT_VIDEO = 2
    private const val CAT_SOCIAL = 4

    val KNOWN_SOCIAL = setOf(
        "com.instagram.android", "com.instagram.barcelona", "com.facebook.katana", "com.facebook.lite",
        "com.twitter.android", "com.zhiliaoapp.musically", "com.ss.android.ugc.trill", "com.snapchat.android",
        "com.reddit.frontpage", "com.pinterest", "com.linkedin.android", "com.tumblr", "com.bereal.ft",
        "com.vkontakte.android", "com.discord",
    )
    val KNOWN_VIDEO = setOf(
        "com.google.android.youtube", "com.google.android.apps.youtube.kids", "com.netflix.mediaclient",
        "tv.twitch.android.app", "com.amazon.avod.thirdpartyclient", "com.disney.disneyplus", "com.hulu.plus",
        "com.hbo.hbonow", "com.wbd.stream", "com.crunchyroll.crunchyroid",
    )

    fun preset(kind: GroupKind, apps: List<AppFacts>, never: Set<String>): Set<String> = apps.filter { a ->
        a.pkg !in never && when (kind) {
            GroupKind.Social -> a.pkg in KNOWN_SOCIAL || (a.category == CAT_SOCIAL && a.pkg !in KNOWN_VIDEO)
            GroupKind.Video -> a.pkg in KNOWN_VIDEO || (a.category == CAT_VIDEO && a.pkg !in KNOWN_SOCIAL)
            GroupKind.Games -> a.isGame || a.category == CAT_GAME
        }
    }.mapTo(linkedSetOf()) { it.pkg }

    fun members(book: GroupBook, kind: GroupKind, apps: List<AppFacts>, never: Set<String>): Set<String> =
        (book.members[kind.label] ?: preset(kind, apps, never)) - never

    fun target(kind: GroupKind) = Limits.GROUP + kind.label

    fun kindOf(target: String): GroupKind? =
        if (target.startsWith(Limits.GROUP)) GroupKind.entries.firstOrNull { Limits.GROUP + it.label == target } else null

    fun encode(b: GroupBook): String = GuardJson.encodeToString(b)
    fun decode(text: String?): GroupBook = text?.let { runCatching { GuardJson.decodeFromString<GroupBook>(it) }.getOrNull() } ?: GroupBook()
}

/** Last week, Monday to Sunday, local. */
data class WeekRecap(
    val weekStart: LocalDate,
    val focusedMin: Long,
    val sessions: Int,
    val completed: Int,
    val limitsKept: Int,
    val limitsBroken: Int,
    val pausesWon: Int,
    /** The schedules' own lines (Scheduled.lines): not in the numbers above. */
    val kept: List<String> = emptyList(),
) {
    val empty: Boolean get() = sessions == 0 && limitsKept == 0 && limitsBroken == 0 && pausesWon == 0 && kept.isEmpty()
}

object Recap {
    /** The recap's dates: "Mon 7 – Sun 13". */
    fun dates(weekStart: LocalDate): String {
        fun day(d: LocalDate) = "${PlanText.cap(ScheduleMath.dayName(d.dayOfWeek))} ${d.dayOfMonth}"
        return "${day(weekStart)} – ${day(weekStart.plusDays(6))}"
    }

    /** The last complete Monday-to-Sunday week as of [now]. */
    fun lastComplete(log: List<SessionEntry>, ledgers: List<DayLedger>, now: Long, zone: ZoneId): WeekRecap =
        week(log, ledgers, lastWeekStart(java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate()), zone)

    /** Monday of the last complete week: on Monday the one that ended last night, on Sunday still the one before. */
    fun lastWeekStart(today: LocalDate): LocalDate = today.with(TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY)).minusWeeks(1)

    fun week(log: List<SessionEntry>, ledgers: List<DayLedger>, weekStart: LocalDate, zone: ZoneId): WeekRecap {
        val from = weekStart.atStartOfDay(zone).toInstant().toEpochMilli()
        val to = weekStart.plusDays(7).atStartOfDay(zone).toInstant().toEpochMilli()
        val (locks, sessions) = log.filter { it.endedAt in from until to }.partition { it.scheduled }
        val days = ledgers.filter { val d = LocalDate.parse(it.day); !d.isBefore(weekStart) && d.isBefore(weekStart.plusDays(7)) }
        // A day with limits on counts each limit kept unless watching broke that day.
        val brokenDays = days.filter { it.broken.isNotEmpty() && it.limits > 0 }
        return WeekRecap(
            weekStart = weekStart,
            focusedMin = sessions.sumOf { it.countedMin },
            sessions = sessions.size,
            completed = sessions.count { it.status == Status.COMPLETED },
            limitsKept = days.filter { it.broken.isEmpty() }.sumOf { it.limits },
            limitsBroken = brokenDays.sumOf { it.limits },
            pausesWon = days.sumOf { it.pausesWon },
            kept = Scheduled.lines(locks),
        )
    }

    fun notificationLine(r: WeekRecap): String {
        val parts = mutableListOf("${r.focusedMin} min focused", "${r.sessions} ${if (r.sessions == 1) "session" else "sessions"}")
        if (r.pausesWon > 0) parts += "${r.pausesWon} ${if (r.pausesWon == 1) "pause" else "pauses"} won"
        parts += r.kept
        return "Last week: " + parts.joinToString(" · ")
    }
}
