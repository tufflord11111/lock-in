package com.lockin.android.domain

import java.time.ZonedDateTime
import kotlin.math.roundToInt

// Onboarding V2 (Dec 2026): the quiz, its answers and what they turn into. Pure: no Android here.

/** The words. Verbatim in docs/spec/SCREENS.md. First run says "the parrot", never its name. */
object OnboardingV2Copy {
    const val WELCOME_TITLE = "Get your nights back."
    const val WELCOME_BODY = "One lock for your phone and laptop."

    const val GOAL_TITLE = "What do you want time back for?"
    const val PICK_ANY = "Pick any."

    const val APPS_TITLE = "Which apps take the most time?"
    const val APPS_SMALL = "We put the ones on this phone on your block list."

    const val REAL_TITLE = "Want your real number instead of a guess?"
    const val REAL_BODY = "Lock-In can count last week's phone time on this phone."
    const val REAL_SMALL = "It stays on this phone. Android asks you to turn on usage access first."
    const val REAL_SHOW = "Show my real number"
    const val REAL_GUESS = "I'll guess"
    const val REAL_NOT_YET = "Usage access isn't on yet. Find Lock-In in the list and turn it on, or guess."
    const val REAL_NO_HISTORY = "This phone doesn't have a full week to count yet. A guess is fine."
    const val GUESS_TITLE = "How many hours a day are you on your phone?"
    const val GUESS_A11Y = "Hours a day"

    const val NUMBER_TITLE = "Your number"
    const val MEASURED = "Measured on this phone, last 7 days."
    const val ESTIMATE = "An estimate from your answer."
    const val TOP_APPS = "Where most of it went"

    const val WHEN_TITLE = "When do you lose the most time?"

    const val QUIET_TITLE = "When should your phone go quiet?"
    const val QUIET_BEDTIME = "Bedtime"
    const val QUIET_WAKE = "Wake up"
    const val QUIET_TONIGHT = "Your night lock starts tonight."
    const val QUIET_TOMORROW = "Your night lock starts tomorrow night."
    const val QUIET_SMALL = "Only the apps you picked are blocked."

    const val LAPTOP_TITLE = "Do you lose time on your laptop too?"
    const val TRIED_TITLE = "What have you tried before?"

    const val ONE_LOCK_TITLE = "One lock, every device."
    const val ONE_LOCK_BODY = "Your Android phone, tablet and Windows laptop lock together when they're online."
    /** "No, just my phone" on the laptop question: no laptop lines from there on. */
    const val ONE_LOCK_BODY_PHONE = "Your Android phone and tablet lock together when they're online."
    const val ONE_LOCK_PARROT = "Plus a parrot buddy that keeps watch."

    const val FOLLOW_TITLE = "Built so you follow through."
    const val FOLLOW_PAUSE = "A pause first"
    const val FOLLOW_PAUSE_BODY = "Outside sessions: a short wait. In a session: a break is the only way out."
    // What the "tried before" answer puts first on that card (TriedBefore.line).
    const val TRIED_WELLBEING = "Limits are easy to tap past."
    const val TRIED_DELETING = "Deleting apps lasts until you reinstall them."
    const val TRIED_BLOCKERS = "Some blockers can be switched off in a tap."
    const val TRIED_WILLPOWER = "Willpower runs out. A pause doesn't."
    const val FOLLOW_PROGRESS = "Progress you can see"
    const val FOLLOW_PROGRESS_BODY = "Saved to your profile when you sign in."

    /** The pause works outside sessions: inside one there is no Open anyway, only a break. */
    const val WAIT_TITLE = "Outside a session, how long should you wait before a blocked app opens?"
    const val WAIT_SMALL = "During a session it stays blocked."

    const val AUTO_TITLE = "When should Lock-In turn on by itself?"
    const val AUTO_SMALL = "Pick any. Change them anytime in Schedules."
    const val AUTO_NIGHT = "Night"
    const val AUTO_MORNING = "Morning"
    const val AUTO_FOCUS = "Focus time"
    const val AUTO_ME = "Me time"
    const val AUTO_YOURS = "Your own"
    const val AUTO_ADD = "+ Add your own"

