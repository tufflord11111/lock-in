package com.lockin.android.ui

import com.lockin.android.data.weeklyGoal
import android.os.Build
import android.os.SystemClock
import android.text.format.DateFormat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import com.lockin.android.ArmResult
import com.lockin.android.Bailout
import com.lockin.android.BuildConfig
import com.lockin.android.DEBUG_FUSE_MS
import com.lockin.android.FUSE_MS
import com.lockin.android.Keys
import com.lockin.android.LaunchableApps
import com.lockin.android.Notifications
import com.lockin.android.Permissions
import com.lockin.android.Session
import com.lockin.android.data.AppKeys
import com.lockin.android.data.AppPrefs
import com.lockin.android.data.OnboardingStore
import com.lockin.android.data.accountLog
import com.lockin.android.data.sessionLog
import com.lockin.android.data.liveSession
import com.lockin.android.domain.AppOrder
import com.lockin.android.domain.DemoMode
import com.lockin.android.domain.DoneCopy
import com.lockin.android.domain.FinishCopy
import com.lockin.android.domain.FinishKind
import com.lockin.android.domain.GoalCelebration
import com.lockin.android.domain.ReviewRules
import com.lockin.android.domain.HistoryModel
import com.lockin.android.domain.Status
import com.lockin.android.domain.PhoneMaker
import com.lockin.android.domain.PickableApp
import com.lockin.android.domain.Progress
import com.lockin.android.domain.SessionLength
import com.lockin.android.domain.SessionText
import com.lockin.android.cloud.Cloud
import com.lockin.android.main.CheckEmailScreen
import com.lockin.android.main.CreateAccountScreen
import com.lockin.android.main.DeleteAccountScreen
import com.lockin.android.main.ForgotPasswordScreen
import com.lockin.android.main.SignInScreen
import com.lockin.android.main.GoalScreen
import com.lockin.android.main.FuseScreen
import com.lockin.android.main.DebugLists
import com.lockin.android.main.LicencesScreen
import com.lockin.android.main.SettingsScreen
import com.lockin.android.main.Tab
import com.lockin.android.main.Tabs
import com.lockin.android.onboarding.PhoneSettingsScreen
import com.lockin.android.billing.TrialStartedRoute
import com.lockin.android.onboarding.openPhoneSettings
import com.lockin.android.store
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.time.ZoneId

/**
 * First run, in order (Onboarding V2, docs/spec/SCREENS.md "First run"); Welcome isn't counted in the progress bar.
 * Picker, the whole app list, comes only when the apps question asks for it (TimeApp.needsPicker). Billing on adds the
 * paywall; FreeWeek comes only when Play offers a free week this account hasn't used. Account is skipped when signed in,
 * PackStep when not.
 */
val FIRST_RUN_ORDER = listOf(
    Route.Welcome, Route.Goals, Route.TimeApps, Route.Picker, Route.RealNumber, Route.YourNumber, Route.WhenLost,
    Route.QuietHours, Route.LaptopTime, Route.TriedBefore, Route.OneLock, Route.FollowThrough, Route.FirstWait,
    Route.AutoLock, Route.PlanReady, Route.Official, Route.Permissions, Route.Account, Route.PackStep, Route.FirstSession,
)
val BILLING_FIRST_RUN_ORDER = FIRST_RUN_ORDER.dropLast(3) + listOf(Route.FreeWeek, Route.Paywall, Route.TrialStarted, Route.Account, Route.PackStep, Route.FirstSession)

/** The first run for this build: billing on adds the paywall and trial started. */
fun firstRunOrder(billingOn: Boolean): List<Route> = if (billingOn) BILLING_FIRST_RUN_ORDER else FIRST_RUN_ORDER

/**
 * [route]'s place in the progress bar (Welcome is 0, not shown). The Pack step shares Create account's: it's a part of it
 * only signed-in people see.
 */
internal fun firstRunStep(order: List<Route>, route: Route): Int = (order - Route.PackStep).indexOf(if (route == Route.PackStep) Route.Account else route)

/** How many steps the progress bar counts. */
internal fun firstRunSteps(order: List<Route>): Int = (order - Route.PackStep).size - 1

/** Routes that draw their own back or close (AppNav gives the rest a Back link on top). */
internal val OWN_WAY_BACK = setOf(
    Route.Welcome, Route.Main, Route.Session, Route.Paywall, Route.NotebookSafe, Route.DeleteAccount,
    Route.Blocklist, Route.GroupMembers, Route.AddLimitApp,
)

/** Every place the app can be. First run walks Welcome to FirstSession; Main is Home, Blocks or a running session. */
enum class Route { Welcome, Goals, TimeApps, Picker, RealNumber, YourNumber, WhenLost, QuietHours, LaptopTime, TriedBefore, OneLock, FollowThrough, FirstWait, AutoLock, PlanReady, Official, Permissions, Account, PhoneSettings, FirstSession, Main, You, Settings, Licences, SignIn, CreateAccount, CheckEmail, ForgotPassword, DeleteAccount, Blocklist, LimitEdit, GroupMembers, AddLimitApp, ScheduleEdit, Recap, Session, FreeWeek, Paywall, TrialStarted, NotebookSafe, Subscription, ConnectLaptop, ChangeUsername, AddFriend, PackStep, History }

/** A plain back stack: small enough that a navigation library would be more code than it saves. */
class BackStack(initial: List<Route>) {
    var routes by mutableStateOf(initial)
        private set

    val current: Route get() = routes.last()
    val canPop: Boolean get() = routes.size > 1

    fun push(route: Route) {
        routes = routes + route
    }

    fun pop() {
        if (canPop) routes = routes.dropLast(1)
    }

    /**
     * Leaving the account screens after signing in (or after creating an account): back where they were opened,
     * except from Welcome, where first run carries on with the goal question instead of showing Welcome again.
     */
    fun afterSignIn() {
        pop()
        if (current == Route.Welcome) push(Route.Goals)
    }

    /** Start again from [route], for leaving first run. */
    fun reset(route: Route) {
        routes = listOf(route)
    }
}

/**
 * [request] is what a notification asked to open (see [Notifications.EXTRA_OPEN]); [onRequestHandled] clears it.
 */
