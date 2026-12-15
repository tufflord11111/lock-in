package com.lockin.android.data

import android.content.Context
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import com.lockin.android.FUSE_MS
import com.lockin.android.Keys
import com.lockin.android.domain.SessionEntry
import com.lockin.android.SESSION_MS
import com.lockin.android.store

/** Local-only app settings. None of this goes to Firebase. */
object AppKeys {
    val SHOW_PARROT = booleanPreferencesKey("show_parrot")
    val LAST_LENGTH_MIN = intPreferencesKey("last_length_minutes")
    // Debug builds only: a 30 s bail-out fuse so drills fit.
    val DEBUG_SHORT_FUSE = booleanPreferencesKey("debug_short_fuse")
    // The first-run step last shown, so a killed app resumes there.
    val ONBOARDING_STEP = androidx.datastore.preferences.core.stringPreferencesKey("onboarding_step")
    // Debug builds only (DemoMode.active): short real sessions and fuse for recording.
    val DEMO_MODE = booleanPreferencesKey("debug_demo_mode")
    /** Debug only: billing answers from a fake, no Play or server (Settings → Developer). */
    val FAKE_BILLING = booleanPreferencesKey("debug_fake_billing")
    /** Debug only: which fake account (FakeBilling.Scenario name). */
    val FAKE_BILLING_SCENARIO = androidx.datastore.preferences.core.stringPreferencesKey("debug_fake_billing_scenario")
    /** The trial end whose day-5 card was answered with "Keep it" (the card stays away for that trial). */
    /** The account's sessions from every device (AccountSync), one SessionEntry.encode() each, and whose they are. */
    val ACCOUNT_SESSIONS = androidx.datastore.preferences.core.stringSetPreferencesKey("account_sessions")
    val ACCOUNT_SESSIONS_OF = androidx.datastore.preferences.core.stringPreferencesKey("account_sessions_of")
    /** The shared settings this phone and the account last agreed on (SharedSettings.encode). */
    /** A lower weekly goal waiting for its Monday: "3|2026-12-21", 0 for None (GoalChange). */
    val WEEKLY_GOAL_NEXT = androidx.datastore.preferences.core.stringPreferencesKey("weekly_goal_next")
    val SETTINGS_AGREED = androidx.datastore.preferences.core.stringPreferencesKey("settings_agreed")
    /** When L.White last said "Add a friend to your Pack?" (at most once a week). */
    val PACK_ASKED_AT = androidx.datastore.preferences.core.longPreferencesKey("pack_asked_at")
    val TRIAL_CARD_DONE = androidx.datastore.preferences.core.longPreferencesKey("trial_card_done")
    /** The trial end the reminder notification was posted for (posted once per free week). */
    val TRIAL_REMINDED = androidx.datastore.preferences.core.longPreferencesKey("trial_reminded")
    /** The base plans' prices as Play last listed them (billing/Paywall.kt PlanPrices). */
    val PLAN_PRICES = androidx.datastore.preferences.core.stringPreferencesKey("plan_prices")
    /** 0.6, off by default: read the laptop's online status and per-device locked minutes (cloud/DeviceWatch.kt). */
    val DEVICE_STATUS = booleanPreferencesKey("device_status")
    // The weekly-goal screen: the week (Monday 00:00 local, epoch ms) waiting to be celebrated, and the last one shown.
    val GOAL_PENDING = androidx.datastore.preferences.core.longPreferencesKey("goal_celebration_pending_week")
    val GOAL_CELEBRATED_WEEK = androidx.datastore.preferences.core.longPreferencesKey("goal_celebrated_week")
    // When the finish screen last asked Google Play for its review card (wall ms). Local only.
    val REVIEW_LAST = androidx.datastore.preferences.core.longPreferencesKey("review_last_launch_wall")
    // When we last called requestReviewFlow, success or failure (7-day rule).
    val REVIEW_ASKED = androidx.datastore.preferences.core.longPreferencesKey("review_last_ask_wall")
    // Debug builds only: the last session's watcher stats (PollStats.line()).
    val DEBUG_POLLS = androidx.datastore.preferences.core.stringPreferencesKey("debug_poll_stats")
    // The reflection's answer (0.6): up to 3 picks in tap order ("Study,Sleep") and the "something else" words.
    // Before 0.6 there was one pick, under OnboardingKeys.WHY; migrateOnboarding() moves it here.
    val WHY_PICKS = androidx.datastore.preferences.core.stringPreferencesKey("onboarding_whys")
    val WHY_CUSTOM = androidx.datastore.preferences.core.stringPreferencesKey("onboarding_why_custom")
    // Billing (0.6): the server's last /config/paywall/enabled, and the last /entitlements/$uid it sent for one
    // account (CachedEntitlement.encode: the uid's SHA-256 and the entitlement's fields; no token, nothing secret).
    val BILLING_SWITCH = booleanPreferencesKey("billing_switch")
    // Home (0.6): it was shown simple (before any session ended), and the one-time stats hint has been shown.
    /** 0.6 Home: how many tabs Home was last seen with (HomeGates06), and the last streak milestone announced. */
    val HOME06_STREAK_SEEN = intPreferencesKey("home06_streak_seen")
    /** 0.6: Progress's weekly-goal question was answered (a goal or Not now): it isn't asked again. */
    val GOAL06_ASKED = androidx.datastore.preferences.core.booleanPreferencesKey("goal06_asked")
    /** 0.6: Home's one-time phone-maker nudge was opened or put off. */
    // When the phone-maker page last opened by itself (wall ms): PhoneMaker.pageDue.
    val MAKER_PAGE_SHOWN = androidx.datastore.preferences.core.longPreferencesKey("maker_page_shown_wall")
    val MAKER_NUDGE_DONE = androidx.datastore.preferences.core.booleanPreferencesKey("maker_nudge_done")
    val ENTITLEMENT_CACHE = androidx.datastore.preferences.core.stringPreferencesKey("entitlement_cache")
}

