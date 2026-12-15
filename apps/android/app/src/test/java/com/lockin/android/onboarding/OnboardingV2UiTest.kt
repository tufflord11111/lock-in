package com.lockin.android.onboarding

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.datastore.preferences.core.edit
import com.lockin.android.Keys
import com.lockin.android.data.AppKeys
import com.lockin.android.data.GuardKeys
import com.lockin.android.data.OnboardingKeys
import com.lockin.android.data.OnboardingStore
import com.lockin.android.data.pauseSettings
import com.lockin.android.data.schedules
import com.lockin.android.data.v2Answers
import com.lockin.android.domain.AutoLock
import com.lockin.android.domain.FirstWait
import com.lockin.android.domain.Goal
import com.lockin.android.domain.Onboarding06Copy
import com.lockin.android.domain.OnboardingV2Copy
import com.lockin.android.store
import com.lockin.android.ui.AppNav
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Onboarding V2 through the real AppNav: saved answers, resuming, Back, and the plan made real. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h740dp")
class OnboardingV2UiTest {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private val context get() = RuntimeEnvironment.getApplication()

    @Before fun setUp() {
        com.lockin.android.billing.Billing.resetForTest(enabled = false)
        com.google.firebase.FirebaseApp.initializeApp(context)
    }

    private fun at(step: String?) = runBlocking {
        context.store.edit {
            it.clear()
            it[AppKeys.SHOW_PARROT] = false
            it[OnboardingKeys.BASELINE_HOURS] = 3.0
            it[Keys.BLOCKLIST] = setOf("a.b")
            if (step != null) it[AppKeys.ONBOARDING_STEP] = step
        }
    }

    private fun waitFor(text: String) = compose.waitUntil(10_000) {
        compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    }

    private fun stored() = runBlocking { context.store.data.first() }

    @Test fun `a goal is saved as it's tapped, and Back returns to Welcome`() {
        at(null)
        compose.setContent { AppNav(request = null, onRequestHandled = {}) }
        waitFor(OnboardingV2Copy.WELCOME_TITLE)
        compose.onNodeWithText(Onboarding06Copy.HAVE_ACCOUNT).assertIsDisplayed()
        compose.onNodeWithText(Onboarding06Copy.GET_STARTED).performClick()
        waitFor(OnboardingV2Copy.GOAL_TITLE)
        compose.onNodeWithText(Onboarding06Copy.NEXT).assertIsNotEnabled()
        compose.onNodeWithText(Goal.Exercise.label).performClick()
        compose.waitUntil(10_000) { stored().v2Answers().goals == listOf(Goal.Exercise) }
        compose.waitForIdle()
        compose.onNodeWithText(Onboarding06Copy.NEXT).assertIsEnabled()
        compose.onNodeWithText("Back", substring = true).performClick()
        waitFor(OnboardingV2Copy.WELCOME_TITLE)
    }

    @Test fun `resumes at the saved step, with the steps before it behind Back`() {
        at("LaptopTime")
        compose.setContent { AppNav(request = null, onRequestHandled = {}) }
        waitFor(OnboardingV2Copy.LAPTOP_TITLE)
        compose.onNodeWithText("Back", substring = true).performClick()
        waitFor(OnboardingV2Copy.QUIET_TITLE)
    }

    @Test fun `the whole app list stays a step once an app on it is ticked`() {
        at("Picker") // a.b is ticked, so the apps question no longer asks for the list
        compose.setContent { AppNav(request = null, onRequestHandled = {}) }
        waitFor(Onboarding06Copy.APPS_TITLE)
        compose.waitForIdle()
        assertEquals("Picker", stored()[AppKeys.ONBOARDING_STEP])
        compose.onNodeWithText("Back", substring = true).performClick()
        waitFor(OnboardingV2Copy.APPS_TITLE)
    }