    const val PLAN_TITLE = "Your plan is ready"
    const val PLAN_NEXT = "Here's what happens next."
    const val PLAN_WEEK = "Every Monday"
    const val PLAN_WEEK_BODY = "See your week."
    const val PLAN_HOLD_BODY = "Hold to lock in. The parrot keeps watch."
    const val PLAN_BY_ITSELF = "starts by itself."
    /** Android 12+ without "Alarms & reminders": the alarm can only post a notification. */
    const val PLAN_TAP_TO_START = "We'll send a tap to start your"
    const val PLAN_EDIT = "Edit"

    const val OFFICIAL_TITLE = "Make it official"
    const val OFFICIAL_HOLD = "Hold to commit"
    const val OFFICIAL_A11Y = "Commit to your plan"

    fun hours(h: Int): String = "$h h a week"
    fun aDay(h: Double): String = "${if (h % 1.0 == 0.0) h.toInt().toString() else h.toString()} h a day"
    fun daysAYear(days: Int): String = "At this pace: about $days ${if (days == 1) "day" else "days"} a year. An estimate."
    fun official(goal: String?): String = if (goal == null) "I'm taking back my time." else "I'm taking back my time for $goal."
    fun blocking(apps: String): String = "Blocking $apps"

    // 18. Create your account. The laptop half goes when the answer was "No, just my phone".
    const val ACCOUNT_TITLE = "Create your account"
    const val ACCOUNT_WHY = "So your laptop can link and your progress is saved."
    const val ACCOUNT_WHY_PHONE = "So your progress is saved."
    const val ACCOUNT_EMAIL = "Continue with email"
    const val ACCOUNT_LATER = "Later (this phone only)"
}

/** Screen 2. [phrase] completes "time back for …"; [lead] opens the plan's second step. The first pick is the goal. */
enum class Goal(val label: String, val phrase: String, val blockLine: String, val lead: String) {
    Studying("Studying", "studying", "Studying's waiting.", "When you study"),
    Work("Work", "work", "Work's waiting.", "When you work"),
    Sleep("Sleep", "sleep", "Sleep's waiting.", "When you want to focus"),
    People("People I care about", "the people I care about", "The people you care about are waiting.", "When you're with people"),
    Exercise("Exercise", "exercise", "Exercise is waiting.", "When you exercise"),
    SideProject("A side project", "my side project", "Your side project's waiting.", "When you work on it"),
    ;

    companion object {
        fun toggle(picks: List<Goal>, g: Goal): List<Goal> = if (g in picks) picks - g else picks + g
        fun encode(picks: List<Goal>): String = picks.joinToString(",") { it.name }
        fun decode(text: String?): List<Goal> = text.orEmpty().split(',').mapNotNull { n -> entries.firstOrNull { it.name == n } }.distinct()
    }
}

/** Screen 3. [packages] are the app's own; Games is every installed game; Other opens the whole list. */
enum class TimeApp(val label: String, val packages: Set<String> = emptySet()) {
    TikTok("TikTok", setOf("com.zhiliaoapp.musically", "com.ss.android.ugc.trill", "com.zhiliaoapp.musically.go", "com.ss.android.ugc.tiktok.lite")),
    Instagram("Instagram", setOf("com.instagram.android", "com.instagram.lite")),
    YouTube("YouTube", setOf("com.google.android.youtube")),
    Reddit("Reddit", setOf("com.reddit.frontpage")),
    X("X", setOf("com.twitter.android", "com.twitter.android.lite")),
    Games("Games"),
    Other("Other"),
    ;

    companion object {
        fun decode(stored: Set<String>?): Set<TimeApp> = entries.filterTo(linkedSetOf()) { it.name in stored.orEmpty() }

        /**
         * The block list after the answer: the picked apps that are on this phone, plus whatever was already chosen
         * from the whole list; a pick taken back takes its apps off again. Never an app that can't be blocked.
         */
        fun prefill(current: Set<String>, picks: Set<TimeApp>, installed: Set<String>, games: Set<String>, never: Set<String>): Set<String> {
            fun of(t: TimeApp) = if (t == Games) games else t.packages
            val on = picks.flatMap { of(it) }.toSet()
            val off = (entries - picks).flatMap { of(it) }.toSet() - on
            return ((current - off) + on).filterTo(linkedSetOf()) { it in installed && it !in never }
        }

        /** The whole app list comes next when "Other" was picked, or when none of the picks is on this phone. */
        fun needsPicker(picks: Set<TimeApp>, blocked: Set<String>): Boolean = Other in picks || blocked.isEmpty()
    }
}

