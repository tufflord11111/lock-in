package com.lockin.android.qa

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import com.lockin.android.billing.FakeBilling
import com.lockin.android.billing.FreeWeekScreen
import com.lockin.android.billing.OfferScreen
import com.lockin.android.billing.OfferWeek
import com.lockin.android.billing.PaywallActions
import com.lockin.android.billing.PaywallCopy
import com.lockin.android.billing.Plan
import com.lockin.android.domain.AutoLock
import com.lockin.android.domain.FirstWait
import com.lockin.android.domain.Goal
import com.lockin.android.domain.LaptopTime
import com.lockin.android.domain.Schedule
import com.lockin.android.domain.TimeApp
import com.lockin.android.domain.TriedBefore
import com.lockin.android.domain.V2Plan
import com.lockin.android.domain.WeekNumber
import com.lockin.android.domain.WhenLost
import com.lockin.android.onboarding.*
import com.lockin.android.ui.LocalBack
import com.lockin.android.ui.paperGrid
import java.time.ZoneId
import java.time.ZonedDateTime

/** Every Onboarding V2 screen with made-up answers: read by the accessibility audit and by the gallery. */
object OnboardingV2Shots {
    /** [at]: the moment to draw, ms after it opens, for a screen that plays something once (null: settled). */
    class Shot(val id: String, val title: String, val note: String, val back: Boolean = true, val at: Long? = null, val content: @Composable () -> Unit)

    /** As AppNav draws it: on the paper, with Back. */
    @Composable fun Framed(s: Shot) = CompositionLocalProvider(
        LocalBack provides (if (s.back) ({}) else null),
        com.lockin.android.onboarding.LocalFirstRunSteps provides com.lockin.android.ui.firstRunSteps(com.lockin.android.ui.BILLING_FIRST_RUN_ORDER),
    ) {
        Box(Modifier.fillMaxSize().paperGrid()) { s.content() }
    }

    private val own = Schedule("first-run-own", setOf(6, 7), 9 * 60, 11 * 60)
    private val evening = ZonedDateTime.of(2026, 12, 14, 19, 0, 0, 0, ZoneId.of("Asia/Singapore"))
    private val plan = V2Plan.schedules(setOf(AutoLock.Night, AutoLock.Focus), emptyList(), V2Plan.BEDTIME, V2Plan.WAKE)

    /** Fri 11 Dec 2026, 16:52 in Singapore. */
    private val FRIDAY = ZonedDateTime.of(2026, 12, 11, 16, 52, 0, 0, ZoneId.of("Asia/Singapore")).toInstant().toEpochMilli()
    private val NO_ACTIONS = PaywallActions({}, {}, {}, {}, {}, {})
    private val offers = listOf(
        com.lockin.android.billing.Offer("yearly", null, "y", FakeBilling.YEARLY),
        com.lockin.android.billing.Offer("yearly", "trial-7d", "yt", FakeBilling.YEARLY, 7),
        com.lockin.android.billing.Offer("monthly", null, "m", FakeBilling.MONTHLY),
        com.lockin.android.billing.Offer("monthly", "trial-7d", "mt", FakeBilling.MONTHLY, 7),
    )

    @Composable private fun Offer17(plan: Plan, used: Boolean) = OfferScreen(
        OfferWeek(WeekNumber(34, true), "studying"), PaywallCopy.build(offers, used, plan, java.util.Locale("en", "SG")),
        loading = false, busy = false, message = null, showParrot = true, actions = NO_ACTIONS, onClose = {}, now = FRIDAY,
    )