@Composable
fun AppNav(request: String?, onRequestHandled: () -> Unit) {
    val context = LocalContext.current
    val onboarding = remember { OnboardingStore(context) }
    val answers by onboarding.answers.collectAsState(initial = null)
    val prefs by context.store.data.collectAsState(initial = null)
    val scope = rememberCoroutineScope()
    val loaded = answers
    val p = prefs
    if (loaded == null || p == null) {
        Box(Modifier.fillMaxSize().paperGrid())
        return
    }

    // 0.6: the pre-0.6 single "why" pick moves to the new list (no pick: nothing is written).
    LaunchedEffect(Unit) { AppPrefs.migrateOnboarding(context) }
    // What the server last said about billing (its switch, this account's entitlement), before any read.
    com.lockin.android.billing.Billing.seed(p)
    val billing by com.lockin.android.billing.Billing.state.collectAsState()
    // Billing on: this build allows it and /config/paywall/enabled is a literal true (or was, last heard).
    val billingOn = billing.on
    // 0.6: Oppo and Vivo too (the five brands that stop background apps).
    val maker = remember { PhoneMaker.detect06(Build.MANUFACTURER, Build.BRAND) }
    val account by Cloud.user.collectAsState()
    val needsPicker = com.lockin.android.domain.TimeApp.needsPicker(loaded.v2.apps, loaded.blocklist)
    val firstRunOrder = remember(billingOn) { firstRunOrder(billingOn) }
    // Steps only some people see. The order (the progress bar, the saved step) always counts them, so a screen never
    // falls out of it while it's open.
    val freeWeeks = com.lockin.android.billing.rememberFreeWeeks(load = billingOn && !loaded.done)
    val sells = com.lockin.android.billing.AccessRules.paywallAfterOnboarding(billing.access)
    fun skipped(r: Route) = when (r) {
        Route.Picker -> !needsPicker
        Route.FreeWeek -> !sells || freeWeeks.isEmpty()
        Route.Paywall, Route.TrialStarted -> !sells
        Route.Account -> account != null
        Route.PackStep -> account == null
        else -> false
    }
    // The first-run screen after [r].
    fun nextAfter(r: Route): Route = firstRunOrder.drop(firstRunOrder.indexOf(r) + 1).firstOrNull { !skipped(it) } ?: Route.FirstSession
    // After a kill, first run comes back at the step it was on, with the earlier steps behind it for Back.
    val saved = rememberSaveable {
        val resume = p[AppKeys.ONBOARDING_STEP]?.let { n -> Route.entries.firstOrNull { it.name == n } }
        val routes = when {
            loaded.done -> listOf(Route.Main)
            resume != null && resume in firstRunOrder -> firstRunOrder.subList(0, firstRunOrder.indexOf(resume) + 1).filter { it == resume || !skipped(it) }
            else -> listOf(Route.Welcome)
        }
        mutableStateOf(routes.map { it.name })
    }
    val stack = remember { BackStack(saved.value.map { Route.valueOf(it) }) }
    saved.value = stack.routes.map { it.name }
    BackHandler(enabled = stack.canPop) { stack.pop() }
    LaunchedEffect(stack.current, loaded.done) {
        if (!loaded.done && stack.current in firstRunOrder) AppPrefs.setOnboardingStep(context, stack.current.name)
    }

    // Debug builds can preview screen 7 for a maker this phone isn't.
    var previewMaker by rememberSaveable { mutableStateOf<String?>(null) }
    // The paywall's purchase: a free week (true) or a plan (false), for the screen after it.
    var boughtTrial by rememberSaveable { mutableStateOf<Boolean?>(null) }
    var tab by rememberSaveable { mutableStateOf(Tab.Focus.name) }
    // The streak milestone shown on Home, for this run.
    var streak06 by rememberSaveable { mutableStateOf<Int?>(null) }
    val firstRun = !loaded.done
    // The progress bar's step for a first-run screen: its place in the order (Welcome is 0, not shown).
    fun step(route: Route): Int? = if (firstRun) firstRunStep(firstRunOrder, route).takeIf { it > 0 } else null

    // One clock for every screen: elapsedRealtime for time left, the wall clock only to say when that is.
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    // When "keep going" was tapped (elapsedRealtime), so the session screen it returns to opens with the happy hop.
    var keptGoingAt by rememberSaveable { mutableLongStateOf(-1L) }
    var wall by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = SystemClock.elapsedRealtime()
            wall = System.currentTimeMillis()
            delay(1_000 - (wall % 1_000).coerceIn(0, 999))
        }
    }
    val bootCount = remember { Session.bootCount(context) }
    val live = p.liveSession(bootCount, now)
    val apps by produceState(initialValue = emptyList<PickableApp>(), loaded.blocklist) {
        value = withContext(Dispatchers.IO) {
            AppOrder.sort(loaded.blocklist.map { PickableApp(it, LaunchableApps.label(context, it)) })
        }
    }
    val inSession = live != null
    // The free version (billing on, no plan): FreeMode's limits. First run shows the whole plan until its last screen.
    val freeNow = billingOn && !com.lockin.android.billing.AccessRules.pro(billing.access)
    val free = freeNow && !firstRun
    // What sessions block: a free session's own 3, the next one's first 3, or the whole list.
    val sessionApps = p[Keys.FREE_APPS]
    val appNames = when {
        inSession -> if (sessionApps == null) apps else apps.filter { it.packageName in sessionApps }
        free || (freeNow && stack.current == Route.FirstSession) -> com.lockin.android.domain.FreeMode.active(apps)
        else -> apps
    }.map { it.label }
    val appsNote = if (free && !inSession) com.lockin.android.domain.FreeCopy.appsNote(apps.size, appNames) else null
    // Pro came or went: the schedule alarm and the widget follow.
    LaunchedEffect(free) {
        com.lockin.android.Alarms.register(context)
        com.lockin.android.QuickWidget.update(context)
    }
    // Opening the app (or starting a session) lands on the full session screen once per session; "Back to app" leaves
    // it for the tabs, which then show the session in a bar.
    var sessionShownFor by rememberSaveable { mutableStateOf<Long?>(null) }
    LaunchedEffect(live?.deadline, stack.current) {
        val d = live?.deadline ?: return@LaunchedEffect
        if (d != sessionShownFor && stack.current == Route.Main) {
            sessionShownFor = d
            stack.push(Route.Session)
        }
    }
    val is24h = DateFormat.is24HourFormat(context)
    // The length committed to in first run (or last picked on Focus): the first session's and the plan's.
    val committed = com.lockin.android.domain.FocusLengths.minutes(p[AppKeys.LAST_LENGTH_MIN], BuildConfig.DEBUG)
    val zone = ZoneId.systemDefault()
    val bailOutsLeft = if (Session.canBailOut(context, p, wall, now)) 1 else 0
    // "show the parrot": on unless switched off. Local only.
    val showParrot = p[AppKeys.SHOW_PARROT] ?: true
    // Debug builds only; in release this is always false.
    val demo = DemoMode.active(BuildConfig.DEBUG, p[AppKeys.DEMO_MODE] == true)
    val userName by Cloud.userName.collectAsState()
    val verified by Cloud.verified.collectAsState()
    // Their own photo (Google accounts have one), for Home's round button and the You page.
    val photoUrl = account?.photoUrl?.toString()
    val photo by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, photoUrl) {
        value = com.lockin.android.cloud.ProfilePhoto.load(context, photoUrl)?.let { it.asImageBitmap() }
    }
    val profile = com.lockin.android.main.Profile(photo, com.lockin.android.cloud.ProfilePhoto.initial(userName, account?.email))
    // Billing (debug for now): the server's entitlement, read again on sign-in, on the fake's switch, on resume.
    val fakeBilling = p[AppKeys.FAKE_BILLING] == true
    val fakeScenario = p[AppKeys.FAKE_BILLING_SCENARIO]
    LaunchedEffect(fakeBilling, fakeScenario, account?.uid) {
        com.lockin.android.billing.Billing.configure(context)
        com.lockin.android.billing.Billing.refresh(context)
    }
    fun packActions(onSignIn: () -> Unit) = com.lockin.android.main.PackActions(
        onSignIn = onSignIn,
        onInvite = { com.lockin.android.main.invite(context, userName) },
        onAdd = { stack.push(Route.AddFriend) },
        accept = com.lockin.android.cloud.PackSync::accept,
        decline = com.lockin.android.cloud.PackSync::decline,
        remove = com.lockin.android.cloud.PackSync::remove,
        share = com.lockin.android.cloud.PackSync::share,
    )
    val billingRead by com.lockin.android.billing.Billing.read.collectAsState()
    // Offline, the last entitlement the server sent stands in (a paying account stays unlocked).
    val access = billing.access
    // A tapped Pro feature: done with Pro, else the small upgrade sheet; "Couldn't check" when it isn't known. Never
    // asked of a running session, nor of the day's free one.
    var upgrade by rememberSaveable { mutableStateOf<String?>(null) }
    fun withPro(feature: com.lockin.android.domain.ProFeature, block: suspend () -> Unit) {
        scope.launch {
            val billing = com.lockin.android.billing.Billing
            fun known() = billing.access() == com.lockin.android.billing.Access.NotEntitled
            when {
                // A known no: the sheet at once, and a fresh read behind it (it closes by itself if that's a yes).
                known() -> {
                    upgrade = feature.name
                    billing.refresh(context)
                }
                billing.hasPro(context) -> block()
                known() -> upgrade = feature.name
                else -> stack.push(Route.NotebookSafe)
            }
        }
    }
    // What the offer says back, from the first-run answers.
    val offerWeek = com.lockin.android.billing.OfferWeek(
        com.lockin.android.domain.WeekNumber.of(loaded.v2.measured, loaded.baselineHours), loaded.why.first06,
    )
    var offerPlan by rememberSaveable { mutableStateOf(com.lockin.android.billing.Plan.YEARLY) }
    // Pick up a verification done from the email while the app was in the background.
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
        Cloud.refreshUser()
        // The switch too, so a build that allows billing hears when it's turned on or off.
        if (com.lockin.android.billing.Billing.build) scope.launch { com.lockin.android.billing.Billing.refresh(context) }
    }
    val log = remember(p[Keys.LOG]) { p.sessionLog() }
    // Every device on the account: the week, the streak, the goal and the recap. [log] is this phone's alone.
    val all = remember(p[Keys.LOG], p[AppKeys.ACCOUNT_SESSIONS]) { p.accountLog() }
    val donePending = p[Keys.DONE_PENDING]?.let { id -> log.firstOrNull { it.id == id } }
    // "You've used today's bail-out…", shown under the button after a refused attempt, for this session only.
    var refusal by remember(live?.deadline) { mutableStateOf<String?>(null) }
    val guard = rememberGuardState(context, p, wall, zone, is24h)
    var editTarget by rememberSaveable { mutableStateOf("") }
    var editSchedule by rememberSaveable { mutableStateOf("") }
    // Re-read "alarms & reminders" when coming back from Settings.
    var resumes by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) { resumes++ }
    // 0.6, debug only for now: the laptop line and this week's honest / phone-only minutes (DeviceWatch, flagged).
    val laptopNow by com.lockin.android.cloud.DeviceWatch.laptop.collectAsState()
    val deviceOn = p[AppKeys.DEVICE_STATUS] == true
    val weekSplit by produceState<com.lockin.android.cloud.HonestMinutes.Split?>(null, deviceOn, log.size, account?.uid) {
        value = if (!deviceOn) null else com.lockin.android.cloud.DeviceWatch.split(context, Progress.thisWeek(log, System.currentTimeMillis(), zone))
    }
    val deviceLine = com.lockin.android.cloud.DeviceLinks.label(laptopNow) +
        (weekSplit?.let { " · this week: ${it.honest} honest min, ${it.phoneOnly} phone only" } ?: "")
    val canExact = remember(resumes) { com.lockin.android.Alarms.canExact(context) }

    LaunchedEffect(request) {
        when (request) {
            Notifications.OPEN_PHONE_SETTINGS -> if (!firstRun) {
                if (maker != null) stack.push(Route.PhoneSettings) else openPhoneSettings(context, null)
            }
            Notifications.OPEN_HISTORY -> if (!firstRun) {
                stack.reset(Route.Main)
                stack.push(Route.You)
            }
            Notifications.OPEN_LIMITS -> if (!firstRun) {
                stack.reset(Route.Main)
                tab = Tab.Plan.name
            }
            Notifications.OPEN_RECAP -> if (!firstRun) {
                stack.reset(Route.Main)
                withPro(com.lockin.android.domain.ProFeature.Week) { stack.push(Route.Recap) }
            }
            // The widget: Start opens Focus (the last length already picked), so starting takes a tap here.
            Notifications.OPEN_FOCUS -> if (!firstRun) {
                stack.reset(Route.Main)
                tab = Tab.Focus.name
            }
            Notifications.OPEN_SESSION -> if (!firstRun) {
                stack.reset(Route.Main)
                if (live != null) stack.push(Route.Session)
            }
            Notifications.OPEN_START_SCHEDULED -> if (!firstRun) {
                stack.reset(Route.Main)
                tab = Tab.Focus.name
                // Started from this visible screen; refused without the permissions, which are then asked for, or
                // without Pro, which the upgrade sheet explains.
                if (!com.lockin.android.Alarms.startFromTap(context)) {
                    if (!Permissions.check(context).canBlock) stack.push(Route.Permissions)
                    else if (!com.lockin.android.billing.AccessRules.pro(com.lockin.android.billing.Billing.access())) withPro(com.lockin.android.domain.ProFeature.Schedules) { com.lockin.android.Alarms.startFromTap(context) }
                }
            }
        }
        if (request != null) onRequestHandled()
    }

    androidx.compose.runtime.CompositionLocalProvider(
        com.lockin.android.onboarding.LocalFirstRunSteps provides firstRunSteps(firstRunOrder),
    ) {
    // Single-column screens keep to a readable width on a phone on its side; the tabs, the session and the app
    // pickers use it all.
    // Chosen by route, never by orientation, so a rotation keeps the same tree and its saved state.
    val screens: @androidx.compose.runtime.Composable () -> Unit = { when (stack.current) {
        Route.Welcome -> com.lockin.android.onboarding.Welcome06Screen(
            showParrot = showParrot,
            onStart = { stack.push(nextAfter(Route.Welcome)) },
            // Google sign-in lives on the sign-in screen now.
            onSignIn = if (account == null) ({ stack.push(Route.SignIn) }) else null,
        )
        Route.Goals -> com.lockin.android.onboarding.GoalScreenV2(
            loaded.v2.goals, step(Route.Goals),
            onToggle = { scope.launch { onboarding.toggleGoal(it) } },
            onNext = { stack.push(nextAfter(Route.Goals)) },
        )
        Route.TimeApps -> com.lockin.android.onboarding.TimeAppsScreen(
            loaded.v2.apps, step(Route.TimeApps),
            onToggle = { scope.launch { onboarding.toggleTimeApp(it) } },
            onNext = {
                scope.launch {
                    val picker = onboarding.prefillApps()
                    if (stack.current == Route.TimeApps) stack.push(if (picker) Route.Picker else Route.RealNumber)
                }
            },
        )
        Route.RealNumber -> com.lockin.android.onboarding.RealNumberScreen(
            guessed = loaded.baselineHours,
            progressStep = step(Route.RealNumber),
            onMeasured = { scope.launch { onboarding.setMeasured(it); stack.push(Route.YourNumber) } },
            onGuess = { scope.launch { onboarding.setGuess(it); stack.push(Route.YourNumber) } },
        )
        Route.YourNumber -> {
            val number = com.lockin.android.domain.WeekNumber.of(loaded.v2.measured, loaded.baselineHours)
            val top by produceState(emptyList<Pair<String, Long>>(), loaded.v2.measured) {
                value = withContext(Dispatchers.IO) { loaded.v2.measured?.top.orEmpty().map { (pkg, min) -> LaunchableApps.label(context, pkg) to min } }
            }
            // No number yet (a step resumed out of order): back to the question.
            if (number == null) LaunchedEffect(Unit) { stack.pop() }
            else com.lockin.android.onboarding.YourNumberScreen(number, top, step(Route.YourNumber)) { stack.push(nextAfter(Route.YourNumber)) }
        }
        Route.WhenLost -> com.lockin.android.onboarding.WhenLostScreen(
            loaded.v2.whenLost, step(Route.WhenLost),
            onPick = { scope.launch { onboarding.setWhen(it) } },
            onNext = { stack.push(nextAfter(Route.WhenLost)) },
        )
        Route.QuietHours -> com.lockin.android.onboarding.QuietHoursScreen(
            loaded.v2.bedtime, loaded.v2.wake, is24h,
            tonight = com.lockin.android.domain.V2Plan.startsTonight(loaded.v2.bedtime, loaded.v2.wake, java.time.Instant.ofEpochMilli(wall).atZone(zone)),
            progressStep = step(Route.QuietHours),
            onBedtime = { scope.launch { onboarding.setBedtime(it) } },
            onWake = { scope.launch { onboarding.setWake(it) } },
            onNext = { stack.push(nextAfter(Route.QuietHours)) },
        )
        Route.LaptopTime -> com.lockin.android.onboarding.LaptopTimeScreen(
            loaded.v2.laptop, step(Route.LaptopTime),
            onToggle = { scope.launch { onboarding.toggleLaptop(it) } },
            onNext = { stack.push(nextAfter(Route.LaptopTime)) },
        )
        Route.TriedBefore -> com.lockin.android.onboarding.TriedBeforeScreen(
            loaded.v2.tried, step(Route.TriedBefore),
            onToggle = { scope.launch { onboarding.toggleTried(it) } },
            onNext = { stack.push(nextAfter(Route.TriedBefore)) },
        )
        Route.OneLock -> com.lockin.android.onboarding.OneLockScreen(loaded.usesLaptop, showParrot, step(Route.OneLock)) { stack.push(nextAfter(Route.OneLock)) }
        Route.FollowThrough -> com.lockin.android.onboarding.FollowThroughScreen(loaded.v2.tried.firstOrNull(), step(Route.FollowThrough)) { stack.push(nextAfter(Route.FollowThrough)) }
        Route.FirstWait -> com.lockin.android.onboarding.FirstWaitScreen(
            loaded.v2.wait, step(Route.FirstWait),
            onPick = { scope.launch { onboarding.setWait(it) } },
            onNext = { stack.push(nextAfter(Route.FirstWait)) },
        )
        Route.AutoLock -> com.lockin.android.onboarding.AutoLockScreen(
            loaded.v2.auto, loaded.v2.whenLost, loaded.v2.own, loaded.v2.bedtime, loaded.v2.wake, is24h, step(Route.AutoLock),
            onToggle = { scope.launch { onboarding.toggleAuto(it) } },
            onRemoveOwn = { scope.launch { onboarding.removeOwn(it) } },
            onAdd = { editSchedule = ""; stack.push(Route.ScheduleEdit) },
            onNext = { stack.push(nextAfter(Route.AutoLock)) },
        )
        Route.PlanReady -> com.lockin.android.onboarding.PlanReadyScreen(
            com.lockin.android.domain.V2Plan.steps(loaded.v2.schedules, loaded.v2.goals.firstOrNull(), java.time.Instant.ofEpochMilli(wall).atZone(zone), is24h, canExact),
            appNames, step(Route.PlanReady),
            onEditApps = { stack.push(Route.Blocklist) },
            onNext = { stack.push(nextAfter(Route.PlanReady)) },
        )
        Route.Official -> com.lockin.android.onboarding.OfficialScreen(loaded.v2.goals.firstOrNull()?.phrase, showParrot, step(Route.Official)) {
            stack.push(nextAfter(Route.Official))
        }
        Route.Picker -> com.lockin.android.onboarding.Apps06Screen(
            blocked = loaded.blocklist,
            progressStep = step(Route.Picker),
            onToggle = { scope.launch { onboarding.toggleBlocked(it) } },
            onNext = { stack.push(Route.RealNumber) },
        )
        Route.ConnectLaptop -> com.lockin.android.onboarding.ConnectLaptop06Screen(
            // The live line only with device status on; else nothing is claimed either way.
            laptop = if (deviceOn) laptopNow else null,
            email = account?.email,
            signedIn = account != null,
            progressStep = step(Route.ConnectLaptop),
            onSignIn = { stack.push(Route.SignIn) },
            onNext = { if (firstRun) stack.push(nextAfter(Route.ConnectLaptop)) else stack.pop() },
            showParrot = showParrot,
        )
        Route.Permissions -> {
            val next: () -> Unit = {
                // Allowed: the plan becomes real schedules and the pause.
                if (firstRun) scope.launch {
                    onboarding.makePlan()
                    if (stack.current == Route.Permissions) stack.push(nextAfter(Route.Permissions))
                } else stack.pop()
            }
            com.lockin.android.onboarding.Permissions06Screen(appNames, step(Route.Permissions), trialReminder = billingOn, scheduled = loaded.v2.schedules.isNotEmpty(), onNext = next)
        }
        Route.PhoneSettings -> {
            val shown = previewMaker?.let { PhoneMaker.valueOf(it) } ?: maker
            val next = {
                previewMaker = null
                if (firstRun) stack.push(nextAfter(Route.PhoneSettings)) else stack.pop()
            }
            if (shown == null) stack.pop() else PhoneSettingsScreen(
                shown, step(Route.PhoneSettings), onDone = next, onSkip = next,
                brand = if (previewMaker != null) PhoneMaker.brandName(shown, null, null) else PhoneMaker.brandName(shown, Build.MANUFACTURER, Build.BRAND),
                onBack = { previewMaker = null; stack.pop() },
            )
        }
        Route.Account -> {
            // Signed in here (or on the email screens this opened): on, with nothing to come Back to.
            if (account != null) LaunchedEffect(Unit) {
                stack.pop()
                stack.push(nextAfter(Route.Account))
            }
            else com.lockin.android.onboarding.AccountStepScreen(
                laptop = loaded.usesLaptop,
                progressStep = step(Route.Account),
                onGoogleDone = {},
                // Sign-in stays behind the form, for someone who already has an account.
                onEmail = {
                    stack.push(Route.SignIn)
                    stack.push(Route.CreateAccount)
                },
                onLater = { stack.push(nextAfter(Route.Account)) },
            )
        }
        Route.PackStep -> {
            val go = { stack.push(nextAfter(Route.PackStep)) }
            // Signed out since (Back, a resumed step): nobody to add friends to.
            if (account == null) LaunchedEffect(Unit) {
                stack.pop()
                go()
            }
            else com.lockin.android.onboarding.PackStepScreen(
                showParrot, step(Route.PackStep),
                onInvite = { com.lockin.android.main.invite(context, userName) },
                onAdd = { stack.push(Route.AddFriend) },
                onNext = go,
            )
        }
        Route.FirstSession -> {
            val lockIn: () -> Unit = {
                scope.launch {
                    // Started from this visible screen, as Android 15 requires for the service. Refused without
                    // usage access or the overlay: back to the switches.
                    if (Session.start(context, DemoMode.realSessionMs(committed * 60_000L, demo), committed * 60_000L)) {
                        onboarding.finish()
                        stack.reset(Route.Main)
                    } else if (!Permissions.check(context).canBlock) {
                        stack.push(Route.Permissions)
                    } else {
                        // Today's free session is used (a reinstall, an account with sessions): Home says so.
                        onboarding.finish()
                        stack.reset(Route.Main)
                        upgrade = com.lockin.android.domain.ProFeature.Session.name
                    }
                }
            }
            val notNow: () -> Unit = {
                scope.launch {
                    onboarding.finish()
                    stack.reset(Route.Main)
                }
            }
            com.lockin.android.onboarding.FirstSession06Screen(
                apps = appNames,
                minutes = if (freeNow) com.lockin.android.domain.FreeMode.minutes(committed) else committed,
                showParrot = showParrot,
                progressStep = step(Route.FirstSession),
                onLockIn = lockIn,
                onNotNow = notNow,
                free = freeNow,
                schedules = guard.schedules.any { it.enabled },
            )
        }
        Route.FreeWeek -> com.lockin.android.billing.FreeWeekScreen(
            // Saved and resumed before Play answered: the plans it named stand until it does.
            freeWeeks.ifEmpty { com.lockin.android.billing.Plan.entries.toSet() }, step(Route.FreeWeek),
        ) { stack.push(Route.Paywall) }
        Route.Paywall -> {
            // In place of the offer, so Back never lands on it again.
            fun bought(trial: Boolean?) {
                if (stack.current != Route.Paywall) return
                boughtTrial = trial
                stack.pop()
                stack.push(Route.TrialStarted)
            }
            // Access came while this was open (a purchase, a restore, signing in to an account that has it).
            if (!sells) LaunchedEffect(Unit) { bought(null) }
            else com.lockin.android.billing.OfferRoute(
                week = offerWeek,
                signedIn = account != null,
                showParrot = showParrot,
                plan = offerPlan,
                onPlan = { offerPlan = it },
                onSignIn = { stack.push(Route.SignIn) },
                onBought = { bought(it) },
                // On without a plan.
                onClose = { if (firstRun) stack.push(nextAfter(Route.TrialStarted)) else stack.pop() },
            )
        }
        Route.TrialStarted -> TrialStartedRoute(boughtTrial ?: (billingRead?.getOrNull()?.status == "trial"), showParrot, step(Route.TrialStarted)) {
            if (firstRun) stack.push(nextAfter(Route.TrialStarted)) else stack.pop()
        }
        Route.NotebookSafe -> {
            // Access came back (a purchase, a restore, a read that finally worked): back to where it was asked.
            if (com.lockin.android.billing.AccessRules.pro(access)) LaunchedEffect(Unit) { stack.pop() }
            // Known to have no access: the offer.
            else if (access != com.lockin.android.billing.Access.Unknown) com.lockin.android.billing.OfferRoute(
                week = offerWeek,
                signedIn = account != null,
                showParrot = showParrot,
                plan = offerPlan,
                onPlan = { offerPlan = it },
                onSignIn = { stack.push(Route.SignIn) },
                onBought = { stack.pop() },
                onClose = { stack.pop() },
            )
            // Couldn't check: only "Couldn't check your subscription. Try again." (never prices to a paying account offline).
            else com.lockin.android.billing.NotebookSafeRoute(
                signedIn = account != null,
                showParrot = showParrot,
                onSignIn = { stack.push(Route.SignIn) },
                onBought = { stack.pop() },
                onBack = { stack.pop() },
            )
        }
        Route.Subscription -> com.lockin.android.billing.SubscriptionRoute(account != null) { stack.push(Route.SignIn) }
        Route.Main -> if (live == null && donePending != null) {
            // The finish screen: after every session, seen once (now if the app is in front, else on next open).
            val kind = FinishCopy.kind(donePending)
            val activity = androidx.activity.compose.LocalActivity.current
            val completed = log.count { it.status == Status.COMPLETED }
            LaunchedEffect(donePending.id) {
                // Play's review card: completed, 2nd completed session or later, not within 30 days of a flow Play
                // returned nor 7 days of any request, never during a session. Nothing of ours is shown; Play decides.
                // This branch only runs with no live session (live == null above), so never "in a session".
                val eligible = ReviewRules.eligible(
                    donePending.status, completed, p[AppKeys.REVIEW_LAST], System.currentTimeMillis(), sessionRunning = false,
                    lastAskWall = p[AppKeys.REVIEW_ASKED],
                )
                if (!eligible || activity == null) return@LaunchedEffect
                delay(ReviewRules.DELAY_MS)
                val manager = com.google.android.play.core.review.ReviewManagerFactory.create(context)
                android.util.Log.i(com.lockin.android.TAG, "review: asking Play for the review flow")
                val ran = com.lockin.android.ReviewFlow.run(manager, onAsk = { AppPrefs.setReviewAsked(context, System.currentTimeMillis()) }) { info ->
                    AppPrefs.setReviewLaunched(context, System.currentTimeMillis())
                    manager.launchReviewFlow(activity, info).await()
                }
                android.util.Log.i(com.lockin.android.TAG, "review: " + if (ran) "flow ran (Play decides if it showed)" else "not available, nothing shown")
            }
            // Offered once the session is one a schedule can repeat, and no schedule already starts and ends then.
            val sameTimeSlot = com.lockin.android.domain.SameTime.slot(donePending, zone)
                ?.takeIf { !free && !com.lockin.android.domain.SameTime.exists(guard.schedules, it) }
            val finishDone = {
                val celebrate = if (free) null else GoalCelebration.due(donePending, all, loaded.goal?.sessions, p[AppKeys.GOAL_CELEBRATED_WEEK], zone)
                scope.launch { AppPrefs.dismissFinish(context, celebrate) }
            }
            // 0.6, device status on: how many devices were locked in this session (null while reading: no line yet).
            val devices06 by produceState<Int?>(null, donePending.id, deviceOn) {
                value = if (kind == FinishKind.Completed) com.lockin.android.cloud.DeviceWatch.devicesIn(context, donePending) else null
            }
            com.lockin.android.main.Finish06Screen(
                kind = kind,
                minutes = donePending.countedMin,
                why = loaded.why.first06,
                devices = devices06,
                streakDays = com.lockin.android.domain.Streak.days(all, maxOf(wall, donePending.endedAt), zone),
                showParrot = showParrot,
                showBackup = kind == FinishKind.Completed && account == null,
                onBackUp = { stack.push(Route.SignIn) },
                onConnect = { withPro(com.lockin.android.domain.ProFeature.Laptop) { stack.push(Route.ConnectLaptop) } },
                onDone = { finishDone() },
                sameTime = sameTimeSlot?.let { com.lockin.android.domain.SameTime.detail(it, is24h) },
                onSameTime = { days ->
                    val slot = sameTimeSlot
                    if (slot != null) withPro(com.lockin.android.domain.ProFeature.Schedules) {
                        val made = com.lockin.android.domain.SameTime.schedule(slot, days, java.util.UUID.randomUUID().toString())
                        com.lockin.android.data.GuardStore.setSchedules(context, guard.schedules + made)
                        com.lockin.android.Alarms.register(context)
                    }
                    finishDone()
                },
            )
        } else if (live == null && p[AppKeys.GOAL_PENDING] != null) {
            // The session that reached the weekly goal: its own screen after the finish screen, once per week.
            val week = p[AppKeys.GOAL_PENDING]!!
            Readable { GoalScreen(
                sessions = loaded.goal?.sessions ?: Progress.completedThisWeek(all, maxOf(wall, week), zone),
                showParrot = showParrot,
                onDone = { scope.launch { AppPrefs.dismissGoal(context) } },
            ) }
        } else {
            // Huawei, Xiaomi, Oppo, Vivo: their "keep Lock-In running" page, once after the first session, and again if the
            // phone closed Lock-In.
            if (live == null && com.lockin.android.domain.PhoneMaker.pageDue(maker, log, p[AppKeys.MAKER_PAGE_SHOWN])) LaunchedEffect(Unit) {
                stack.push(Route.PhoneSettings)
                // Outside this effect, which ends as Main leaves the screen.
                scope.launch { AppPrefs.setMakerPageShown(context, System.currentTimeMillis()) }
            }
            val current = Tab.of(tab)
            // Back from Plan or Pack is Home, then out of the app.
            BackHandler(enabled = current != Tab.Focus) { tab = Tab.Focus.name }
            val streakNow = com.lockin.android.domain.Streak.days(all, wall, zone)
            LaunchedEffect(streakNow) {
                com.lockin.android.domain.HomeGates06.streakDue(streakNow, p[AppKeys.HOME06_STREAK_SEEN] ?: 0)?.let {
                    streak06 = it
                    AppPrefs.setHome06StreakSeen(context, it)
                }
            }
            // During a session the tabs stay usable, under a bar that opens the full session screen.
            val banner: (@androidx.compose.runtime.Composable () -> Unit)? = live?.let { l ->
                {
                    val text = if (l.fuseEnd != null) {
                        SessionText.fuseBar(DemoMode.shownCapped(minOf(l.fuseEnd, l.deadline) - now, if (l.fuseEnd <= l.deadline) l.fuseScale else l.timeScale, l.fuseMs), l.fuseShared)
                    } else {
                        SessionText.bar(DemoMode.shownCapped(l.deadline - now, l.timeScale, l.lengthMs), appNames, l.from)
                    }
                    com.lockin.android.main.SessionBar(text) { stack.push(Route.Session) }
                }
            }
            Tabs(
                current,
                onTab = { tab = it.name },
                banner = banner,
            ) {
                when (current) {
                    Tab.Focus -> {
                        val lengths06 = com.lockin.android.domain.FocusLengths.presets(debug = false)
                        val minutes06 = com.lockin.android.domain.FocusLengths.minutes(p[AppKeys.LAST_LENGTH_MIN], debug = false)
                            .let { if (free) com.lockin.android.domain.FreeMode.minutes(it) else it }
                        val hour = java.time.Instant.ofEpochMilli(wall).atZone(zone).hour
                        // One line each time the app opens, never in a session. Free: no schedule runs, no goal shows.
                        val opens by com.lockin.android.AppOpens.count.collectAsState()
                        var line by remember { mutableStateOf<String?>(null) }
                        LaunchedEffect(opens, inSession, showParrot) {
                            line = null
                            if (inSession || !showParrot || !com.lockin.android.AppOpens.take()) return@LaunchedEffect
                            // The Pack, if the server answers in time: he doesn't keep anyone waiting for it.
                            val pack = com.lockin.android.cloud.PackSync.fresh(3_500)
                            val said = com.lockin.android.domain.ParrotLines.pick(
                                java.time.Instant.ofEpochMilli(System.currentTimeMillis()).atZone(zone),
                                if (free) emptyList() else guard.schedules, is24h,
                                Progress.completedThisWeek(all, System.currentTimeMillis(), zone), if (free) null else loaded.goal?.sessions, opens,
                                friend = pack?.let { com.lockin.android.domain.Pack.justLockedIn(it.friends, com.lockin.android.cloud.PackSync.serverTime(System.currentTimeMillis())) },
                                ask = pack?.let { com.lockin.android.domain.Pack.ask(it.friends.size, it.requests.size, p[AppKeys.PACK_ASKED_AT], System.currentTimeMillis()) },
                            )
                            line = said
                            if (said == com.lockin.android.domain.Pack.ASK) scope.launch { AppPrefs.setPackAsked(context, System.currentTimeMillis()) }
                        }
                        com.lockin.android.main.Home06Screen(
                            greeting = com.lockin.android.domain.Greeting.now(hour),
                            profile = profile,
                            onYou = { stack.push(Route.You) },
                            lengths = lengths06,
                            minutes = minutes06,
                            showParrot = showParrot,
                            onMinutes = {
                                val set: suspend () -> Unit = { AppPrefs.setLastLength(context, it) }
                                if (free && !com.lockin.android.domain.FreeMode.lengthOk(it)) withPro(com.lockin.android.domain.ProFeature.Length, set) else scope.launch { set() }
                            },
                            onStart = {
                                if (inSession) {
                                    stack.push(Route.Session)
                                } else if (!Permissions.check(context).canBlock) {
                                    stack.push(Route.Permissions)
                                } else {
                                    val ms = minutes06 * 60_000L
                                    // The day's free session never meets a paywall. A second one is a Pro feature.
                                    val start: suspend () -> Unit = {
                                        if (!Session.start(context, DemoMode.realSessionMs(ms, demo), ms) && !Permissions.check(context).canBlock) stack.push(Route.Permissions)
                                    }
                                    if (free && com.lockin.android.domain.FreeMode.usedToday(log, null, wall, zone)) withPro(com.lockin.android.domain.ProFeature.Session, start)
                                    else scope.launch { start() }
                                }
                            },
                            canStart = loaded.blocklist.isNotEmpty(),
                            onPickApps = { stack.push(Route.Blocklist) },
                            inSession = inSession,
                            nudge = if (com.lockin.android.domain.HomeGates06.makerNudge(log.size, maker in com.lockin.android.domain.PhoneMaker.OWN_PAGE, p[AppKeys.MAKER_NUDGE_DONE] == true, inSession)) {
                                com.lockin.android.main.PhoneNudge(
                                    onOpen = {
                                        scope.launch { AppPrefs.setMakerNudgeDone(context) }
                                        if (maker != null) stack.push(Route.PhoneSettings) else openPhoneSettings(context, null)
                                    },
                                    onLater = { scope.launch { AppPrefs.setMakerNudgeDone(context) } },
                                )
                            } else null,
                            line = line,
                            onSaid = { line = null },
                            streakLine = streak06?.let { com.lockin.android.domain.HomeCopy06.streak(it) },
                            laptop = if (deviceOn) laptopNow else null,
                            onLaptop = { withPro(com.lockin.android.domain.ProFeature.Laptop) { stack.push(Route.ConnectLaptop) } },
                            trialCard = billingRead?.getOrNull()?.takeIf {
                                com.lockin.android.billing.TrialReminder.showCard(it, wall) && p[AppKeys.TRIAL_CARD_DONE] != it.trialEndsAt
                            }?.let { e -> {
                                com.lockin.android.billing.TrialCard(
                                    com.lockin.android.billing.TrialReminder.text(
                                        com.lockin.android.billing.TrialReminder.endDate(e.trialEndsAt ?: 0L),
                                        e.plan,
                                        com.lockin.android.billing.PlanPrices.of(p[AppKeys.PLAN_PRICES], e.plan),
                                        com.lockin.android.domain.FinishA.totalMinutes(log),
                                    ),
                                    onKeepIt = { scope.launch { AppPrefs.setTrialCardDone(context, e.trialEndsAt ?: 0L) } },
                                    onManage = { com.lockin.android.billing.openLink(context, com.lockin.android.billing.manageSubscriptionUrl(context.packageName)) },
                                )
                            } },
                        )
                    }
                    Tab.Pack -> {
                        // Listens only while this tab is on screen: people who haven't added you back are asked for every 2 s.
                        val pack by com.lockin.android.cloud.PackSync.view.collectAsStateWithLifecycle()
                        val online by Cloud.connection.collectAsState()
                        com.lockin.android.main.PackScreen(
                            (pack ?: com.lockin.android.cloud.PackView()).takeIf { account != null }, com.lockin.android.cloud.PackSync.serverTime(wall), online, showParrot, packActions { stack.push(Route.SignIn) },
                        )
                    }
                    Tab.Plan -> Readable { com.lockin.android.main.PlanScreen(
                        blockedLabels = appNames,
                        onBlocklist = { stack.push(Route.Blocklist) },
                        schedules = guard.schedules,
                        today = com.lockin.android.domain.TodayPlan.rows(guard.schedules, com.lockin.android.domain.ScheduleMath.at(wall, zone), is24h),
                        is24h = is24h,
                        canExact = canExact,
                        onSchedule = {
                            withPro(com.lockin.android.domain.ProFeature.Schedules) {
                                editSchedule = it ?: ""
                                stack.push(Route.ScheduleEdit)
                            }
                        },
                        inSession = inSession,
                        free = free,
                        appsNote = appsNote,
                        onToggleSchedule = { id, on ->
                            if (inSession && !com.lockin.android.domain.SessionEdits.scheduleSwitch(on)) return@PlanScreen
                            // Off always works; on needs Pro.
                            val apply: suspend () -> Unit = {
                                com.lockin.android.data.GuardStore.setSchedules(context, guard.schedules.map { if (it.id == id) it.copy(enabled = on) else it })
                                com.lockin.android.Alarms.register(context)
                            }
                            if (on) withPro(com.lockin.android.domain.ProFeature.Schedules, apply) else scope.launch { apply() }
                        },
                        onAllowExact = { com.lockin.android.Alarms.openExactSettings(context) },
                        groups = guard.groupItems(),
                        groupSize = { guard.membersOf(it).size },
                        apps = guard.appItems(),
                        canWatch = Permissions.check(context).canBlock,
                        browserTip = guard.browserTip,
                        // Opens on the free version too (a pause and "Off" still work there); setting a limit asks for Pro.
                        onLimit = {
                            editTarget = it
                            stack.push(Route.LimitEdit)
                        },
                        onGroupApps = {
                            withPro(com.lockin.android.domain.ProFeature.Limits) {
                                editTarget = it
                                stack.push(Route.GroupMembers)
                            }
                        },
                        onAddApp = { stack.push(Route.AddLimitApp) },
                        onPermissions = { stack.push(Route.Permissions) },
                    ) }
                }
            }
        }
        Route.Session -> if (live == null) {
            // Ended (or bailed out) while open: back to Main, where the finish screen waits.
            LaunchedEffect(Unit) { stack.pop() }
        } else if (live.fuseEnd != null) {
            FuseScreen(
                fuseMs = live.fuseMs,
                endsInMs = DemoMode.shownCapped(
                    minOf(live.fuseEnd, live.deadline) - now,
                    if (live.fuseEnd <= live.deadline) live.fuseScale else live.timeScale,
                    live.fuseMs,
                ),
                showParrot = showParrot,
                onKeepGoing = {
                    keptGoingAt = SystemClock.elapsedRealtime()
                    scope.launch { Session.keepGoing(context) }
                },
                onBack = { stack.pop() },
                sharedNote = if (!live.fuseShared) null else if (live.fuseByMe) SessionText.FUSE_SHARED_MINE else SessionText.FUSE_SHARED_BY_OTHER,
            )
        } else {
            val remaining = live.deadline - now
            // Demo mode: the end the screens promise is start + the shown length.
            val endsAt = SessionText.clock(
                if (live.timeScale != 1.0 && live.startedWall != null) live.startedWall + live.lengthMs
                else SessionText.endsAtWall(live.deadline, now, wall),
                zone, is24h,
            )
            val shownRemaining = DemoMode.shownCapped(remaining, live.timeScale, live.lengthMs)
            val sessionNote = when {
                live.stoppedElsewhere -> SessionText.stoppedElsewhere(endsAt)
                live.joinedFrom != null -> SessionText.joined(endsAt, live.joinedFrom)
                live.from != null -> SessionText.followed(live.from)
                else -> null
            }
            val onBail06: () -> Unit = {
                scope.launch {
                    val fuseMs = if (BuildConfig.DEBUG && !demo && p[AppKeys.DEBUG_SHORT_FUSE] == true) DEBUG_FUSE_MS else FUSE_MS
                    refusal = if (Session.armFuse(context, DemoMode.realFuseMs(fuseMs, demo), fuseMs) == ArmResult.Refused) SessionText.BAIL_REFUSED else null
                }
            }
            com.lockin.android.main.Session06Screen(
                lengthMs = live.lengthMs,
                remainingMs = shownRemaining,
                endsAt = endsAt,
                bailOutsLeft = bailOutsLeft,
                showParrot = showParrot,
                refusal = refusal,
                onBail = onBail06,
                onBack = { stack.pop() },
                note = sessionNote,
                bailWarning = if (live.sharedBail && account != null) SessionText.BAIL_SHARED_WARNING else null,
                rideOut = if (Bailout.rideOut(shownRemaining)) SessionText.rideOut(shownRemaining) else null,
                whyLine = com.lockin.android.domain.SessionCopy06.forWhy(loaded.why.first06),
                parrot = com.lockin.android.parrot.Choreo.session06(
                    sinceStartMs = live.startedWall?.let { System.currentTimeMillis() - it },
                    sinceKeepGoingMs = keptGoingAt.takeIf { it >= 0 }?.let { SystemClock.elapsedRealtime() - it },
                ),
                laptop = if (deviceOn) laptopNow else null,
            )
        }
        Route.You -> {
            val bars = com.lockin.android.domain.WeekBars.week(all, wall, zone)
            // Read again on every return to the app, so coming back from the usage access switch shows it.
            val phone by produceState<com.lockin.android.main.PhoneTime?>(null, resumes) {
                val at = System.currentTimeMillis()
                value = if (!Permissions.hasUsageAccess(context)) com.lockin.android.main.PhoneTime(turnOn = { stack.push(Route.Permissions) })
                else com.lockin.android.main.PhoneTime(com.lockin.android.UsageWeek.sinceMonday(context, Progress.weekStart(at, zone), at))
            }
            com.lockin.android.main.YouScreen(
                profile = profile,
                links = com.lockin.android.main.YouLinks(
                    onBlockedApps = { stack.push(Route.Blocklist) },
                    onSettings = { stack.push(Route.Settings) },
                    onRecap = { withPro(com.lockin.android.domain.ProFeature.Week) { stack.push(Route.Recap) } },
                    onSubscription = if (billingOn) ({ stack.push(Route.Subscription) }) else null,
                ),
                streak = com.lockin.android.domain.Streak.label(com.lockin.android.domain.Streak.days(all, wall, zone)),
                bars = bars,
                phone = phone,
                kept = com.lockin.android.domain.Scheduled.thisWeek(all, wall, zone),
                keptTotal = com.lockin.android.domain.KeptSummary.thisWeek(all, wall, zone),
                weekTotal = com.lockin.android.domain.appTime(com.lockin.android.domain.WeekTotal.of(bars)),
                goal = com.lockin.android.domain.ProgressModel.goal(Progress.completedThisWeek(all, wall, zone), loaded.goal?.sessions),
                bailOuts = com.lockin.android.domain.ProgressModel.bailOuts(bailOutsLeft),
                limits = guard.today(log, loaded.blocklist),
                label = { guard.label(it) },
                days = com.lockin.android.domain.RecentSessions.days(all, wall, zone, is24h),
                onAllHistory = if (all.isEmpty()) null else ({ stack.push(Route.History) }),
                // 0.6, device status on: honest minutes and phone only, side by side.
                honest = weekSplit?.takeIf { deviceOn && !free }?.let {
                    listOf(
                        com.lockin.android.domain.ProgressCopy06.honest(it.honest),
                        com.lockin.android.domain.ProgressCopy06.HONEST_NOTE,
                        com.lockin.android.domain.ProgressCopy06.phoneOnly(it.phoneOnly),
                    )
                },
                onWeekPro = if (free) ({ withPro(com.lockin.android.domain.ProFeature.Week) {} }) else null,
                onGoal = if (!free && com.lockin.android.domain.HomeGates06.askGoal(log.size, loaded.goal != null, p[AppKeys.GOAL06_ASKED] == true)) {
                    { g -> scope.launch { AppPrefs.answerGoal06(context, g) } }
                } else null,
                goalNow = loaded.goal,
                goalDrop = com.lockin.android.domain.GoalChange.due(p.weeklyGoal(), java.time.Instant.ofEpochMilli(wall).atZone(zone).toLocalDate()).let { g ->
                    if (free || g.next == null || g.sessions == null) null else com.lockin.android.domain.ProgressCopy06.goalDrops(g.sessions, g.next.sessions)
                },
                onPickGoal = if (free) null else ({ g -> scope.launch { AppPrefs.pickGoal(context, g) } }),
            )
        }
        Route.Settings -> SettingsScreen(
            showParrot = showParrot,
            onShowParrot = { scope.launch { AppPrefs.setShowParrot(context, it) } },
            maker = maker,
            onMakerSteps = {
                previewMaker = null
                stack.push(Route.PhoneSettings)
            },
            onPhoneSettings = { openPhoneSettings(context, null) },
            onLicences = { stack.push(Route.Licences) },
            onPro = { stack.push(Route.Subscription) },
            subscription = billingOn,
            accountEmail = account?.email,
            accountVerified = verified,
            onSignIn = { stack.push(Route.SignIn) },
            onSignOut = { Cloud.signOut() },
            onDeleteAccount = { stack.push(Route.DeleteAccount) },
            accountUsername = userName,
            onChangeUsername = { stack.push(Route.ChangeUsername) },
            // Debug builds only; demo mode hides every developer row except its own switch.
            developer = if (BuildConfig.DEBUG) com.lockin.android.main.Developer(
                demoMode = demo,
                onDemoMode = { if (!inSession || com.lockin.android.domain.SessionEdits.debugShortcut(it)) scope.launch { AppPrefs.setDemoMode(context, it) } },
                shortFuse = p[AppKeys.DEBUG_SHORT_FUSE] == true,
                onShortFuse = { if (!inSession || com.lockin.android.domain.SessionEdits.debugShortcut(it)) scope.launch { AppPrefs.setShortFuse(context, it) } },
                lists = if (!demo) DebugLists(p[Keys.LOG] ?: emptySet(), p[Keys.GAPS] ?: emptySet()) else null,
                polls = if (!demo) {
                    if (com.lockin.android.BlockerService.polling) com.lockin.android.PollStats.line() else p[AppKeys.DEBUG_POLLS] ?: "Usage checks: no session yet"
                } else {
                    null
                },
                onPreviewMaker = {
                    previewMaker = it
                    stack.push(Route.PhoneSettings)
                },
                inSession = inSession,
                onRunSetup = {
                    scope.launch {
                        onboarding.restart()
                        com.lockin.android.billing.Billing.restartFake(context)
                        boughtTrial = null
                        offerPlan = com.lockin.android.billing.Plan.YEARLY
                        stack.reset(Route.Welcome)
                    }
                },
                fakeBilling = if (com.lockin.android.billing.Billing.build) fakeBilling else null,
                onFakeBilling = { scope.launch { AppPrefs.setFakeBilling(context, it) } },
                fakeScenario = com.lockin.android.billing.FakeBilling.Scenario.entries
                    .firstOrNull { it.name == fakeScenario }?.label ?: com.lockin.android.billing.FakeBilling.Scenario.New.label,
                deviceStatus = p[AppKeys.DEVICE_STATUS] == true,
                onDeviceStatus = { scope.launch { AppPrefs.setDeviceStatus(context, it) } },
                deviceLine = deviceLine,
                onPreviewBilling = {
                    stack.push(if (it == "trial") Route.TrialStarted else Route.Paywall)
                },
                onFakeScenario = {
                    val all = com.lockin.android.billing.FakeBilling.Scenario.entries
                    val i = all.indexOfFirst { it.name == fakeScenario }.coerceAtLeast(0)
                    scope.launch { AppPrefs.setFakeBillingScenario(context, all[(i + 1) % all.size].name) }
                },
            ) else null,
        )
        Route.Licences -> LicencesScreen()
        Route.Blocklist -> com.lockin.android.main.BlocklistScreen(
            blocked = loaded.blocklist,
            inSession = inSession,
            onToggle = {
                // Adding blocks it in this session at once (the blocker reads the list live); taking off waits.
                val toggle: suspend () -> Unit = { onboarding.toggleBlocked(it) }
                if (free && it !in loaded.blocklist && !com.lockin.android.domain.FreeMode.canAdd(loaded.blocklist.size)) withPro(com.lockin.android.domain.ProFeature.Apps, toggle)
                else if (!inSession || com.lockin.android.domain.SessionEdits.blockApp(it in loaded.blocklist)) scope.launch { toggle() }
            },
            onDone = { stack.pop() },
            note = appsNote,
        )
        Route.LimitEdit -> {
            val t = editTarget
            val kind = com.lockin.android.domain.Groups.kindOf(t)
            val members = guard.membersOf(t)
            com.lockin.android.main.LimitEditScreen(
                item = guard.item(t),
                usedMin = guard.usedMin(t),
                isGroup = kind != null,
                members = members.map { guard.label(it) },
                cooldownMin = guard.pause.cooldownMin,
                inSession = inSession,
                onCooldown = { m ->
                    if (inSession && !com.lockin.android.domain.SessionEdits.cooldown(guard.pause.cooldownMin, m)) return@LimitEditScreen
                    scope.launch {
                        com.lockin.android.data.GuardStore.setCooldown(context, m)
                        com.lockin.android.Guard.ensure(context, "edit")
                    }
                },
                onLimit = { m ->
                    if (inSession && !com.lockin.android.domain.SessionEdits.limit(guard.item(t).tomorrow?.minutes, m)) return@LimitEditScreen
                    val set: suspend () -> Unit = {
                        com.lockin.android.data.GuardStore.setLimit(context, t, m?.let { com.lockin.android.domain.LimitRule(it, members) })
                        com.lockin.android.Guard.ensure(context, "edit")
                        if (m != null && !Permissions.check(context).canBlock) stack.push(Route.Permissions)
                    }
                    // Off always works; a limit needs Pro.
                    if (m != null) withPro(com.lockin.android.domain.ProFeature.Limits, set) else scope.launch { set() }
                },
                onPause = { s ->
                    if (inSession && !com.lockin.android.domain.SessionEdits.pause(guard.item(t).pauseS, s)) return@LimitEditScreen
                    scope.launch {
                        com.lockin.android.data.GuardStore.setPause(context, t, s)
                        com.lockin.android.Guard.ensure(context, "edit")
                        if (s != null && !Permissions.check(context).canBlock) stack.push(Route.Permissions)
                    }
                },
                onMembers = { stack.push(Route.GroupMembers) },
                onDone = { stack.pop() },
            )
        }
        Route.GroupMembers -> {
            val t = editTarget
            val members = guard.membersOf(t)
            com.lockin.android.main.AppChooserScreen(
                title = com.lockin.android.domain.PlanText.cap("${com.lockin.android.domain.Groups.kindOf(t)?.label ?: ""} apps"),
                note = "Adding an app starts now; taking one out starts tomorrow.",
                selected = members,
                canToggle = { !inSession || it !in members },
                onToggle = { pkg ->
                    val next = if (pkg in members) members - pkg else members + pkg
                    if (inSession && !com.lockin.android.domain.SessionEdits.groupMembers(members, next)) return@AppChooserScreen
                    scope.launch {
                        com.lockin.android.data.GuardStore.setGroupMembers(context, com.lockin.android.domain.Groups.kindOf(t)!!.label, next)
                        guard.book?.tomorrow?.get(t)?.let { rule ->
                            com.lockin.android.data.GuardStore.setLimit(context, t, rule.copy(members = next))
                        }
                        com.lockin.android.Guard.ensure(context, "edit")
                    }
                },
                onDone = { stack.pop() },
            )
        }
        Route.AddLimitApp -> com.lockin.android.main.AppChooserScreen(
            title = "Add an app",
            note = "Pick an app to give a daily limit or a pause.",
            selected = guard.appItems().map { it.target }.toSet(),
            onToggle = {
                editTarget = it
                stack.pop()
                stack.push(Route.LimitEdit)
            },
            onDone = { stack.pop() },
        )
        Route.ScheduleEdit -> {
            val existing = guard.schedules.firstOrNull { it.id == editSchedule }
            // First run's "+ Add your own": kept with the answers until the plan is made.
            if (firstRun) com.lockin.android.main.ScheduleEditScreen(
                schedule = null, is24h = is24h, onDelete = null,
                onSave = { s ->
                    scope.launch { onboarding.addOwn(s) }
                    stack.pop()
                },
            ) else com.lockin.android.main.ScheduleEditScreen(
                schedule = existing,
                is24h = is24h,
                inSession = inSession,
                onSave = { s ->
                    if (inSession && !com.lockin.android.domain.SessionEdits.scheduleEdit(existing, s)) return@ScheduleEditScreen
                    scope.launch {
                        com.lockin.android.data.GuardStore.setSchedules(context, guard.schedules.filter { it.id != s.id } + s)
                        com.lockin.android.Alarms.register(context)
                    }
                    stack.pop()
                },
                onDelete = if (existing == null) null else (del@{
                    if (inSession && !com.lockin.android.domain.SessionEdits.deleteSchedule()) return@del
                    scope.launch {
                        com.lockin.android.data.GuardStore.setSchedules(context, guard.schedules.filter { it.id != existing.id })
                        com.lockin.android.Alarms.register(context)
                    }
                    stack.pop()
                }),
            )
        }
        Route.History -> com.lockin.android.main.HistoryScreen(all, wall, zone, is24h)
        Route.Recap -> com.lockin.android.main.RecapScreen(guard.lastWeek(all)) { stack.pop() }
        // Sign-in returns to wherever it was opened from (the done card, Settings); from Welcome, first run goes on.
        Route.SignIn -> SignInScreen(
            onDone = { stack.afterSignIn() },
            onCreate = { stack.push(Route.CreateAccount) },
            onForgot = { stack.push(Route.ForgotPassword) },
            onBack = { stack.pop() },
        )
        // Created: the next screen asks to verify (for the laptop), then back to wherever sign-in was opened from.
        Route.CreateAccount -> CreateAccountScreen(
            onDone = {
                stack.pop()
                stack.pop()
                stack.push(Route.CheckEmail)
            },
            // Google's email is already verified: no check-email step, straight back to where sign-in was opened.
            onGoogleDone = {
                stack.pop()
                stack.afterSignIn()
            },
            onBack = { stack.pop() },
        )
        Route.CheckEmail -> CheckEmailScreen(account?.email, onDone = { stack.afterSignIn() }, onBack = { stack.pop() })
        Route.ForgotPassword -> ForgotPasswordScreen(onDone = { stack.pop() }, onBack = { stack.pop() })
        Route.ChangeUsername -> com.lockin.android.main.ChangeUsernameScreen(onDone = { stack.pop() }, onBack = { stack.pop() })
        Route.AddFriend -> com.lockin.android.main.AddFriendScreen(com.lockin.android.cloud.PackSync::add) { stack.pop() }
        Route.DeleteAccount -> DeleteAccountScreen(
            account?.email,
            onDone = { clear ->
                scope.launch { AppPrefs.afterAccountDeleted(context, clear) }
                stack.pop()
            },
            onCancel = { stack.pop() },
        )
    } }
    // The app pickers are two columns on their side too: search and Done beside the list.
    val fullWidth = stack.current in setOf(Route.Main, Route.You, Route.History, Route.Session, Route.Blocklist, Route.GroupMembers, Route.AddLimitApp, Route.Picker)
    // Every screen that can go back shows Back on top (LocalBack), unless it has its own back or close: the paywall
    // (× and Not now), Back up your sessions, the session (Back to app), Delete account, the app pickers (Done).
    val back: (() -> Unit)? = if (!stack.canPop || stack.current in OWN_WAY_BACK) null
        else if (stack.current == Route.PhoneSettings) ({ previewMaker = null; stack.pop() })
        else ({ stack.pop() })
    androidx.compose.runtime.CompositionLocalProvider(com.lockin.android.ui.LocalBack provides back) {
        if (fullWidth) screens() else Readable(screens)
    }
    val asked = upgrade?.let { n -> com.lockin.android.domain.ProFeature.entries.firstOrNull { it.name == n } }
    if (asked != null) {
        if (!free) LaunchedEffect(Unit) { upgrade = null }
        else com.lockin.android.billing.UpgradeSheet(
            asked,
            onPlans = {
                upgrade = null
                stack.push(Route.Paywall)
            },
            onClose = { upgrade = null },
        )
    }
    }
}
