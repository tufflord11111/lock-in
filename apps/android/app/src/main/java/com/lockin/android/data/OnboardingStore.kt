package com.lockin.android.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.lockin.android.Keys
import androidx.datastore.preferences.core.Preferences
import com.lockin.android.domain.AutoLock
import com.lockin.android.domain.BaselineOption
import com.lockin.android.domain.FirstWait
import com.lockin.android.domain.Goal
import com.lockin.android.domain.LaptopTime
import com.lockin.android.domain.MeasuredWeek
import com.lockin.android.domain.Schedule
import com.lockin.android.domain.ScheduleMath
import com.lockin.android.domain.TimeApp
import com.lockin.android.domain.TriedBefore
import com.lockin.android.domain.V2Plan
import com.lockin.android.domain.WhenLost
import com.lockin.android.domain.WeeklyGoal
import com.lockin.android.domain.Why
import com.lockin.android.store
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** First-run answers. Local only: none of this is written to Firebase. */
object OnboardingKeys {
    val BASELINE_HOURS = doublePreferencesKey("onboarding_baseline_hours")
    /** Before 0.6: the one pick. Read only for migration (AppKeys.WHY_PICKS replaces it). */
    val WHY = stringPreferencesKey("onboarding_why")
    val WEEKLY_GOAL = intPreferencesKey("weekly_goal")
    val DONE = booleanPreferencesKey("onboarding_done")
    /** 0.6: "Where else does the time go?" (WhereElse names). Absent for anyone who onboarded before 0.6. */
    val WHERE_ELSE = androidx.datastore.preferences.core.stringSetPreferencesKey("onboarding_where_else")

    // Onboarding V2 (domain/OnboardingV2.kt): enum names, minutes after midnight, or the domain's own encoding.
    /** The goals in the order they were tapped; the first is the one said back. */
    val GOALS = stringPreferencesKey("v2_goals")
    val TIME_APPS = androidx.datastore.preferences.core.stringSetPreferencesKey("v2_time_apps")
    /** MeasuredWeek: last week's total and three biggest apps. Never leaves the phone. */
    val MEASURED = stringPreferencesKey("v2_measured_week")
    val WHEN = stringPreferencesKey("v2_when")
    val BEDTIME = intPreferencesKey("v2_bedtime")
    val WAKE = intPreferencesKey("v2_wake")
    val LAPTOP = androidx.datastore.preferences.core.stringSetPreferencesKey("v2_laptop")
    val TRIED = androidx.datastore.preferences.core.stringSetPreferencesKey("v2_tried")
    val WAIT = stringPreferencesKey("v2_wait")
    val AUTO = androidx.datastore.preferences.core.stringSetPreferencesKey("v2_auto")
    val AUTO_OWN = stringPreferencesKey("v2_auto_own")

    /** What "Run setup again" forgets: every answer, and that first run was finished. */
    val ALL = listOf<Preferences.Key<*>>(BASELINE_HOURS, DONE, WHERE_ELSE, GOALS, TIME_APPS, MEASURED, WHEN, BEDTIME, WAKE, LAPTOP, TRIED, WAIT, AUTO, AUTO_OWN)
}

data class OnboardingAnswers(
    val baseline: BaselineOption?,
    /** The answer as stored, hours a day: either flow's (0.6 stores 1, 2, 3, 4 or 5). Null: not answered. */
    val baselineHours: Double? = baseline?.hours,
    val why: com.lockin.android.domain.WhyAnswer,
    val goal: WeeklyGoal?,
    val blocklist: Set<String>,
    val done: Boolean,
    /** Before V2 "Where else", since V2 the laptop question: whether lines about a laptop fit. */
    val usesLaptop: Boolean = true,
    val v2: V2Answers = V2Answers(),
)

/** Onboarding V2's answers as stored; an unanswered question is null or empty. */
data class V2Answers(
    val goals: List<Goal> = emptyList(),
    val apps: Set<TimeApp> = emptySet(),
    val measured: MeasuredWeek? = null,
    val whenLost: WhenLost? = null,
    val bedtime: Int = V2Plan.BEDTIME,
    val wake: Int = V2Plan.WAKE,
    val laptop: Set<LaptopTime> = emptySet(),
    val tried: Set<TriedBefore> = emptySet(),
    val wait: FirstWait? = null,
    val auto: Set<AutoLock> = setOf(AutoLock.Night),
    val own: List<Schedule> = emptyList(),
) {
    val schedules: List<Schedule> get() = V2Plan.schedules(auto, own, bedtime, wake)
}

