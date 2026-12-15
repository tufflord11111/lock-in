package com.lockin.android.onboarding

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.datastore.preferences.core.edit
import com.lockin.android.Keys
import com.lockin.android.billing.Access
import com.lockin.android.billing.Billing
import com.lockin.android.billing.OfferCopy
import com.lockin.android.billing.TrialStartedCopy
import com.lockin.android.data.AppKeys
import com.lockin.android.data.pauseSettings
import com.lockin.android.data.schedules
import com.lockin.android.data.v2Answers
import com.lockin.android.domain.HomeCopy06
import com.lockin.android.domain.Onboarding06Copy
import com.lockin.android.domain.OnboardingV2Copy
import com.lockin.android.domain.PickerCopy
import com.lockin.android.store
import com.lockin.android.ui.AppNav
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSettings
import java.io.File

/** The whole first run (Onboarding V2) walked through the real AppNav, from Welcome to Home. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h740dp")
class FirstRunWalkTest {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private val context get() = RuntimeEnvironment.getApplication()
    private val seen = mutableListOf<String>()

    @org.junit.After fun off() = Billing.resetForTest(enabled = false)

    @Before fun setUp() {
        Billing.resetForTest(enabled = false)
        com.google.firebase.FirebaseApp.initializeApp(context)
        // The switches already on (granting them is Android's own screen), and one app on the list (the picker
        // shows installed apps, which Robolectric doesn't have).
        context.getSystemService(android.app.AppOpsManager::class.java).let {
            org.robolectric.Shadows.shadowOf(it)
                .setMode(android.app.AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), context.packageName, android.app.AppOpsManager.MODE_ALLOWED)
        }
        ShadowSettings.setCanDrawOverlays(true)
        org.robolectric.Shadows.shadowOf(context).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        runBlocking {
            context.store.edit {
                it.clear()
                it[AppKeys.SHOW_PARROT] = false
            }
        }
    }

    private fun waitFor(text: String) = compose.waitUntil(15_000) {
        compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    }

    /** Waits for a screen's title and notes it. */
    private fun on(name: String, title: String) {
        waitFor(title)
        seen += name
    }

    private fun tap(text: String) {
        // Answers are saved to DataStore first; under a busy suite the button can take a moment to enable.
        compose.waitUntil(15_000) { compose.onAllNodes(hasText(text) and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        val node = compose.onAllNodesWithText(text).onLast()
        runCatching { node.performScrollTo() } // only inside a scrolling page
        node.performClick()
    }

    private fun next() = tap(Onboarding06Copy.NEXT)

    @Test fun `the release build has billing off and no old-UI switch`() {
        val release = File("build.gradle.kts").readText().substringAfter("release {").substringBefore("\n        }")
        assertTrue(!File("build.gradle.kts").readText().contains("REDESIGN_06"))
        assertTrue(release.contains("""buildConfigField("boolean", "BILLING_ENABLED", "false")"""))
    }

    /** Welcome to Permissions, the part every walk shares. */
    private fun quiz() {
        compose.setContent { AppNav(request = null, onRequestHandled = {}) }
        on("Welcome", OnboardingV2Copy.WELCOME_TITLE)
        tap(Onboarding06Copy.GET_STARTED)
        on("Goal", OnboardingV2Copy.GOAL_TITLE)
        tap("Studying"); next()
        on("Apps", OnboardingV2Copy.APPS_TITLE)
        // Not on this phone (Robolectric has no apps): the whole app list comes next.
        tap("TikTok"); next()
        on("All apps", Onboarding06Copy.APPS_TITLE)
        runBlocking { context.store.edit { it[Keys.BLOCKLIST] = setOf("com.google.android.youtube") } }
        tap(PickerCopy.button(1))
        on("Real number", OnboardingV2Copy.REAL_TITLE)
        tap(OnboardingV2Copy.REAL_GUESS)
        waitFor(OnboardingV2Copy.GUESS_TITLE)
        next()
        on("Your number", "21 h a week")
        next()
        on("When", OnboardingV2Copy.WHEN_TITLE)
        tap("Late at night in bed"); next()
        on("Quiet hours", OnboardingV2Copy.QUIET_TITLE)
        next()
        on("Laptop", OnboardingV2Copy.LAPTOP_TITLE)
        tap("YouTube or Netflix"); next()
        on("Tried before", OnboardingV2Copy.TRIED_TITLE)
        tap("Just willpower"); next()
        on("One lock", OnboardingV2Copy.ONE_LOCK_TITLE)
        next()
        on("Follow through", OnboardingV2Copy.FOLLOW_TITLE)
        next()
        on("First wait", OnboardingV2Copy.WAIT_TITLE)
        tap("Firm"); next()
        on("By itself", OnboardingV2Copy.AUTO_TITLE)
        next()
        on("Plan", OnboardingV2Copy.PLAN_TITLE)
        next()
        on("Official", OnboardingV2Copy.OFFICIAL_TITLE)
        // The hold button's accessibility action (what TalkBack does); the 1.5 s hold itself is HoldToCommitUiTest's.
        compose.onAllNodesWithText(OnboardingV2Copy.OFFICIAL_HOLD).onLast().performSemanticsAction(SemanticsActions.OnClick)
        on("Permissions", "Four switches so Lock-In can lock")
        // Night was picked: its alarm gets its row.
        waitFor(Onboarding06Copy.PERM_ALARMS)
        next()
    }

    private val quizSteps = listOf(
        "Welcome", "Goal", "Apps", "All apps", "Real number", "Your number", "When", "Quiet hours", "Laptop", "Tried before",
        "One lock", "Follow through", "First wait", "By itself", "Plan", "Official", "Permissions",
    )

    @Test fun `billing off - Welcome to Home, every step in order`() {
        quiz()
        on("Account", OnboardingV2Copy.ACCOUNT_TITLE)
        tap(OnboardingV2Copy.ACCOUNT_LATER)
        on("First session", Onboarding06Copy.FIRST_TITLE)
        tap(Onboarding06Copy.FIRST_NOT_NOW)
        on("Home", HomeCopy06.READY)
        assertEquals(quizSteps + listOf("Account", "First session", "Home"), seen)
        val p = runBlocking { context.store.data.first() }
        assertEquals(listOf("first-run-night"), p.schedules().map { it.id })
        assertEquals(mapOf("com.google.android.youtube" to 30), p.pauseSettings().apps)
    }

    /** 19 to 20: held on the first-session screen, run to its end, and "Locked in." */
    private fun firstOneNow() {
        on("First session", Onboarding06Copy.FIRST_TITLE)
        compose.onNodeWithContentDescription(HomeCopy06.HOLD_LOCK_IN).performSemanticsAction(SemanticsActions.OnLongClick)
        compose.waitUntil("the first session starts", 20_000) { runBlocking { context.store.data.first() }[Keys.DEADLINE] != null }
        // What the service does when the time is up.
        runBlocking { com.lockin.android.Session.complete(context) }
        on("Locked in", com.lockin.android.domain.FinishCopy06.LOCKED_IN)
        tap(com.lockin.android.domain.FinishCopy06.DONE)
        on("Home", HomeCopy06.HOLD_LOCK_IN)
    }

    private fun fakeBillingOn() = runBlocking {
        Billing.resetForTest(enabled = true)
        context.store.edit { it[AppKeys.FAKE_BILLING] = true }
        Billing.refresh(context)
        Unit
    }

    @Test fun `billing on - the free week started`() {
        fakeBillingOn()
        quiz()
        on("Free week", OfferCopy.HOW_TITLE)
        next()
        on("Offer", OfferCopy.TITLE)
        waitFor("S$44.98/year · 1 week free · Save 53%")
        tap(OfferCopy.START_FREE_WEEK)
        on("Trial started", TrialStartedCopy.TRIAL)
        assertEquals(Access.Trial, Billing.access())
        // Set by the purchase itself, not by the next time the app opens.
        assertTrue("the trial reminder is scheduled", org.robolectric.Shadows.shadowOf(context.getSystemService(android.app.AlarmManager::class.java)).scheduledAlarms
            .any { org.robolectric.Shadows.shadowOf(it.operation).savedIntent.action == com.lockin.android.Alarms.TRIAL })
        tap(TrialStartedCopy.NEXT)
        on("Account", OnboardingV2Copy.ACCOUNT_TITLE)
        tap(OnboardingV2Copy.ACCOUNT_LATER)
        firstOneNow()
        assertEquals(quizSteps + listOf("Free week", "Offer", "Trial started", "Account", "First session", "Locked in", "Home"), seen)
    }

    @Test fun `run setup again - Welcome with no answers, the fake's free week back, the rest kept`() {
        fakeBillingOn()
        quiz()
        waitFor(OfferCopy.HOW_TITLE); next(); waitFor(OfferCopy.TITLE)
        tap(OfferCopy.START_FREE_WEEK); waitFor(TrialStartedCopy.TRIAL)
        tap(TrialStartedCopy.NEXT); waitFor(OnboardingV2Copy.ACCOUNT_TITLE)
        tap(OnboardingV2Copy.ACCOUNT_LATER); waitFor(Onboarding06Copy.FIRST_TITLE)
        tap(Onboarding06Copy.FIRST_NOT_NOW); waitFor(HomeCopy06.READY)
        compose.onNodeWithContentDescription("You").performClick(); waitFor("Settings")
        compose.onNodeWithText("Settings").performScrollTo().performClick()
        tap("Run setup again")
        waitFor(OnboardingV2Copy.WELCOME_TITLE)
        compose.waitUntil("the fake is new again", 15_000) { Billing.access() == Access.NotEntitled && !Billing.trialUsed() }
        val p = runBlocking { context.store.data.first() }
        assertEquals(com.lockin.android.data.V2Answers(), with(p) { v2Answers() })
        assertEquals(true, p[AppKeys.FAKE_BILLING])
        assertEquals(setOf("com.google.android.youtube"), p[Keys.BLOCKLIST])
        tap(Onboarding06Copy.GET_STARTED)
        waitFor(OnboardingV2Copy.GOAL_TITLE)
    }

    @Test fun `billing on - the X goes on without a plan`() {
        fakeBillingOn()
        quiz()
        on("Free week", OfferCopy.HOW_TITLE)
        next()
        on("Offer", OfferCopy.TITLE)
        compose.onNodeWithContentDescription(OfferCopy.CLOSE).performClick()
        on("Account", OnboardingV2Copy.ACCOUNT_TITLE)
        tap(OnboardingV2Copy.ACCOUNT_LATER)
        waitFor(com.lockin.android.domain.FreeCopy.FREE_LINE + " " + com.lockin.android.domain.FreeCopy.SCHEDULES_LINE)
        // The free session, with no paywall in the way.
        firstOneNow()
        assertEquals(quizSteps + listOf("Free week", "Offer", "Account", "First session", "Locked in", "Home"), seen)
        assertEquals(Access.NotEntitled, Billing.access())
        // The free version: the plan made in first run is all still there, paused.
        val p = runBlocking { context.store.data.first() }
        assertTrue("kept: ${p.asMap().keys}", p.schedules().isNotEmpty())
    }
}
