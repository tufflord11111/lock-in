package com.lockin.android.qa

import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.os.Looper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import com.lockin.android.BlockOverlay
import com.lockin.android.GuardOverlay
import com.lockin.android.billing.FakeBilling
import com.lockin.android.billing.NotebookSafeCopy
import com.lockin.android.billing.NotebookSafeScreen
import com.lockin.android.billing.Offer
import com.lockin.android.billing.PaywallActions
import com.lockin.android.billing.PaywallCopy
import com.lockin.android.billing.Plan
import com.lockin.android.billing.SubscriptionInfo
import com.lockin.android.billing.SubscriptionScreen
import com.lockin.android.billing.TrialCard
import com.lockin.android.billing.TrialReminder
import com.lockin.android.billing.TrialStartedScreen
import com.lockin.android.cloud.DeleteConfirm
import com.lockin.android.cloud.GoogleToken
import com.lockin.android.domain.BaselineOption
import com.lockin.android.domain.BrowserTip
import com.lockin.android.domain.FinishA
import com.lockin.android.domain.FinishKind
import com.lockin.android.domain.FocusLengths
import com.lockin.android.domain.Groups
import com.lockin.android.domain.GroupKind
import com.lockin.android.domain.LimitRule
import com.lockin.android.domain.LimitText
import com.lockin.android.domain.PauseRules
import com.lockin.android.domain.PhoneMaker
import com.lockin.android.domain.PickableApp
import com.lockin.android.domain.ProgressDay
import com.lockin.android.domain.ProgressRow
import com.lockin.android.domain.Schedule
import com.lockin.android.domain.SessionText
import com.lockin.android.domain.Status
import com.lockin.android.domain.TodayModel
import com.lockin.android.domain.TodayRow
import com.lockin.android.domain.WeekBars
import com.lockin.android.domain.WeekRecap
import com.lockin.android.domain.WeeklyGoal
import com.lockin.android.domain.Why
import com.lockin.android.domain.WhyAnswer
import com.lockin.android.main.AppChooserScreen
import com.lockin.android.main.BlocklistScreen
import com.lockin.android.main.CheckEmailScreen
import com.lockin.android.main.CreateAccountScreen
import com.lockin.android.main.DeleteAccountScreen
import com.lockin.android.main.ForgotPasswordScreen
import com.lockin.android.main.FuseScreen
import com.lockin.android.main.Home06Screen
import com.lockin.android.main.GoalScreen
import com.lockin.android.main.LicencesScreen
import com.lockin.android.main.LimitEditScreen
import com.lockin.android.main.LimitItem
import com.lockin.android.main.YouScreen
import com.lockin.android.main.RecapScreen
import com.lockin.android.main.ScheduleEditScreen
import com.lockin.android.main.SessionBar
import com.lockin.android.main.SettingsScreen
import com.lockin.android.main.SignInScreen
import com.lockin.android.main.Tab
import com.lockin.android.main.Tabs
import com.lockin.android.onboarding.LocalFirstRunSteps
import com.lockin.android.onboarding.PhoneSettingsScreen
import com.lockin.android.ui.paperGrid
import com.lockin.android.ui.theme.NotebookTheme
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSettings
import java.io.File
import java.time.LocalDate
import java.util.Locale
import com.lockin.android.main.PlanScreen as PlanTab

