package com.lockin.android

import android.os.SystemClock
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.datastore.preferences.core.edit
import com.lockin.android.data.OnboardingKeys
import com.lockin.android.ui.AppNav
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import androidx.compose.ui.test.performSemanticsAction
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * During a session the whole app stays usable: the session screen has a way back, the tabs show a bar with the time
 * left, every tab opens, and the bar opens the session again. The real AppNav, with a running session in the store.
 */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(qualifiers = "w360dp-h740dp")
class SessionTabsTest {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    private val context get() = RuntimeEnvironment.getApplication()

    @Before fun runningSession() {
        // Billing is on in debug: these tests are about the session, so the gate stays open.
        com.lockin.android.billing.Billing.resetForTest(enabled = false)
        com.google.firebase.FirebaseApp.initializeApp(context)
        runBlocking {
            context.store.edit {
                it.clear()
                it[OnboardingKeys.DONE] = true
                // The parrot's frames don't decode under Robolectric; the setting that hides it is a real one.
                it[com.lockin.android.data.AppKeys.SHOW_PARROT] = false
                it[Keys.BOOT_COUNT] = Session.bootCount(context)
                it[Keys.DEADLINE] = SystemClock.elapsedRealtime() + 20 * 60_000L
                it[Keys.LENGTH_MS] = 25 * 60_000L
                it[Keys.BLOCKLIST] = setOf("com.example.video")
                // The one-time goal question answered, so the You page starts with the week and its links.
                it[com.lockin.android.data.AppKeys.GOAL06_ASKED] = true
                val now = System.currentTimeMillis()
                it[Keys.LOG] = (1..3).map { i ->
                    com.lockin.android.domain.SessionEntry("s$i", now - i * 86_400_000L, now - i * 86_400_000L - 1_500_000, 1_500_000, 1_500_000, "complete").encode()
                }.toSet()
            }
        }
    }

    private fun waitFor(text: String, substring: Boolean = false) =
        compose.waitUntil(5_000) { compose.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty() }

    @Test fun `tabs are reachable during a session`() {
        compose.mainClock.autoAdvance = false
        compose.setContent { AppNav(request = null, onRequestHandled = {}) }
        val step = { compose.mainClock.advanceTimeBy(1_100) }

        // Opening the app lands on the full session screen, which has a way back.
        repeat(5) { step() }
        waitFor("‹ Back to app")
        compose.onNodeWithText("‹ Back to app").performClick()
        step()

        // The tabs, under the bar.
        waitFor("Locked in ·", substring = true)
        compose.onNodeWithText("left", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Back to session").assertIsDisplayed()

        compose.onNodeWithText("Plan").performClick()
        step()
        waitFor("Blocked during sessions")
        compose.onNodeWithText("Locked in ·", substring = true).assertIsDisplayed()

        compose.onNodeWithText("Pack").performClick()
        step()
        compose.onNodeWithText("Locked in ·", substring = true).assertIsDisplayed()
        compose.onNodeWithText(com.lockin.android.domain.PackCopy.SIGN_IN_TITLE).assertIsDisplayed()

        // Settings opens from You, from the photo on Home, and stays usable.
        compose.onNodeWithText("Lock in").performClick()
        step()
        compose.onNodeWithContentDescriptionSafe("You").performClick()
        step()
        waitFor("Breaks")
        // Its click, not a tap: the row can be below the screen's edge, as the week card is taller on days this week has
        // minutes, and this test runs the clock by hand, so nothing can wait for a scroll to settle.
        compose.onNodeWithText("Settings").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        step()
        waitFor("Show the parrot")
        repeat(2) {
            compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
            step()
        }

        // The bar opens the session screen again.
        compose.onNodeWithText("Locked in ·", substring = true).performClick()
        step()
        waitFor("‹ Back to app")
    }

    @Test fun `taking an app off the blocklist waits for the session to end`() {
        compose.mainClock.autoAdvance = false
        compose.setContent { AppNav(request = null, onRequestHandled = {}) }
        val step = { compose.mainClock.advanceTimeBy(1_100) }
        repeat(5) { step() }
        waitFor("‹ Back to app")
        compose.onNodeWithText("‹ Back to app").performClick()
        step()
        compose.onNodeWithText("Plan").performClick()
        step()
        waitFor("Blocked during sessions")
        compose.onNodeWithText("Blocked during sessions").performClick()
        step()
        waitFor("Taking one off: available after this session.", substring = true)
        compose.onNodeWithText("Taking one off", substring = true).assertIsDisplayed()
    }
}

private fun androidx.compose.ui.test.junit4.ComposeTestRule.onNodeWithContentDescriptionSafe(d: String) =
    onNode(androidx.compose.ui.test.hasContentDescription(d), useUnmergedTree = true)