/** Screen 6. [extra] is the schedule it ticks on screen 12 beside Night, which screen 7 sets up for everyone. */
enum class WhenLost(val label: String, val extra: AutoLock? = null) {
    Night("Late at night in bed"), Morning("First thing in the morning", AutoLock.Morning), Working("While studying or working", AutoLock.Focus), OnTheGo("On the go");

    companion object { fun of(name: String?): WhenLost? = entries.firstOrNull { it.name == name } }
}

enum class LaptopTime(val label: String) {
    Video("YouTube or Netflix"), Games("Games"), Social("Social sites"), No("No, just my phone");

    companion object {
        /** "No" stands alone. */
        fun toggle(picks: Set<LaptopTime>, t: LaptopTime): Set<LaptopTime> = when {
            t in picks -> picks - t
            t == No -> setOf(No)
            else -> picks - No + t
        }
        fun decode(stored: Set<String>?): Set<LaptopTime> = entries.filterTo(linkedSetOf()) { it.name in stored.orEmpty() }
    }
}

/** Screen 9. [line] opens 10b's first card; with several picked, the first in this order. */
enum class TriedBefore(val label: String, val line: String) {
    Wellbeing("Digital Wellbeing limits", OnboardingV2Copy.TRIED_WELLBEING),
    Deleting("Deleting apps", OnboardingV2Copy.TRIED_DELETING),
    Blockers("Other blocker apps", OnboardingV2Copy.TRIED_BLOCKERS),
    Willpower("Just willpower", OnboardingV2Copy.TRIED_WILLPOWER);

    companion object { fun decode(stored: Set<String>?): Set<TriedBefore> = entries.filterTo(linkedSetOf()) { it.name in stored.orEmpty() } }
}

/** Screen 11: the pause before opening, for every app on the block list ([PauseRules.BREATHS] holds all three). */
enum class FirstWait(val label: String, val seconds: Int) {
    Gentle("Gentle", 10), Firm("Firm", 30), Strict("Strict", 60);

    val detail: String get() = "$seconds seconds"

    companion object { fun of(name: String?): FirstWait? = entries.firstOrNull { it.name == name } }
}

/** Screen 12's ready-made schedules; Night's times come from the quiet-hours question. Morning is offered only to someone who loses time then. */
enum class AutoLock(val label: String) {
    Night(OnboardingV2Copy.AUTO_NIGHT), Morning(OnboardingV2Copy.AUTO_MORNING), Focus(OnboardingV2Copy.AUTO_FOCUS), Me(OnboardingV2Copy.AUTO_ME);

    companion object {
        /** Not answered yet: Night is already picked, and the schedule that fits [lost]. */
        fun decode(stored: Set<String>?, lost: WhenLost? = null): Set<AutoLock> =
            if (stored == null) setOfNotNull(Night, lost?.extra) else entries.filterTo(linkedSetOf()) { it.name in stored }

        /** The "when" answer changed after picks were made: its schedule takes the old one's place; the rest stays. */
        fun swap(picks: Set<AutoLock>, from: WhenLost?, to: WhenLost): Set<AutoLock> =
            if (from == to) picks else picks - setOfNotNull(from?.extra) + setOfNotNull(to.extra)

        /** The rows to show. */
        fun offered(picks: Set<AutoLock>, lost: WhenLost?): List<AutoLock> = entries.filter { it != Morning || it in picks || lost?.extra == it }
    }
}

/** Last week's phone time as counted on this phone: the total and the three biggest apps (package to minutes). */
data class MeasuredWeek(val totalMin: Long, val top: List<Pair<String, Long>>) {
    fun encode(): String = (listOf(totalMin.toString()) + top.map { "${it.first}=${it.second}" }).joinToString("|")