/** The reflection's answer as stored, the pre-0.6 single pick included until it is migrated. */
fun Preferences.whyAnswer(): com.lockin.android.domain.WhyAnswer =
    com.lockin.android.domain.WhyAnswer.read(this[AppKeys.WHY_PICKS], this[OnboardingKeys.WHY], this[AppKeys.WHY_CUSTOM])
        .copy(goal = com.lockin.android.domain.Goal.decode(this[OnboardingKeys.GOALS]).firstOrNull())

/**
 * Once per install, harmless to repeat: the pre-0.6 single pick becomes the first of the new list. With no pick
 * nothing is written, so there's no "for:" line.
 */
fun MutablePreferences.migrateOnboarding() {
    val legacy = this[OnboardingKeys.WHY] ?: return
    if (this[AppKeys.WHY_PICKS] == null) {
        this[AppKeys.WHY_PICKS] = com.lockin.android.domain.WhyAnswer.encode(com.lockin.android.domain.WhyAnswer.decodePicks(legacy))
    }
    remove(OnboardingKeys.WHY)
}

/**
 * The sessions saved on this phone: history, reboot gaps, the unseen done screen, old spike-era records and the
 * upload marks. Settings, the blocklist, the first-run answers, bail-out use (so clearing can't hand back today's
 * bail-out) and a running session all stay.
 */
fun MutablePreferences.clearSavedSessions() {
    remove(Keys.LOG)
    remove(Keys.GAPS)
    remove(Keys.ENDED)
    remove(Keys.BROKEN)
    remove(Keys.DONE_PENDING)
    remove(com.lockin.android.cloud.UPLOADED)
}

/** After the account is deleted: "clear them" clears the saved sessions, "keep them" changes nothing. */
fun MutablePreferences.afterAccountDeleted(clearSessions: Boolean) {
    if (clearSessions) clearSavedSessions()
    // The deleted account's last entitlement speaks for no one now.
    remove(AppKeys.ENTITLEMENT_CACHE)
}

/** A session that is running in this boot: its deadline (elapsedRealtime) and the length the user chose. */
data class LiveSession(
    val deadline: Long,
    val lengthMs: Long,
    val fuseEnd: Long? = null,
    val fuseMs: Long = FUSE_MS,
    val timeScale: Double = 1.0,
    val fuseScale: Double = 1.0,
    val startedWall: Long? = null,
    /** Another device's session, followed here. */
    val followed: Boolean = false,
    /** The fuse is on the account (the rules hold it: no "keep going"), and whether this phone lit it. */
    val fuseShared: Boolean = false,
    val fuseByMe: Boolean = false,
    /** A bail-out here would go to the account (a v2 shared session): it can't be taken back. */
    val sharedBail: Boolean = false,
    /** This start joined the account's running session, started on a "pc" or a "phone". */
    val joinedFrom: String? = null,
    /** Where a followed session was started: "pc" or "phone" (null: started here). */
    val from: String? = null,
    /** Another device switched the session off on the account before its end; it still runs here. */
    val stoppedElsewhere: Boolean = false,
)

/**
 * The running session, or null. A deadline saved in an earlier boot means nothing until reconcile has moved it to
 * this one, so it doesn't count as running yet.
 */