fun Preferences.v2Answers() = V2Answers(
    goals = Goal.decode(this[OnboardingKeys.GOALS]),
    apps = TimeApp.decode(this[OnboardingKeys.TIME_APPS]),
    measured = MeasuredWeek.decode(this[OnboardingKeys.MEASURED]),
    whenLost = WhenLost.of(this[OnboardingKeys.WHEN]),
    bedtime = this[OnboardingKeys.BEDTIME] ?: V2Plan.BEDTIME,
    wake = this[OnboardingKeys.WAKE] ?: V2Plan.WAKE,
    laptop = LaptopTime.decode(this[OnboardingKeys.LAPTOP]),
    tried = TriedBefore.decode(this[OnboardingKeys.TRIED]),
    wait = FirstWait.of(this[OnboardingKeys.WAIT]),
    auto = AutoLock.decode(this[OnboardingKeys.AUTO], WhenLost.of(this[OnboardingKeys.WHEN])),
    own = ScheduleMath.decode(this[OnboardingKeys.AUTO_OWN]),
)

class OnboardingStore(private val context: Context) {

    val answers: Flow<OnboardingAnswers> = context.store.data.map { p ->
        OnboardingAnswers(
            baseline = BaselineOption.forHours(p[OnboardingKeys.BASELINE_HOURS]),
            baselineHours = p[OnboardingKeys.BASELINE_HOURS],
            why = p.whyAnswer(),
            // The goal that counts today: a lower one waiting starts on its Monday (looked at whenever anything kept changes;
            // signed in, cloud/AccountSync writes it down on the day).
            goal = WeeklyGoal.forSessions(com.lockin.android.domain.GoalChange.due(p.weeklyGoal(), java.time.LocalDate.now()).sessions),
            blocklist = p[Keys.BLOCKLIST] ?: emptySet(),
            done = p[OnboardingKeys.DONE] ?: false,
            usesLaptop = p.v2Answers().laptop.let { if (it.isEmpty()) com.lockin.android.domain.WhereElse.laptop(p[OnboardingKeys.WHERE_ELSE]) else LaptopTime.No !in it },
            v2 = p.v2Answers(),
        )
    }

    suspend fun setBaseline(option: BaselineOption) = AppPrefs.setBaseline(context, option)

    suspend fun setWhyPicks(picks: List<Why>) = AppPrefs.setWhyPicks(context, picks)

    suspend fun toggleWhy(why: Why) = AppPrefs.toggleWhy(context, why)

    suspend fun setWhyCustom(text: String) = AppPrefs.setWhyCustom(context, text)

    suspend fun setGoal(goal: WeeklyGoal) = AppPrefs.setGoal(context, goal)

    suspend fun toggleBlocked(packageName: String) = context.store.edit {
        val set = it[Keys.BLOCKLIST] ?: emptySet()
        val never = com.lockin.android.SystemApps.unblockable(context)
        it[Keys.BLOCKLIST] = when {
            packageName in set -> set - packageName
            packageName in never -> set
            else -> set + packageName
        }
        // Added during a free session with room: blocked in it at once, like any other.
        val free = it[Keys.FREE_APPS]
        if (free != null && packageName !in set && packageName !in never && com.lockin.android.domain.FreeMode.canAdd(free.size)) it[Keys.FREE_APPS] = free + packageName
    }

    // Onboarding V2. Each tap is one edit (read and written together), so quick taps never lose one.

    suspend fun toggleGoal(g: Goal) = context.store.edit {
        it[OnboardingKeys.GOALS] = Goal.encode(Goal.toggle(Goal.decode(it[OnboardingKeys.GOALS]), g))
    }

    suspend fun toggleTimeApp(t: TimeApp) = context.store.edit {
        it[OnboardingKeys.TIME_APPS] = (it[OnboardingKeys.TIME_APPS] ?: emptySet()).flip(t.name)
    }