    companion object {
        fun decode(text: String?): MeasuredWeek? {
            val f = text?.split('|') ?: return null
            val total = f.first().toLongOrNull() ?: return null
            return MeasuredWeek(total, f.drop(1).mapNotNull { e -> e.substringAfter('=', "").toLongOrNull()?.let { e.substringBefore('=') to it } })
        }
    }
}

/** One app's time in one of Android's day-long usage buckets. */
data class UsageBucket(val pkg: String, val from: Long, val to: Long, val ms: Long)

object UsageMath {
    /**
     * The apps the top three never names: the can't-block ones (phone, messages, home screen, Settings, the keyboard,
     * System UI, Lock-In) and whatever came with the phone, except the ones people do lose time in: [suggested] (social,
     * video, games, browsers) and the apps question's own. YouTube and Chrome come with most phones.
     */
    fun tools(facts: List<AppFacts>, suggested: Set<String>, never: Set<String>): Set<String> =
        never + facts.filter { it.pkg.startsWith("com.lockin.android") || (it.system && it.pkg !in suggested && TimeApp.entries.none { t -> it.pkg in t.packages }) }.map { it.pkg }

    /**
     * Phone time since [weekStart] (Monday), minutes: Android's daily buckets whose middle is in the week, the same
     * [counted] apps as [week]. Null with nothing measured yet, or a total that makes no sense.
     */
    fun sinceMonday(buckets: List<UsageBucket>, weekStart: Long, now: Long, counted: Set<String>): Long? {
        val ms = buckets.filter { it.pkg in counted && it.ms > 0 && (it.from + it.to) / 2 >= weekStart }.sumOf { it.ms }
        return (ms / 60_000).takeIf { ms > 0 && ms <= now - weekStart }
    }

    const val DAY_MS = 24 * 60 * 60_000L
    const val WEEK_MS = 7 * DAY_MS

    /**
     * The last 7 days from Android's daily buckets: each bucket whose middle is inside the week, for [counted] apps
     * only (the ones with an icon, without the home screen and Lock-In). Null when the phone's history doesn't reach
     * back about a week, or makes no sense: then there is no measured number to show. The top three leave out [tools]
     * (still part of the total): the phone's own apps, like Settings, aren't where the time "went".
     */
    fun week(buckets: List<UsageBucket>, now: Long, counted: Set<String>, tools: Set<String> = emptySet()): MeasuredWeek? {
        val start = now - WEEK_MS
        val inWeek = buckets.filter { it.ms > 0 && (it.from + it.to) / 2 in start..now }
        val oldest = inWeek.minOfOrNull { it.from } ?: return null
        if (oldest > start + DAY_MS * 3 / 2) return null
        val apps = inWeek.filter { it.pkg in counted }.groupBy { it.pkg }.mapValues { (_, b) -> b.sumOf { it.ms } / 60_000 }
        val total = apps.values.sum()
        if (total < 30 || total > 7 * 24 * 60) return null
        return MeasuredWeek(total, apps.entries.filter { it.value > 0 && it.key !in tools }.sortedByDescending { it.value }.take(3).map { it.key to it.value })
    }
}

/** The number on screen 5 and on the paywall: [hours] a week, [measured] on this phone or an estimate. */
data class WeekNumber(val hours: Int, val measured: Boolean) {
    /** Weekly hours × 52 / 24, rounded. */
    val daysAYear: Int get() = (hours * 52 / 24.0).roundToInt()

    companion object {
        fun of(measured: MeasuredWeek?, hoursPerDay: Double?): WeekNumber? = when {
            measured != null -> WeekNumber((measured.totalMin / 60.0).roundToInt(), true)
            hoursPerDay != null && hoursPerDay > 0 -> WeekNumber((hoursPerDay * 7).roundToInt(), false)
            else -> null
        }
    }
}

/** "5 h", "40 min", "1 h 20 min". */
fun appTime(min: Long): String = when {
    min < 60 -> "$min min"
    min % 60 == 0L -> "${min / 60} h"
    else -> "${min / 60} h ${min % 60} min"
}