    @Test fun `a step from the old first run starts again at Welcome`() {
        at("WhereElse")
        compose.setContent { AppNav(request = null, onRequestHandled = {}) }
        waitFor(OnboardingV2Copy.WELCOME_TITLE)
    }

    @Test fun `I'll guess opens the slider, its Back returns, and the number is an estimate`() {
        at("RealNumber")
        compose.setContent { AppNav(request = null, onRequestHandled = {}) }
        waitFor(OnboardingV2Copy.REAL_TITLE)
        compose.onNodeWithText(OnboardingV2Copy.REAL_GUESS).performClick()
        waitFor(OnboardingV2Copy.GUESS_TITLE)
        compose.onNodeWithText("Back", substring = true).performClick()
        waitFor(OnboardingV2Copy.REAL_TITLE)
        compose.onNodeWithText(OnboardingV2Copy.REAL_GUESS).performClick()
        waitFor(OnboardingV2Copy.GUESS_TITLE)
        compose.onNodeWithText(Onboarding06Copy.NEXT).performClick()
        waitFor("21 h a week")
        compose.onNodeWithText(OnboardingV2Copy.ESTIMATE).assertIsDisplayed()
        assertEquals(0, compose.onAllNodesWithText(OnboardingV2Copy.TOP_APPS).fetchSemanticsNodes().size)
    }

    @Test fun `no laptop, no laptop line`() {
        at("OneLock")
        runBlocking { context.store.edit { it[OnboardingKeys.LAPTOP] = setOf("No") } }
        compose.setContent { AppNav(request = null, onRequestHandled = {}) }
        waitFor(OnboardingV2Copy.ONE_LOCK_BODY_PHONE)
        assertEquals(0, compose.onAllNodesWithText("laptop", substring = true, ignoreCase = true).fetchSemanticsNodes().size)
    }

    @Test fun `mornings and deleted apps - the first card's line and the morning lock`() {
        at("TriedBefore")
        runBlocking { context.store.edit { it[OnboardingKeys.TRIED] = setOf("Deleting"); it[OnboardingKeys.WHEN] = "Morning"; it[OnboardingKeys.WAIT] = "Firm" } }
        compose.setContent { AppNav(request = null, onRequestHandled = {}) }
        fun next() = compose.onNodeWithText(Onboarding06Copy.NEXT).performClick()
        waitFor(OnboardingV2Copy.TRIED_TITLE); next()
        waitFor(OnboardingV2Copy.ONE_LOCK_TITLE); next()
        waitFor(OnboardingV2Copy.TRIED_DELETING)
        waitFor(OnboardingV2Copy.FOLLOW_PAUSE_BODY); next()
        waitFor(OnboardingV2Copy.WAIT_TITLE); next()
        waitFor(OnboardingV2Copy.AUTO_MORNING)
        runBlocking {
            val o = OnboardingStore(context)
            assertEquals(setOf(AutoLock.Night, AutoLock.Morning), stored().v2Answers().auto)
            o.toggleAuto(AutoLock.Me)
            o.setWhen(com.lockin.android.domain.WhenLost.Working)
            assertEquals(setOf(AutoLock.Night, AutoLock.Focus, AutoLock.Me), stored().v2Answers().auto)
        }
    }

    @Test fun `the plan becomes real schedules and a pause on every picked app`() = runBlocking {
        at(null)
        val o = OnboardingStore(context)
        o.toggleAuto(AutoLock.Focus)
        o.setWait(FirstWait.Firm)
        o.makePlan()
        o.makePlan() // Back, then Next again
        assertEquals(listOf("first-run-night", "first-run-focus"), stored().schedules().map { it.id })
        assertEquals(mapOf("a.b" to 30), stored().pauseSettings().apps)
        o.toggleAuto(AutoLock.Night)
        o.makePlan()
        assertEquals(listOf("first-run-focus"), stored().schedules().map { it.id })
        assert(stored()[GuardKeys.SCHEDULES] != null)
    }
}