    /** The picked apps that are on this phone go on the block list. True: the whole app list comes next. */
    suspend fun prefillApps(): Boolean {
        val facts = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.lockin.android.LaunchableApps.facts(context) }
        val never = com.lockin.android.SystemApps.unblockable(context)
        val installed = facts.map { it.pkg }.toSet()
        val games = com.lockin.android.domain.Groups.preset(com.lockin.android.domain.GroupKind.Games, facts, never)
        var picker = false
        context.store.edit {
            val picks = TimeApp.decode(it[OnboardingKeys.TIME_APPS])
            val list = TimeApp.prefill(it[Keys.BLOCKLIST] ?: emptySet(), picks, installed, games, never)
            it[Keys.BLOCKLIST] = list
            picker = TimeApp.needsPicker(picks, list)
        }
        return picker
    }

    suspend fun setMeasured(week: MeasuredWeek) = context.store.edit {
        it[OnboardingKeys.MEASURED] = week.encode()
        it[OnboardingKeys.BASELINE_HOURS] = week.totalMin / 60.0 / 7
    }

    /** A guess replaces a measured number: the two are never mixed. */
    suspend fun setGuess(hoursPerDay: Double) = context.store.edit {
        it.remove(OnboardingKeys.MEASURED)
        it[OnboardingKeys.BASELINE_HOURS] = hoursPerDay
    }

    suspend fun setWhen(w: WhenLost) = context.store.edit {
        val auto = it[OnboardingKeys.AUTO]
        if (auto != null) it[OnboardingKeys.AUTO] = AutoLock.swap(AutoLock.decode(auto), WhenLost.of(it[OnboardingKeys.WHEN]), w).map { x -> x.name }.toSet()
        it[OnboardingKeys.WHEN] = w.name
    }

    suspend fun setBedtime(min: Int) = context.store.edit { it[OnboardingKeys.BEDTIME] = min }

    suspend fun setWake(min: Int) = context.store.edit { it[OnboardingKeys.WAKE] = min }

    suspend fun toggleLaptop(t: LaptopTime) = context.store.edit {
        it[OnboardingKeys.LAPTOP] = LaptopTime.toggle(LaptopTime.decode(it[OnboardingKeys.LAPTOP]), t).map { l -> l.name }.toSet()
    }

    suspend fun toggleTried(t: TriedBefore) = context.store.edit {
        it[OnboardingKeys.TRIED] = (it[OnboardingKeys.TRIED] ?: emptySet()).flip(t.name)
    }

    suspend fun setWait(w: FirstWait) = context.store.edit { it[OnboardingKeys.WAIT] = w.name }

    suspend fun toggleAuto(a: AutoLock) = context.store.edit {
        it[OnboardingKeys.AUTO] = it.v2Answers().auto.map { x -> x.name }.toSet().flip(a.name)
    }

    /** "+ Add your own": the schedule editor's result, kept with the answers until the plan is made. */
    suspend fun addOwn(s: Schedule) = context.store.edit {
        val mine = s.copy(id = if (s.id.startsWith(V2Plan.PREFIX)) s.id else V2Plan.PREFIX + s.id)
        it[OnboardingKeys.AUTO_OWN] = ScheduleMath.encode(ScheduleMath.decode(it[OnboardingKeys.AUTO_OWN]).filter { o -> o.id != mine.id } + mine)
    }

    suspend fun removeOwn(id: String) = context.store.edit {
        it[OnboardingKeys.AUTO_OWN] = ScheduleMath.encode(ScheduleMath.decode(it[OnboardingKeys.AUTO_OWN]).filter { o -> o.id != id })
    }

    /**
     * The plan made real, once usage access and the overlay are on: the picked times become schedules, and the wait
     * becomes the pause before opening for every app on the block list. Safe to repeat: going back and changing an
     * answer replaces what this made.
     */
    suspend fun makePlan() {
        context.store.edit {
            val a = it.v2Answers()
            it[GuardKeys.SCHEDULES] = ScheduleMath.encode(V2Plan.merge(it.schedules(), a.schedules))
            val wait = a.wait
            if (wait != null) {
                val apps = (it[Keys.BLOCKLIST] ?: emptySet()).associateWith { wait.seconds }
                it[GuardKeys.PAUSE] = com.lockin.android.domain.PauseRules.encode(it.pauseSettings().copy(apps = apps))
            }
        }
        com.lockin.android.Alarms.register(context)
        com.lockin.android.Guard.ensure(context, "first run")
    }

    private fun Set<String>.flip(x: String): Set<String> = if (x in this) this - x else this + x

    /**
     * Debug only (Settings → Developer → Run setup again): first run from Welcome, with no answers. The account, the
     * block list, schedules, history and every setting stay; the plan made this time replaces the last one's schedules.
     */
    suspend fun restart() = context.store.edit {
        for (k in OnboardingKeys.ALL) it.remove(k)
        it.remove(AppKeys.ONBOARDING_STEP)
    }

    suspend fun finish() = context.store.edit { it[OnboardingKeys.DONE] = true }
}