fun Preferences.liveSession(bootCount: Int, now: Long): LiveSession? {
    if (this[Keys.BOOT_COUNT] != bootCount) return null
    val deadline = this[Keys.DEADLINE] ?: return null
    if (deadline <= now) return null
    return LiveSession(
        deadline, this[Keys.LENGTH_MS] ?: SESSION_MS, this[Keys.FUSE_END], this[Keys.FUSE_MS] ?: FUSE_MS,
        this[Keys.TIME_SCALE] ?: 1.0, this[Keys.FUSE_SCALE] ?: 1.0, this[Keys.STARTED_WALL],
        followed = this[Keys.SHARED_ROLE] == com.lockin.android.ROLE_FOLLOWER,
        fuseShared = this[Keys.FUSE_SHARED] == true,
        fuseByMe = this[Keys.FUSE_BY_ME] == true,
        sharedBail = this[Keys.SHARED_ID] != null && this[Keys.SHARED_V2] == true && this[Keys.SHARED_STOPPED] != true,
        joinedFrom = this[Keys.JOINED_FROM],
        from = this[Keys.SHARED_FROM]?.takeIf { this[Keys.SHARED_ROLE] == com.lockin.android.ROLE_FOLLOWER },
        stoppedElsewhere = this[Keys.SHARED_STOPPED] == true,
    )
}

/** The account's records from every device; empty when signed out. */
fun Preferences.accountSessions(): List<SessionEntry> = (this[AppKeys.ACCOUNT_SESSIONS] ?: emptySet()).mapNotNull { SessionEntry.decode(it) }

/** Every session on every device, each once: what the week, the streak, the goal and the recap count (SYNC_SPEC 2). */
fun Preferences.accountLog(): List<SessionEntry> = com.lockin.android.domain.AccountLog.merge(sessionLog(), accountSessions())

/** Every session finished on this phone. What the account did is [accountLog]. */
fun Preferences.sessionLog(): List<SessionEntry> = (this[Keys.LOG] ?: emptySet()).mapNotNull { SessionEntry.decode(it) }

object AppPrefs {
    suspend fun afterAccountDeleted(context: Context, clearSessions: Boolean) =
        context.store.edit { it.afterAccountDeleted(clearSessions) }

    /** The finish screen's "done": seen, and the weekly-goal screen queued if this session reached the goal. */
    suspend fun dismissFinish(context: Context, celebrateWeek: Long?) = context.store.edit {
        it.remove(Keys.DONE_PENDING)
        if (celebrateWeek != null) {
            it[AppKeys.GOAL_PENDING] = celebrateWeek
            it[AppKeys.GOAL_CELEBRATED_WEEK] = celebrateWeek
        }
    }

    suspend fun dismissGoal(context: Context) = context.store.edit { it.remove(AppKeys.GOAL_PENDING) }

    suspend fun setReviewLaunched(context: Context, wall: Long) = context.store.edit { it[AppKeys.REVIEW_LAST] = wall }
    suspend fun setReviewAsked(context: Context, wall: Long) = context.store.edit { it[AppKeys.REVIEW_ASKED] = wall }

    suspend fun setDebugPolls(context: Context, line: String) = context.store.edit { it[AppKeys.DEBUG_POLLS] = line }

    suspend fun setShowParrot(context: Context, show: Boolean) = context.store.edit { it[AppKeys.SHOW_PARROT] = show }


    suspend fun setOnboardingStep(context: Context, step: String) = context.store.edit { it[AppKeys.ONBOARDING_STEP] = step }

    suspend fun setDemoMode(context: Context, on: Boolean) = context.store.edit { it[AppKeys.DEMO_MODE] = on }
    suspend fun setDeviceStatus(context: Context, on: Boolean) = context.store.edit { it[AppKeys.DEVICE_STATUS] = on }
    suspend fun setFakeBilling(context: Context, on: Boolean) = context.store.edit { it[AppKeys.FAKE_BILLING] = on }
    suspend fun setFakeBillingScenario(context: Context, name: String) = context.store.edit { it[AppKeys.FAKE_BILLING_SCENARIO] = name }
    suspend fun setPackAsked(context: Context, at: Long) = context.store.edit { it[AppKeys.PACK_ASKED_AT] = at }
    suspend fun setTrialCardDone(context: Context, trialEndsAt: Long) = context.store.edit { it[AppKeys.TRIAL_CARD_DONE] = trialEndsAt }

    suspend fun setShortFuse(context: Context, on: Boolean) = context.store.edit { it[AppKeys.DEBUG_SHORT_FUSE] = on }

    suspend fun setHome06StreakSeen(context: Context, days: Int) = context.store.edit { it[AppKeys.HOME06_STREAK_SEEN] = days }