/**
 * The screen gallery: every screen and state of the app with fake data (no account, no Play, no server), drawn on a
 * 360 dp phone at text 1.0, and the key screens again at text 1.3. Runs only on request: a file `build/gallery-screens`
 * holding the output folder (docs/screens/build_gallery.py writes it, runs this and builds GALLERY.html), so the
 * normal suite never writes anything. Each capture appends a line to `shots.tsv` (order, flow, id, title, source,
 * note, files) and any cut-off text to `problems.txt`. Screens that scroll are captured twice: as opened, and scrolled
 * to the end.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GalleryScreensTest(private val id: String, private val config: String) {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    /** One entry on the board. [steps]: the first-run progress bar's length, when the screen shows it. */
    class Shot(
        val flow: String,
        val id: String,
        val title: String,
        val source: String,
        val note: String,
        val key: Boolean = false,
        val overlay: ((android.content.Context) -> () -> Unit)? = null,
        val action: (AndroidComposeTestRule<*, *>.() -> Unit)? = null,
        val content: @Composable () -> Unit = {},
    )

    companion object {
        private val CONFIGS = mapOf(
            "360-1.0" to ("w360dp-h740dp-xxhdpi" to 1.0f),
            "360-1.3" to ("w360dp-h740dp-xxhdpi" to 1.3f),
        )

        private const val YT = "com.google.android.youtube"
        private const val TT = "com.zhiliaoapp.musically"
        private const val IG = "com.instagram.android"
        private const val RD = "com.reddit.frontpage"

        /** The fake phone's launcher apps (package to label). */
        private val APPS = linkedMapOf(
            TT to "TikTok", YT to "YouTube", IG to "Instagram", "com.facebook.katana" to "Facebook",
            RD to "Reddit", "com.twitter.android" to "X", "com.netflix.mediaclient" to "Netflix",
            "com.whatsapp" to "WhatsApp", "com.spotify.music" to "Spotify", "com.android.chrome" to "Chrome",
            "com.google.android.gm" to "Gmail", "com.google.android.apps.maps" to "Maps",
        )
        private val NAMES = listOf("YouTube", "TikTok", "Instagram")
        private val sgd = Locale("en", "SG")
        private val offers = listOf(
            Offer("yearly", null, "y", FakeBilling.YEARLY),
            Offer("yearly", "trial-7d", "yt", FakeBilling.YEARLY, 7),
            Offer("monthly", null, "m", FakeBilling.MONTHLY),
        )
        private val actions = PaywallActions({}, {}, {}, {}, {}, {})
        private val why = WhyAnswer(listOf(Why.Study, Why.Sleep))
        private val sessionApps = listOf(PickableApp(YT, "YouTube"), PickableApp(IG, "Instagram"), PickableApp(TT, "TikTok"))
        private val schedules = listOf(
            Schedule("s1", setOf(1, 2, 3, 4, 5), 9 * 60, 11 * 60),
            Schedule("s2", setOf(1, 2, 3, 4, 5, 6, 7), 22 * 60 + 30, 7 * 60),
            Schedule("s3", setOf(6, 7), 14 * 60, 15 * 60, enabled = false),
        )
        private val social = Groups.target(GroupKind.Social)
        private val limitApps = listOf(
            LimitItem(YT, "YouTube", LimitRule(30, setOf(YT)), LimitRule(30, setOf(YT)), 6),
            LimitItem(IG, "Instagram", null, null, 10),
        )
        private val limitGroups = listOf(
            LimitItem(social, "social", LimitRule(45, setOf(IG, TT, "com.facebook.katana")), LimitRule(45, setOf(IG, TT, "com.facebook.katana")), null),
            LimitItem(Groups.target(GroupKind.Video), "video", null, null, null),
            LimitItem(Groups.target(GroupKind.Games), "games", null, null, null),
        )

        private fun home(trialCard: (@Composable () -> Unit)? = null): @Composable () -> Unit = {
            Tabs(Tab.Focus, onTab = {}, banner = null) {
                Home06Screen(
                    greeting = "Good morning", profile = com.lockin.android.main.Profile(initial = "M"), lengths = FocusLengths.presets(false), minutes = 25, showParrot = true,
                    onMinutes = {}, onStart = {}, onYou = {}, canStart = true, onPickApps = {}, trialCard = trialCard,
                )
            }
        }

        private fun progress(empty: Boolean): @Composable () -> Unit = {
            val monday = LocalDate.of(2026, 12, 7)
            val mins = if (empty) listOf(0L, 0, 0) else listOf(25L, 50, 15)
            val bars = (0L..6L).map { i -> WeekBars.Bar(monday.plusDays(i), if (i < 3) mins[i.toInt()] else 0, future = i > 2) }
            androidx.compose.foundation.layout.Column {
                YouScreen(
                    profile = com.lockin.android.main.Profile(initial = "M"), links = com.lockin.android.main.YouLinks({}, {}),
                    streak = if (empty) "No streak yet" else "3-day streak",
                    bars = bars,
                    weekTotal = com.lockin.android.domain.appTime(mins.sum().toLong()),
                    goal = if (empty) "0 of 5 sessions" else "3 of 5 sessions",
                    bailOuts = "1 left today",
                    limits = if (empty) TodayModel(0, 0, 0, emptyList(), emptyList())
                    else TodayModel(3, 90, 2, listOf(TodayRow(YT, 22, 4, 30), TodayRow(IG, 12, 6, null), TodayRow(TT, 3, 2, null)), emptyList()),
                    label = { APPS[it] ?: it },
                    days = if (empty) emptyList() else listOf(
                        ProgressDay("Today", listOf(
                            ProgressRow("9:40 am · 15 min · Done", "Done", null, Status.COMPLETED),
                        )),
                        ProgressDay("Tuesday 8 December", listOf(
                            ProgressRow("8:05 pm · 50 min · Done", "Done", null, Status.COMPLETED),
                            ProgressRow("2:10 pm · 25 min · Bailed out", "Bailed out", null, Status.BAILED_OUT),
                        )),
                        ProgressDay("Monday 7 December", listOf(
                            ProgressRow("9:00 am · 25 min · Done", "Done", null, Status.COMPLETED),
                            ProgressRow("4:30 pm · 6 of 25 min · Stopped", "Stopped", "Phone restarted", Status.ABORTED),
                        )),
                    ),
                )
            }
        }

        private fun plan(empty: Boolean): @Composable () -> Unit = {
            Tabs(Tab.Plan, onTab = {}) {
                PlanTab(
                    blockedLabels = if (empty) emptyList() else NAMES + "Reddit",
                    onBlocklist = {},
                    schedules = if (empty) emptyList() else schedules,
                    is24h = false, canExact = !empty, onSchedule = {}, onToggleSchedule = { _, _ -> }, onAllowExact = {},
                    groups = limitGroups.map { if (empty) it.copy(today = null, tomorrow = null) else it },
                    groupSize = { 3 },
                    apps = if (empty) emptyList() else limitApps,
                    canWatch = !empty,
                    browserTip = if (empty) null else BrowserTip.line("Chrome"),
                    onLimit = {}, onGroupApps = {}, onAddApp = {}, onPermissions = {},
                )
            }
        }

        private fun blockOverlay(fuse: String?): (android.content.Context) -> () -> Unit = { c ->
            val o = BlockOverlay(c)
            o.show(
                "YouTube", SessionText.overlayUntil("10:12 am"), SessionText.minutesLeft(18 * 60_000L), fuse, parrot = true,
                firstLine = "Study's waiting.",
            )
            val close: () -> Unit = { o.hide() }
            close
        }

        val SHOTS: List<Shot> = listOf(
            // ---------------- Session (Home tabs, the session, blocking, the finish) ----------------
            Shot("Session", "break-fuse", "Taking a break (fuse)", "main/SessionScreen.kt · FuseScreen",
                "After the hold: a 5-minute fuse, then the apps open. Keep going cancels it.", key = true) {
                FuseScreen(fuseMs = 5 * 60_000L, endsInMs = 4 * 60_000L + 20_000, showParrot = true, onKeepGoing = {}, onBack = {})
            },
            Shot("Session", "break-fuse-shared", "Taking a break · from another device", "main/SessionScreen.kt · FuseScreen (sharedNote)",
                "The break was taken on another device; it can't be undone here.") {
                FuseScreen(fuseMs = 5 * 60_000L, endsInMs = 4 * 60_000L, showParrot = true, onKeepGoing = {}, onBack = {},
                    sharedNote = SessionText.FUSE_SHARED_BY_OTHER)
            },
            Shot("Session", "block", "Block screen", "BlockOverlay.kt · NotebookView (overlay window)",
                "Over a blocked app during a session: the parrot's line, the end time, Go home / Open Lock-In.", key = true,
                overlay = blockOverlay(null)),
            Shot("Session", "block-fuse", "Block screen · break burning", "BlockOverlay.kt · NotebookView (fuse)",
                "The same screen while a break's fuse runs: says when the session ends.",
                overlay = blockOverlay(SessionText.overlayFuse(4 * 60_000L))),
            Shot("Session", "block-limit", "Daily limit reached", "GuardOverlay.kt · LimitPage (overlay window)",
                "Outside sessions: an app's daily limit is used up, back tomorrow.", key = true,
                overlay = { c -> GuardOverlay(c).let { o -> o.showLimit(YT, LimitText.reached(30, "YouTube"), true); { o.hide() } } }),
            Shot("Session", "block-pause", "Pause before opening", "GuardOverlay.kt · PausePage (overlay window)",
                "A breathing pause before a paused app opens: Not now first, Open anyway after the count.", key = true,
                overlay = { c -> GuardOverlay(c).let { o -> o.showPause(IG, PauseRules.opensLine("Instagram", 4), 6, true, {}, {}); { o.hide() } } }),
            Shot("Session", "goal", "Weekly goal reached", "main/Finish.kt · GoalScreen",
                "Once a week, after the finish screen of the session that reached the goal.") {
                GoalScreen(sessions = 5, showParrot = true) {}
            },
            Shot("Session", "progress", "You", "main/You.kt",
                "Streak, this week's bars and total, goal, breaks left, today's app use and the session log.", key = true,
                content = progress(empty = false)),
            Shot("Session", "progress-empty", "You · nothing yet (empty)", "main/You.kt",
                "Empty state: no sessions and no app use yet.", content = progress(empty = true)),
            Shot("Session", "plan", "Plan tab", "main/Plan.kt · PlanScreen",
                "Blocklist, schedules, and daily limits / pauses for groups and single apps.", key = true,
                content = plan(empty = false)),
            Shot("Session", "plan-empty", "Plan · nothing set (empty)", "main/Plan.kt · PlanScreen",
                "Empty state: nothing blocked, no schedules, no limits, permissions missing.", content = plan(empty = true)),
            Shot("Session", "blocklist", "Blocklist", "main/Plan.kt · BlocklistScreen",
                "Edit the apps a session blocks (same picker as first run).", key = true) {
                BlocklistScreen(setOf(YT, TT, IG, RD), inSession = false, onToggle = {}, onDone = {})
            },
            Shot("Session", "limit-edit", "Daily limit + pause (app)", "main/Plan.kt · LimitEditScreen",
                "One app: today's use, a daily limit in minutes, and a breathing pause before opening.", key = true) {
                LimitEditScreen(limitApps[0], usedMin = 22, isGroup = false, members = emptyList(), cooldownMin = 5,
                    onLimit = {}, onPause = {}, onCooldown = {}, onMembers = {}, onDone = {})
            },
            Shot("Session", "limit-edit-group", "Daily limit (group)", "main/Plan.kt · LimitEditScreen (group)",
                "A ready-made group (social): one limit across its apps, and which apps are in it.") {
                LimitEditScreen(limitGroups[0], usedMin = 31, isGroup = true, members = listOf("Instagram", "TikTok", "Facebook"),
                    cooldownMin = 5, onLimit = {}, onPause = {}, onCooldown = {}, onMembers = {}, onDone = {})
            },
            Shot("Session", "group-members", "Group apps", "main/Limits.kt · AppChooserScreen",
                "Choose a group's apps: adding starts now, taking one out starts tomorrow.") {
                AppChooserScreen("Social apps", "Adding an app starts now; taking one out starts tomorrow.",
                    setOf(IG, TT, "com.facebook.katana"), {}, {})
            },
            Shot("Session", "add-limit-app", "Add an app", "main/Limits.kt · AppChooserScreen",
                "Pick an app to give a daily limit or a pause.") {
                AppChooserScreen("Add an app", "Pick an app to give a daily limit or a pause.", setOf(YT, IG), {}, {})
            },
            Shot("Session", "schedule-new", "New schedule", "main/Limits.kt · ScheduleEditScreen",
                "Days and start/end times for a session that starts by itself.", key = true) {
                ScheduleEditScreen(null, is24h = false, onSave = {}, onDelete = null)
            },
            Shot("Session", "schedule-edit", "Edit schedule", "main/Limits.kt · ScheduleEditScreen",
                "An existing (overnight) schedule, with Delete.") {
                ScheduleEditScreen(schedules[1], is24h = false, onSave = {}, onDelete = {})
            },
            Shot("Session", "recap", "Your week (recap)", "main/Limits.kt · RecapScreen",
                "Monday's notification opens last week's numbers.") {
                RecapScreen(WeekRecap(LocalDate.of(2026, 11, 30), 215, 8, 7, 5, 1, 9)) {}
            },
            Shot("Session", "recap-empty", "Your week · quiet week (empty)", "main/Limits.kt · RecapScreen",
                "Empty state: nothing happened last week.") {
                RecapScreen(WeekRecap(LocalDate.of(2026, 11, 30), 0, 0, 0, 0, 0, 0)) {}
            },

            // ---------------- Paywall ----------------
            Shot("Paywall", "trial-started", "Trial started · notifications off", "billing/BillingScreens.kt · TrialStartedScreen",
                "After buying the free week: asks for notifications so the reminder can arrive.", key = true) {
                TrialStartedScreen(trial = true, notificationsOn = false, showParrot = true, progressStep = 12, onTurnOn = {}, onNext = {})
            },
            Shot("Paywall", "trial-started-on", "Trial started · notifications on", "billing/BillingScreens.kt · TrialStartedScreen",
                "The same with notifications already on.") {
                TrialStartedScreen(trial = true, notificationsOn = true, showParrot = true, progressStep = 12, onTurnOn = {}, onNext = {})
            },
            Shot("Paywall", "purchase-done", "Subscribed (no trial)", "billing/BillingScreens.kt · TrialStartedScreen (trial = false)",
                "After a paid purchase without a trial.") {
                TrialStartedScreen(trial = false, notificationsOn = true, showParrot = true, progressStep = null, onTurnOn = {}, onNext = {})
            },
            Shot("Paywall", "trial-card", "Trial reminder card (Focus)", "billing/BillingScreens.kt · TrialCard on Home06Screen",
                "From the reminder until the trial ends: end date, price that starts, Keep it / Manage in Google Play.", key = true,
                content = home(trialCard = {
                    TrialCard(TrialReminder.text("Monday 14 December 2026", "yearly", "S$44.98", 200), {}, {})
                })),
            Shot("Paywall", "notebook-safe-unknown", "Notebook safe · can't check (error)", "billing/BillingScreens.kt · NotebookSafeScreen (onRetry)",
                "Error state: access couldn't be checked; no plans, only Try again.") {
                NotebookSafeScreen(NotebookSafeCopy.SAVED, false, true, actions, onRetry = {}) {}
            },

            // ---------------- Account ----------------
            Shot("Account", "sign-in", "Sign in", "main/Account.kt · SignInScreen",
                "Continue with Google, or email and password; forgot password; create an account.", key = true) {
                SignInScreen({}, {}, {})
            },
            Shot("Account", "create-account", "Create an account", "main/Account.kt · CreateAccountScreen",
                "Continue with Google, or email, username and password.", key = true) {
                CreateAccountScreen({}, billing = !GalleryRelease.on)
            },
            Shot("Account", "create-account-error", "Create an account · bad username (error)", "main/Account.kt · CreateAccountScreen",
                "Error state: the username rule, said as soon as one is typed.",
                action = { onNode(hasSetTextAction() and hasContentDescription("Username (friends see this)")).performTextInput("no spaces!") }) {
                CreateAccountScreen({}, billing = !GalleryRelease.on)
            },
            Shot("Account", "check-email", "You're signed in · verify", "main/Account.kt · CheckEmailScreen",
                "Right after creating an account: verify the email for the laptop; resend link.") {
                CheckEmailScreen("sam@example.com", onDone = {}, onBack = {})
            },
            Shot("Account", "forgot-password", "Forgot password", "main/Account.kt · ForgotPasswordScreen",
                "Email a reset link.") {
                ForgotPasswordScreen(onDone = {}, onBack = {})
            },
            Shot("Account", "change-username", "Change username", "main/Account.kt · ChangeUsernameScreen",
                "Settings → Change username. A Google account starts as focus_ and four digits, never its email's name.") {
                com.lockin.android.main.ChangeUsernameScreen(onDone = {}, onBack = {}, current = { "focus_4821" }, save = {})
            },
            Shot("Account", "delete-account", "Delete account", "main/Account.kt · DeleteAccountScreen (step 1)",
                "What deleting removes; Delete my account or Keep my account.", key = true) {
                DeleteAccountScreen("sam@example.com", onDone = {}, onCancel = {}, confirm = DeleteConfirm.Password)
            },
            Shot("Account", "delete-password", "Delete account · confirm with password", "main/Account.kt · DeleteAccountScreen (step 2)",
                "An email account confirms with its password.",
                action = { onNodeWithText("Delete my account").performClick() }) {
                DeleteAccountScreen("sam@example.com", onDone = {}, onCancel = {}, confirm = DeleteConfirm.Password)
            },
            Shot("Account", "delete-google", "Delete account · confirm with Google", "main/Account.kt · DeleteAccountScreen (step 2, Google)",
                "An account Google made has no password: confirm with Google instead.",
                action = { onNodeWithText("Delete my account").performClick() }) {
                DeleteAccountScreen("sam@example.com", onDone = {}, onCancel = {}, confirm = DeleteConfirm.Google)
            },
            Shot("Account", "delete-google-error", "Delete account · Google failed (error)", "main/Account.kt · DeleteAccountScreen (problem)",
                "Error state: the Google confirmation didn't go through; nothing deleted.",
                action = {
                    onNodeWithText("Delete my account").performClick()
                    onNodeWithText("Confirm with Google and delete").performClick()
                }) {
                DeleteAccountScreen("sam@example.com", onDone = {}, onCancel = {}, confirm = DeleteConfirm.Google,
                    deleteWithGoogle = { GoogleToken.Failed("Google sign-in didn't work just now. Try again, or sign in with email.") })
            },

            // ---------------- Settings ----------------
            Shot("Settings", "settings", "Settings · signed out", "main/Settings.kt · SettingsScreen",
                "Parrot switch, phone steps, subscription, sign in, licences (release build: no developer rows).", key = true) {
                SettingsScreen(showParrot = true, onShowParrot = {}, maker = PhoneMaker.Samsung, onMakerSteps = {}, onPhoneSettings = {},
                    onLicences = {}, onPro = {}, accountEmail = null, accountVerified = null, onSignIn = {}, onSignOut = {},
                    onDeleteAccount = {}, developer = null, subscription = !GalleryRelease.on)
            },
            Shot("Settings", "settings-signed-in", "Settings · signed in, not verified", "main/Settings.kt · SettingsScreen",
                "Signed in: the email, the not-verified line with resend, sign out and delete account.") {
                SettingsScreen(showParrot = true, onShowParrot = {}, maker = null, onMakerSteps = {}, onPhoneSettings = {},
                    onLicences = {}, onPro = {}, accountEmail = "sam@example.com", accountVerified = false, onSignIn = {}, onSignOut = {},
                    onDeleteAccount = {}, developer = null, subscription = !GalleryRelease.on)
            },
            Shot("Settings", "subscription", "Subscription", "billing/BillingScreens.kt · SubscriptionScreen",
                "Plan, status and renewal/end date; Manage in Google Play; Restore purchases.", key = true) {
                SubscriptionScreen(SubscriptionInfo("Yearly", "Free trial", "Ends 14 Dec 2026"), false, null, {}, {})
            },
            Shot("Settings", "subscription-unknown", "Subscription · can't check (error)", "billing/BillingScreens.kt · SubscriptionScreen",
                "Error state: the server couldn't be reached.") {
                SubscriptionScreen(SubscriptionInfo("—", "Couldn't check right now", null), false, null, {}, {})
            },
            Shot("Settings", "licences", "Licences", "main/Settings.kt · LicencesScreen",
                "Open-source licences.") {
                LicencesScreen()
            },
        )

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0} {1}")
        fun params(): List<Array<Any>> = SHOTS.filter { !GalleryRelease.on || it.id in GalleryRelease.GALLERY }.flatMap { s ->
            CONFIGS.keys.filter { it == "360-1.0" || s.key }.map { c -> arrayOf<Any>(s.id, c) }
        }
    }

    private val out: File? = File("build/gallery-screens").takeIf { it.isFile }?.readText()?.trim()?.let(::File)

    /** The fake phone's apps, for the pickers and the labels. */
    private fun installApps() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val pm = shadowOf(ctx.packageManager)
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        for ((pkg, label) in APPS) {
            val ai = ApplicationInfo().apply { packageName = pkg; nonLocalizedLabel = label; name = null }
            pm.installPackage(PackageInfo().apply { packageName = pkg; applicationInfo = ai })
            pm.addResolveInfoForIntent(launcher, ResolveInfo().apply {
                nonLocalizedLabel = label
                activityInfo = ActivityInfo().apply { packageName = pkg; name = "$pkg.Main"; applicationInfo = ai; nonLocalizedLabel = label }
            })
        }
    }

    private fun drawWindows(): Bitmap {
        val wmg = Class.forName("android.view.WindowManagerGlobal").getMethod("getInstance").invoke(null)
        val field = wmg.javaClass.getDeclaredField("mViews").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val all = field.get(wmg) as List<android.view.View>
        val views = all.filter { it.isAttachedToWindow && it.width > 0 }
        val base = compose.activity.window.decorView
        val bmp = Bitmap.createBitmap(base.width, base.height, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bmp)
        canvas.drawColor(android.graphics.Color.WHITE)
        val at = IntArray(2)
        for (v in views) {
            v.getLocationOnScreen(at)
            canvas.save()
            canvas.translate(at[0].toFloat(), at[1].toFloat())
            v.draw(canvas)
            canvas.restore()
        }
        return bmp
    }

    private fun save(dir: File, name: String) {
        val shot = drawWindows()
        // 2× of 360 dp (720 px wide): sharp enough to read, small enough to share.
        val scaled = Bitmap.createScaledBitmap(shot, 720, shot.height * 720 / shot.width, true)
        File(dir, name).outputStream().use { scaled.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun settle() {
        compose.mainClock.advanceTimeBy(3_000)
        compose.waitForIdle()
        shadowOf(Looper.getMainLooper()).idle()
    }

    /** Cut-off text, as the QA matrix reports it. */
    private fun problems(name: String): List<String> {
        val roots = compose.onAllNodes(isRoot()).fetchSemanticsNodes()
        if (roots.isEmpty()) return emptyList()
        val root = roots[0].boundsInRoot
        return compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true)
            .fetchSemanticsNodes().mapNotNull { n ->
                val rs = mutableListOf<TextLayoutResult>()
                n.config[SemanticsActions.GetTextLayoutResult].action?.invoke(rs)
                val r = rs.firstOrNull() ?: return@mapNotNull null
                val ell = (0 until r.lineCount).any { r.isLineEllipsized(it) }
                val wide = (0 until r.lineCount).any { r.getLineRight(it) - r.getLineLeft(it) > r.size.width + 1f }
                val past = n.boundsInRoot.right > root.right + 0.5f || n.boundsInRoot.left < root.left - 0.5f
                if (r.didOverflowHeight || ell || wide || past) "$name: \"${r.layoutInput.text.text}\" height=${r.didOverflowHeight} ellipsized=$ell wide=$wide past=$past" else null
            }
    }

    /** Scrolls the first vertical scroller to its end; false when nothing scrolls (or it's already all in view). */
    private fun scrollToEnd(): Boolean {
        val scrollers = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollBy)).fetchSemanticsNodes()
        val n = scrollers.firstOrNull { (it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)?.maxValue?.invoke() ?: 0f) > 1f }
            ?: return false
        compose.runOnIdle { n.config[SemanticsActions.ScrollBy].action?.invoke(0f, 100_000f) }
        settle()
        return true
    }

    @Test fun capture() {
        val dir = out
        assumeTrue("only on request (build/gallery-screens)", dir != null)
        GalleryRelease.apply()
        val shot = SHOTS.first { it.id == id }
        val (qualifiers, scale) = CONFIGS.getValue(config)
        RuntimeEnvironment.setQualifiers(qualifiers)
        installApps()
        compose.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale), LocalFirstRunSteps provides 13) {
                NotebookTheme { if (shot.overlay != null) Box(Modifier.fillMaxSize().paperGrid()) else shot.content() }
            }
        }
        settle()
        val overlay = shot.overlay
        if (overlay != null) {
            // A View window over the app, as the services show it. Its parrot (and the pause's breathing) animate
            // forever, so from here the main looper only runs for a set time: waiting for idle would never return.
            ShadowSettings.setCanDrawOverlays(true)
            // Robolectric's vsync moves its own clock on each frame the parrot asks for, so the looper never runs
            // dry; paused, frames come only as idleFor moves the clock.
            org.robolectric.shadows.ShadowChoreographer.setPaused(true)
            val c = compose.activity.applicationContext
            val close = overlay(c.createConfigurationContext(android.content.res.Configuration(c.resources.configuration).apply { fontScale = scale }))
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(3_000))
            dir!!.mkdirs()
            val name = "${shot.id}--$config.png"
            save(dir, name)
            close()
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(100))
            record(dir, shot, listOf(name), emptyList())
            return
        }
        shot.action?.invoke(compose)
        settle()

        dir!!.mkdirs()
        val base = "${shot.id}--$config"
        val files = mutableListOf("$base.png")
        save(dir, files[0])
        val found = problems(base).toMutableList()
        if (shot.overlay == null && shot.action == null && scrollToEnd()) {
            files += "$base--end.png"
            save(dir, files[1])
            found += problems("$base--end")
        }
        record(dir, shot, files, found)
    }

    private fun record(dir: File, shot: Shot, files: List<String>, found: List<String>) {
        val order = SHOTS.indexOf(shot)
        fun clean(s: String) = s.replace('\t', ' ').replace('\n', ' ')
        synchronized(GalleryScreensTest::class.java) {
            File(dir, "shots.tsv").appendText(
                listOf(order.toString(), shot.flow, shot.id, config, clean(shot.title), clean(shot.source), clean(shot.note), files.joinToString(","))
                    .joinToString("\t") + "\n",
            )
            File(dir, "problems.txt").appendText(found.joinToString("") { "$it\n" })
        }
    }
}