/** The answers that become real schedules and the pause. */
object V2Plan {
    const val BEDTIME = 23 * 60 + 30
    const val WAKE = 7 * 60
    /** Schedules made in first run carry this prefix, so going back and changing an answer replaces them. */
    const val PREFIX = "first-run-"
    private val EVERY_DAY = (1..7).toSet()

    fun lengthMin(start: Int, end: Int): Int = (end - start + 24 * 60) % (24 * 60)

    const val MORNING = 6 * 60 + 30
    const val MORNING_END = 8 * 60

    /**
     * When the morning lock starts: 6:30, or the wake-up time when the night lock ([withNight]) is still on at 6:30. A
     * schedule due while a session runs is skipped, so one that overlapped the night would never start.
     */
    fun morningStart(bedtime: Int, wake: Int, withNight: Boolean): Int {
        val nightOn = withNight && lengthMin(bedtime, MORNING) < lengthMin(bedtime, wake)
        return if (nightOn && wake in MORNING..MORNING_END - 5) wake else MORNING
    }

    fun of(a: AutoLock, bedtime: Int, wake: Int, withNight: Boolean = false): Schedule = when (a) {
        AutoLock.Night -> Schedule(PREFIX + "night", EVERY_DAY, bedtime, wake)
        AutoLock.Morning -> Schedule(PREFIX + "morning", EVERY_DAY, morningStart(bedtime, wake, withNight), MORNING_END)
        AutoLock.Focus -> Schedule(PREFIX + "focus", (1..5).toSet(), 14 * 60, 16 * 60)
        AutoLock.Me -> Schedule(PREFIX + "me", EVERY_DAY, 19 * 60, 20 * 60)
    }

    fun schedules(picks: Set<AutoLock>, own: List<Schedule>, bedtime: Int, wake: Int): List<Schedule> =
        AutoLock.entries.filter { it in picks }.map { of(it, bedtime, wake, AutoLock.Night in picks) } + own

    /** [made] in place of what first run made before; any other schedule stays. */
    fun merge(existing: List<Schedule>, made: List<Schedule>): List<Schedule> = existing.filter { !it.id.startsWith(PREFIX) } + made

    /** Whether the next [occ] is the night that's coming: later today, or after midnight before the next morning. */
    fun tonight(occ: Occurrence, now: ZonedDateTime): Boolean {
        val d = occ.start.toLocalDate()
        return d == now.toLocalDate() || (occ.start.hour < 6 && d == now.toLocalDate().plusDays(1))
    }

    fun startsTonight(bedtime: Int, wake: Int, now: ZonedDateTime): Boolean =
        ScheduleMath.next(listOf(of(AutoLock.Night, bedtime, wake)), now)?.let { tonight(it, now) } == true

    /**
     * "Here's what happens next": the first schedule that comes up, the hold, the week. [exact] false (Android 12+
     * without "Alarms & reminders"): the schedule can only post a notification to tap, so the plan says that. No schedule picked:
     * no first step.
     */
    fun steps(all: List<Schedule>, goal: Goal?, now: ZonedDateTime, is24h: Boolean, exact: Boolean): List<Pair<String, String>> {
        val c = OnboardingV2Copy
        val occ = ScheduleMath.next(all, now)
        val first = occ?.let { o ->
            val at = ScheduleMath.clock(o.start.hour * 60 + o.start.minute, is24h)
            val name = ScheduleNames.of(o.scheduleId)
            val evening = o.start.hour >= 18 || o.start.hour < 6
            val day = when {
                evening && tonight(o, now) -> "Tonight"
                o.start.toLocalDate() == now.toLocalDate() -> "Today"
                o.start.toLocalDate() == now.toLocalDate().plusDays(1) -> if (evening) "Tomorrow night" else "Tomorrow"
                else -> o.start.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.ENGLISH)
            }
            "$day, $at" to if (exact) "$name ${c.PLAN_BY_ITSELF}" else "${c.PLAN_TAP_TO_START} ${name.removePrefix("Your ").lowercase()}."
        }
        return listOfNotNull(first, (goal?.lead ?: "When you want to focus") to c.PLAN_HOLD_BODY, c.PLAN_WEEK to c.PLAN_WEEK_BODY)
    }
}