    suspend fun setMakerPageShown(context: Context, wall: Long) = context.store.edit { it[AppKeys.MAKER_PAGE_SHOWN] = wall }

    suspend fun setMakerNudgeDone(context: Context) = context.store.edit { it[AppKeys.MAKER_NUDGE_DONE] = true }

    /** Progress's goal question answered: [goal] picked, or null for Not now. Either way it isn't asked again. */
    suspend fun answerGoal06(context: Context, goal: com.lockin.android.domain.WeeklyGoal?) {
        if (goal != null) setGoal(context, goal)
        context.store.edit { it[AppKeys.GOAL06_ASKED] = true }
    }

    /**
     * The goal picked on You: null is None. Higher starts now; lower, or None, waits for next Monday (GoalChange).
     * cloud/AccountSync sends it; picking one answers the question too.
     */
    suspend fun pickGoal(context: Context, goal: com.lockin.android.domain.WeeklyGoal?, today: java.time.LocalDate = java.time.LocalDate.now()) =
        context.store.edit {
            val now = com.lockin.android.domain.GoalChange.due(it.weeklyGoal(), today)
            it.putGoal(com.lockin.android.domain.GoalChange.pick(now, goal?.sessions, today))
            it[AppKeys.GOAL06_ASKED] = true
        }

    suspend fun setLastLength(context: Context, minutes: Int) = context.store.edit { it[AppKeys.LAST_LENGTH_MIN] = minutes }

    // The first-run answers: hours a day, the why picks and words, the weekly goal. Local only.

    suspend fun migrateOnboarding(context: Context) = context.store.edit { it.migrateOnboarding() }

    suspend fun setBaseline(context: Context, option: com.lockin.android.domain.BaselineOption) =
        context.store.edit { it[OnboardingKeys.BASELINE_HOURS] = option.hours }

    suspend fun setWhyPicks(context: Context, picks: List<com.lockin.android.domain.Why>) = context.store.edit {
        it[AppKeys.WHY_PICKS] = com.lockin.android.domain.WhyAnswer.encode(picks)
        it.remove(OnboardingKeys.WHY)
    }

    /** A chip tap, read and written in one edit so quick taps never lose one. */
    suspend fun toggleWhy(context: Context, why: com.lockin.android.domain.Why) = context.store.edit {
        val now = it.whyAnswer().picks
        it[AppKeys.WHY_PICKS] = com.lockin.android.domain.WhyAnswer.encode(com.lockin.android.domain.WhyAnswer.toggle(now, why))
        it.remove(OnboardingKeys.WHY)
    }

    suspend fun setWhyCustom(context: Context, text: String) =
        context.store.edit { it[AppKeys.WHY_CUSTOM] = com.lockin.android.domain.WhyAnswer.cleanCustom(text) }

    /** Asked before any goal was set (the first run, the 0.6 question): it starts now. */
    suspend fun setGoal(context: Context, goal: com.lockin.android.domain.WeeklyGoal) =
        context.store.edit { it.putGoal(com.lockin.android.domain.GoalChange.Goal(goal.sessions, null)) }
}

/** The weekly goal as kept, with a lower one waiting for its Monday (GoalChange.due gives the one that counts). */
fun androidx.datastore.preferences.core.Preferences.weeklyGoal(): com.lockin.android.domain.GoalChange.Goal =
    com.lockin.android.domain.GoalChange.Goal(this[OnboardingKeys.WEEKLY_GOAL], com.lockin.android.domain.GoalChange.decode(this[AppKeys.WEEKLY_GOAL_NEXT]))

fun androidx.datastore.preferences.core.MutablePreferences.putGoal(goal: com.lockin.android.domain.GoalChange.Goal) {
    if (goal.sessions == null) remove(OnboardingKeys.WEEKLY_GOAL) else this[OnboardingKeys.WEEKLY_GOAL] = goal.sessions
    val next = com.lockin.android.domain.GoalChange.encode(goal.next)
    if (next == null) remove(AppKeys.WEEKLY_GOAL_NEXT) else this[AppKeys.WEEKLY_GOAL_NEXT] = next
}

/**
 * Today's date, looked at again every minute, so a goal waiting for Monday starts while the app is open. For the
 * app's own scope (cloud/AccountSync), never a screen: under a test's clock its wait would run for ever.
 */
val today: kotlinx.coroutines.flow.Flow<java.time.LocalDate> = kotlinx.coroutines.flow.flow {
    while (true) {
        emit(java.time.LocalDate.now())
        kotlinx.coroutines.delay(60_000)
    }
}.distinctUntilChanged()