    /** The sheet's contents at the foot of the screen, as the sheet shows them (a real sheet is its own window). */
    @Composable private fun Sheet(f: com.lockin.android.domain.ProFeature) = androidx.compose.foundation.layout.Box(
        androidx.compose.ui.Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color(0x52000000)), contentAlignment = androidx.compose.ui.Alignment.BottomCenter,
    ) {
        androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.background(com.lockin.android.ui.theme.Ink.card).padding(top = 24.dp)) {
            com.lockin.android.billing.UpgradeSheetContent(f, {}, {})
        }
    }

    @Composable private fun FreePlan() = com.lockin.android.main.PlanScreen(
        blockedLabels = listOf("TikTok", "YouTube", "Instagram"), onBlocklist = {},
        schedules = listOf(
            com.lockin.android.domain.Schedule("n", (1..7).toSet(), 23 * 60 + 30, 7 * 60, true),
            com.lockin.android.domain.Schedule("f", (1..5).toSet(), 14 * 60, 16 * 60, true),
        ),
        is24h = false, canExact = true, onSchedule = {}, onToggleSchedule = { _, _ -> }, onAllowExact = {},
        groups = emptyList(), groupSize = { 0 },
        apps = listOf(com.lockin.android.main.LimitItem("t", "TikTok", com.lockin.android.domain.LimitRule(30, setOf("t")), com.lockin.android.domain.LimitRule(30, setOf("t")), 10)),
        canWatch = true, browserTip = null, onLimit = {}, onGroupApps = {}, onAddApp = {}, onPermissions = {},
        free = true, appsNote = com.lockin.android.domain.FreeCopy.appsNote(5, listOf("TikTok", "YouTube", "Instagram")),
    )

    @Composable private fun FreeProgress() = com.lockin.android.main.YouScreen(
        profile = com.lockin.android.main.Profile(initial = "M"), links = com.lockin.android.main.YouLinks({}, {}),
        streak = "3-day streak", bars = emptyList(), weekTotal = "", goal = "", bailOuts = com.lockin.android.domain.ProgressModel.bailOuts(1),
        limits = com.lockin.android.domain.TodayModel(0, 0, 0, emptyList(), emptyList()), label = { it }, days = emptyList(), onWeekPro = {},
    )

    val all: List<Shot> = listOf(
        Shot("welcome", "1. Welcome", "The parrot flies in. The first screen: nothing to go back to.", back = false) {
            Welcome06Screen(showParrot = true, onStart = {}, onSignIn = {})
        },
        Shot("goal", "2. Goal", "Pick any; the first pick is said back later.") { GoalScreenV2(listOf(Goal.Studying, Goal.Sleep), 1, {}, {}) },
        Shot("apps", "3. Apps", "Picks that are on this phone go on the block list.") {
            TimeAppsScreen(setOf(TimeApp.TikTok, TimeApp.YouTube), 2, {}, {})
        },
        Shot("real-number", "4. Real number?", "Usage access is asked for here, only if wanted.") { RealNumberScreen(null, 4, {}, {}) },
        Shot("guess", "4b. I'll guess", "1 to 12 hours a day, in half hours.") { RealNumberScreen(3.0, 4, {}, {}, startGuessing = true) },
        Shot("your-number-measured", "5. Your number (measured)", "Last 7 days, measured on this phone, with the top three apps.") {
            YourNumberScreen(WeekNumber(34, true), listOf("TikTok" to 662L, "YouTube" to 415L, "Instagram" to 300L), 5) {}
        },
        Shot("your-number-estimate", "5. Your number (estimate)", "From the guess: no app numbers.") { YourNumberScreen(WeekNumber(21, false), emptyList(), 5) {} },
        Shot("when", "6. When", "One answer.") { WhenLostScreen(WhenLost.Night, 6, {}, {}) },
        Shot("quiet-hours", "7. Quiet hours", "Tap a time to change it.") { QuietHoursScreen(V2Plan.BEDTIME, V2Plan.WAKE, false, true, 7, {}, {}, {}) },
        Shot("laptop", "8. Laptop", "\"No, just my phone\" stands alone and hides later laptop lines.") { LaptopTimeScreen(setOf(LaptopTime.Video), 8, {}, {}) },
        Shot("tried", "9. Tried before", "Pick any.") { TriedBeforeScreen(setOf(TriedBefore.Wellbeing), 9, {}, {}) },
        Shot("one-lock", "10a. One lock", "With a laptop.") { OneLockScreen(laptop = true, showParrot = true, progressStep = 10) {} },
        Shot("one-lock-phone", "10a. One lock (no laptop)", "\"No, just my phone\": no laptop line or picture.") { OneLockScreen(laptop = false, showParrot = true, progressStep = 10) {} },
        Shot("follow-through", "10b. Follow through", "Two cards. The first line answers \"What have you tried before?\".") { FollowThroughScreen(TriedBefore.Wellbeing, 11) {} },
        Shot("first-wait", "11. First wait", "10, 30 or 60 seconds, outside sessions.") { FirstWaitScreen(FirstWait.Firm, 12, {}, {}) },
        Shot("auto-lock", "12. Turn on by itself", "Night is already picked, and Focus time for \"While studying or working\".") {
            AutoLockScreen(setOf(AutoLock.Night, AutoLock.Focus), WhenLost.Working, listOf(own), V2Plan.BEDTIME, V2Plan.WAKE, false, 13, {}, {}, {}, {})
        },
        Shot("auto-lock-morning", "12. Turn on by itself (mornings)", "\"First thing in the morning\": a morning lock, from when the night lock ends.") {
            AutoLockScreen(setOf(AutoLock.Night, AutoLock.Morning), WhenLost.Morning, emptyList(), V2Plan.BEDTIME, V2Plan.WAKE, false, 13, {}, {}, {}, {})
        },
        Shot("plan-ready", "13. Your plan", "The next schedule first; Edit opens the block list.") {
            PlanReadyScreen(V2Plan.steps(plan, Goal.Studying, evening, false, exact = true), listOf("TikTok", "YouTube", "Instagram"), 14, {}, {})
        },
        Shot("plan-ready-tap", "13. Your plan (no exact alarms)", "Android 12+ without \"Alarms & reminders\": a notification to tap.") {
            PlanReadyScreen(V2Plan.steps(plan, Goal.Studying, evening, false, exact = false), listOf("TikTok", "YouTube", "Instagram"), 14, {}, {})
        },
        Shot("official", "14. Make it official", "Held, then the parrot hops.") { OfficialScreen("studying", true, 15) {} },
        Shot("permissions", "15. Permissions", "Next waits for the first two.") {
            Permissions06Content(
                listOf("TikTok", "YouTube"), com.lockin.android.Grants(usage = true, overlay = false, notifications = false), 16,
                SwitchActions({}, {}, {}), {}, trialReminder = true,
            )
        },
        Shot("permissions-alarms", "15. Permissions (a schedule picked)", "Android 12+: Alarms & reminders, optional.") {
            Permissions06Content(
                listOf("TikTok", "YouTube"), com.lockin.android.Grants(usage = true, overlay = true, notifications = true), 16,
                SwitchActions({}, {}, {}), {}, trialReminder = true, alarms = false,
            )
        },
        Shot("free-week", "16. How your free week works", "Only when Play offers a free week that isn't used. Dates for a start on Fri 11 Dec 2026.") {
            FreeWeekScreen(setOf(Plan.MONTHLY, Plan.YEARLY), 17, now = FRIDAY) {}
        },
        Shot("offer", "17. The offer", "Monthly first, yearly picked; the X goes on without a plan.", back = false) { Offer17(Plan.YEARLY, used = false) },
        Shot("offer-monthly", "17. The offer (monthly picked)", "Monthly's own free week.", back = false) { Offer17(Plan.MONTHLY, used = false) },
        Shot("offer-no-trial", "17. The offer (free week used)", "No free week promised: Subscribe, and what's charged today.", back = false) { Offer17(Plan.YEARLY, used = true) },
        Shot("account", "18. Create your account", "Skipped when already signed in.") { com.lockin.android.onboarding.AccountStepScreen(true, 20, {}, {}, {}) },
        Shot("account-phone-only", "18. Create your account (no laptop)", "The laptop half goes after \"No, just my phone\".") { com.lockin.android.onboarding.AccountStepScreen(false, 20, {}, {}, {}) },
        Shot("first-session", "19. Do your first one now.", "The same hold button as Home.") {
            com.lockin.android.onboarding.FirstSession06Screen(listOf("TikTok", "YouTube", "Instagram"), 25, true, 21, {}, {})
        },
        Shot("free-first-session", "19. First session, after the X", "What's free, and that the schedules just made are paused.") {
            com.lockin.android.onboarding.FirstSession06Screen(listOf("TikTok", "YouTube", "Instagram"), 25, true, 20, {}, {}, free = true, schedules = true)
        },
        Shot("free-sheet-session", "Free version: the upgrade sheet", "Only on a tapped Pro feature. Here: a second session on the same day.", back = false) { Sheet(com.lockin.android.domain.ProFeature.Session) },
        Shot("free-sheet-schedules", "Free version: the upgrade sheet (schedules)", "A tapped schedule.", back = false) { Sheet(com.lockin.android.domain.ProFeature.Schedules) },
        Shot("free-plan", "Free version: Plan", "Schedules and limits kept, marked paused; 3 of 5 apps blocked.", back = false) { FreePlan() },
        Shot("free-progress", "Free version: You", "Streak and sessions stay; the week is one Pro row.", back = false) { FreeProgress() },
        Shot("offer-prices-failed", "17. The offer (no prices)", "Play didn't answer: no prices are made up.", back = false) {
            OfferScreen(OfferWeek(WeekNumber(21, false), "studying"), PaywallCopy.build(emptyList(), false, Plan.YEARLY), false, false, null, true, NO_ACTIONS, {})
        },
    )
}
