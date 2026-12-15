package com.lockin.android.qa

import androidx.compose.runtime.Composable
import com.lockin.android.domain.FocusLengths
import com.lockin.android.main.Home06Screen
import com.lockin.android.main.Profile
import com.lockin.android.main.Tab
import com.lockin.android.main.Tabs
import com.lockin.android.qa.OnboardingV2Shots.Shot

/** Phase 2's screens (Home, Plan, You) with made-up data, for the gallery (OnboardingV2GalleryTest, set "phase2"). */
object Phase2Shots {
    private val lengths = FocusLengths.presets(false)
    private val me = Profile(initial = "M")

    @Composable private fun Home(line: String? = null, minutes: Int = 25) = Tabs(Tab.Focus, onTab = {}) {
        Home06Screen(
            greeting = "Good evening", profile = me, onYou = {}, lengths = lengths, minutes = minutes, showParrot = true,
            onMinutes = {}, onStart = {}, canStart = true, onPickApps = {}, line = line,
        )
    }

    @Composable private fun You(phone: com.lockin.android.main.PhoneTime, free: Boolean = false, goal: Boolean = false) {
        val monday = java.time.LocalDate.of(2026, 12, 14)
        com.lockin.android.main.YouScreen(
            profile = me, links = com.lockin.android.main.YouLinks({}, {}, if (free) ({}) else null), streak = "3-day streak",
            bars = (0L..6L).map { com.lockin.android.domain.WeekBars.Bar(monday.plusDays(it), listOf(25L, 50, 25, 0, 0, 0, 0)[it.toInt()], future = it > 2) },
            weekTotal = "1 h 40 min", goal = com.lockin.android.domain.ProgressModel.goal(3, 5), bailOuts = com.lockin.android.domain.ProgressModel.bailOuts(1),
            limits = com.lockin.android.domain.TodayModel(0, 0, 0, emptyList(), emptyList()), label = { it }, days = emptyList(),
            onWeekPro = if (free) ({}) else null, onGoal = if (goal) ({}) else null, phone = phone,
        )
    }

    @Composable private fun Plan(free: Boolean = false, empty: Boolean = false) = Tabs(Tab.Plan, onTab = {}) {
        val all = if (empty) emptyList() else listOf(
            com.lockin.android.domain.Schedule("first-run-night", (1..7).toSet(), 22 * 60 + 30, 7 * 60),
            com.lockin.android.domain.Schedule("mine", (1..5).toSet(), 9 * 60, 10 * 60),
            com.lockin.android.domain.Schedule("eve", setOf(1, 3), 19 * 60, 20 * 60),
        )
        val now = java.time.ZonedDateTime.of(2026, 12, 14, 9, 30, 0, 0, java.time.ZoneId.of("Asia/Singapore"))
        com.lockin.android.main.PlanScreen(
            blockedLabels = listOf("TikTok", "Instagram", "YouTube"), onBlocklist = {}, schedules = all, is24h = false, canExact = true,
            onSchedule = {}, onToggleSchedule = { _, _ -> }, onAllowExact = {}, groups = emptyList(), groupSize = { 0 }, apps = emptyList(),
            canWatch = true, browserTip = null, onLimit = {}, onGroupApps = {}, onAddApp = {}, onPermissions = {}, free = free,
            today = com.lockin.android.domain.TodayPlan.rows(all, now, false),
        )
    }

    val all = listOf(
        Shot("home", "Home", "At rest: tap, pet or drag him.", back = false) { Home() },
        Shot("home-custom", "Home: a length of your own", "Set behind the +, shown in its box.", back = false) { Home(minutes = 40) },
        Shot("home-walk", "Home: he walks over", "On opening the app.", back = false, at = 1_300) { Home("Night lock at 11:30. A quick 25 first?") },
        Shot("home-speaks", "Home: he says one line", "For 5 seconds, then he walks back.", back = false, at = 4_000) { Home("Night lock at 11:30. A quick 25 first?") },
        Shot("home-speaks-goal", "Home: the goal line", "With no schedule in the next 12 hours.", back = false, at = 4_000) { Home("2 sessions to your goal!") },
        Shot("home-walk-back", "Home: he walks back", "Then he can be touched again.", back = false, at = 7_800) { Home("2 sessions to your goal!") },
        Shot("plan", "Plan", "Today first: last night's, now, next, tonight.", back = false) { Plan() },
        Shot("plan-empty", "Plan: nothing today", "No schedules yet.", back = false) { Plan(empty = true) },
        Shot("plan-free", "Plan: the free version", "Schedules are kept, marked Paused — Pro.", back = false) { Plan(free = true) },
        Shot("you", "You", "From the photo on Home. Example numbers.") { You(com.lockin.android.main.PhoneTime(1_230)) },
        Shot("you-no-access", "You: usage access is off", "The phone time row opens the switch.") { You(com.lockin.android.main.PhoneTime(turnOn = {})) },
        Shot("you-goal", "You: the goal question", "Once, from the third session.") { You(com.lockin.android.main.PhoneTime(1_230), goal = true) },
        Shot("you-free", "You: the free version", "The week is one Pro row. Subscription shows with billing on.") { You(com.lockin.android.main.PhoneTime(1_230), free = true) },
    )
}
