package com.lockin.android.main

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.datastore.preferences.core.edit
import com.lockin.android.Keys
import com.lockin.android.data.AppKeys
import com.lockin.android.data.OnboardingKeys
import com.lockin.android.domain.HomeCopy06
import com.lockin.android.domain.SessionEntry
import com.lockin.android.store
import com.lockin.android.ui.AppNav
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onRoot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import com.lockin.android.ui.Route
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.onNodeWithContentDescription
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Home through the real AppNav.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h740dp")
class Home06UiTest {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private val context get() = RuntimeEnvironment.getApplication()

    @Before fun setUp() {
        com.lockin.android.billing.Billing.resetForTest(enabled = false)
        com.google.firebase.FirebaseApp.initializeApp(context)
    }

    private fun seed(sessions: Int, deviceStatus: Boolean = false) = runBlocking {
        val now = System.currentTimeMillis()
        context.store.edit {
            it.clear()
            it[OnboardingKeys.DONE] = true
            it[AppKeys.SHOW_PARROT] = false
            it[Keys.BLOCKLIST] = setOf("com.example.video")
            it[AppKeys.DEVICE_STATUS] = deviceStatus
            it[Keys.LOG] = (1..sessions).map { i ->
                SessionEntry("s$i", now - i * 86_400_000L, now - i * 86_400_000L - 1_500_000, 1_500_000, 1_500_000, "complete").encode()
            }.toSet()
        }
    }

    private fun open() {
        compose.setContent { AppNav(request = null, onRequestHandled = {}) }
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText(HomeCopy06.HOLD_LOCK_IN).fetchSemanticsNodes().isNotEmpty() ||
                compose.onAllNodesWithText("Back to session").fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun count(text: String) = compose.onAllNodesWithText(text).fetchSemanticsNodes().size

    @Test fun `new user - the bar from the start, one button, four equal boxes for the time`() {
        seed(sessions = 0)
        open()
        compose.onNodeWithText(HomeCopy06.READY).assertIsDisplayed()
        for (t in listOf("Plan", "Lock in", "Pack")) assertEquals(t, 1, count(t))
        compose.onNodeWithText("Lock in").assertIsSelected()
        // 15 · 25 · 50 · +, the same size, over the button; 25 to start with.
        val boxes = listOf("15", "25", "50", "+").map { compose.onNodeWithText(it).fetchSemanticsNode() }
        assertEquals(1, boxes.map { it.size.height }.distinct().size)
        assertTrue("${boxes.map { it.size.width }}", boxes.maxOf { it.size.width } - boxes.minOf { it.size.width } <= 1)
        assertTrue(boxes.all { it.size.height >= 48 * compose.activity.resources.displayMetrics.density })
        val button = compose.onNodeWithText(HomeCopy06.HOLD_LOCK_IN).fetchSemanticsNode().boundsInRoot
        assertTrue(boxes.all { it.boundsInRoot.bottom <= button.top })
        compose.onNodeWithText("25").assertIsSelected()
        // A tap picks one; + opens the stepper, and what it sets shows in its box.
        compose.onNodeWithText("50").performClick()
        compose.waitUntil(5_000) { runBlocking { context.store.data.first() }[AppKeys.LAST_LENGTH_MIN] == 50 }
        compose.waitForIdle()
        compose.onNodeWithText("50").assertIsSelected()
        compose.onNodeWithText("+").performClick()
        compose.onNodeWithText("Set").performClick()
        compose.waitUntil(5_000) { count("40") > 0 }
        compose.onNodeWithText("40").assertIsSelected()
        assertEquals(0, count("+"))
        // No device row with the device status flag off.
        assertEquals(0, count(HomeCopy06.THIS_PHONE))
    }

    @Test fun `the bar - three the same, and Lock in or Back returns to Home`() {
        seed(sessions = 0)
        open()
        val tabs = listOf("Plan", "Lock in", "Pack").map { compose.onNodeWithText(it).fetchSemanticsNode().boundsInRoot }
        for (t in tabs) {
            assertEquals("the same shape", tabs[0].width, t.width, 1f)
            assertEquals(tabs[0].height, t.height, 0.5f)
            assertEquals(tabs[0].top, t.top, 0.5f)
        }
        assertEquals("Home in the middle", compose.onRoot().fetchSemanticsNode().boundsInRoot.width / 2, tabs[1].center.x, 1f)
        compose.onNodeWithText("Pack").performClick()
        compose.onNodeWithText(com.lockin.android.domain.PackCopy.SIGN_IN_TITLE).assertIsDisplayed()
        compose.onNodeWithText("Lock in").assertIsNotSelected().performClick()
        compose.onNodeWithText(HomeCopy06.HOLD_LOCK_IN).assertIsDisplayed()
        compose.onNodeWithText("Plan").performClick()
        compose.onNodeWithText("Blocked during sessions").assertIsDisplayed()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText(HomeCopy06.HOLD_LOCK_IN).assertIsDisplayed()
        assertEquals(false, compose.activity.isFinishing)
    }

    @Test fun `the device row shows with device status on, and says not connected until the laptop writes`() {
        seed(sessions = 0, deviceStatus = true)
        open()
        compose.onNodeWithText(HomeCopy06.THIS_PHONE).assertIsDisplayed()
        compose.onNodeWithText("Laptop · not connected").assertIsDisplayed()
    }

    private fun hold(onStart: () -> Unit) {
        compose.setContent {
            Home06Screen(
                greeting = "Good morning", profile = com.lockin.android.main.Profile(initial = "M"), lengths = com.lockin.android.domain.FocusLengths.presets(false), minutes = 25, showParrot = false,
                onMinutes = {}, onStart = onStart, onYou = {}, canStart = true, onPickApps = {},
            )
        }
        compose.waitForIdle()
    }

    @Test fun `hold to lock in - let go early and nothing happens, hold 1_5 s and it starts`() {
        var started = 0
        hold { started++ }
        val button = compose.onNodeWithContentDescription(HomeCopy06.HOLD_LOCK_IN)
        compose.mainClock.autoAdvance = false
        button.performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(800)
        button.performTouchInput { up() }
        compose.mainClock.advanceTimeBy(2_000)
        assertEquals(0, started)
        button.performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(HOLD_TO_START_MS + 200)
        assertEquals(1, started)
        button.performTouchInput { up() }
        compose.mainClock.autoAdvance = true
        // A plain tap never starts it.
        button.performClick()
        compose.waitForIdle()
        assertEquals(1, started)
    }

    @Test fun `TalkBack - double-tap and hold starts it, with a label`() {
        var started = 0
        hold { started++ }
        val node = compose.onNodeWithContentDescription(HomeCopy06.HOLD_LOCK_IN)
        val action = node.fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsActions.OnLongClick]
        assertEquals("Lock in for 25 minutes", action.label)
        node.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnLongClick)
        assertEquals(1, started)
    }

    @Test fun `every screen opened from Home shows Back on top, and it goes back one step`() {
        seed(sessions = 0)
        open()
        compose.onNodeWithContentDescription(com.lockin.android.domain.YouCopy.TITLE).performClick()
        compose.waitUntil(5_000) { count("Settings") > 0 }
        compose.onNodeWithText("Back").assertIsDisplayed()
        compose.onNodeWithText("Settings").performScrollTo().performClick()
        compose.waitUntil(5_000) { count("Licences") > 0 }
        compose.onNodeWithText("Back").assertIsDisplayed()
        compose.onNodeWithText("Licences").performScrollTo().performClick()
        compose.waitUntil(5_000) { compose.onAllNodes(androidx.compose.ui.test.isHeading() and androidx.compose.ui.test.hasText("Licences")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Back").performClick()
        compose.waitUntil(5_000) { compose.onAllNodes(androidx.compose.ui.test.isHeading() and androidx.compose.ui.test.hasText("Settings")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Back").performClick()
        compose.waitUntil(5_000) { compose.onAllNodes(androidx.compose.ui.test.isHeading() and androidx.compose.ui.test.hasText("You")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Back").performClick()
        compose.waitUntil(5_000) { count(HomeCopy06.HOLD_LOCK_IN) > 0 }
        // Home itself is the root: no Back.
        assertEquals(0, count("Back"))
    }

    @Test fun `the top row - a greeting by the clock, and the photo, 48 dp, opens You with its ways on`() {
        seed(sessions = 1)
        open()
        val hour = java.time.LocalTime.now().hour
        compose.onNodeWithText(com.lockin.android.domain.Greeting.now(hour)).assertIsDisplayed()
        assertEquals("no gear", 0, compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("Settings")).fetchSemanticsNodes().size)
        val photo = compose.onNodeWithContentDescription(com.lockin.android.domain.YouCopy.TITLE)
        val size = photo.fetchSemanticsNode().size
        val dp = compose.activity.resources.displayMetrics.density
        assertTrue("$size", size.width >= 48 * dp && size.height >= 48 * dp)
        photo.performClick()
        compose.waitUntil(5_000) { count(com.lockin.android.domain.YouCopy.BLOCKED_APPS) > 0 }
        assertEquals("billing off: nothing to subscribe to", 0, count(com.lockin.android.domain.YouCopy.SUBSCRIPTION))
        compose.onNodeWithText(com.lockin.android.domain.YouCopy.BLOCKED_APPS).performScrollTo().performClick()
        compose.waitUntil(5_000) { count("Blocked during sessions") > 0 }
    }

    @Test fun `the photo's letter, and only https photos`() {
        val photo = com.lockin.android.cloud.ProfilePhoto
        assertEquals("P", photo.initial("parrottest", "x@example.com"))
        assertEquals("S", photo.initial(null, "sam@example.com"))
        assertEquals("F", photo.initial("_focus", null))
        assertEquals(null, photo.initial(" ", null))
        assertTrue(photo.usable("https://example.com/a.png"))
        assertEquals(false, photo.usable("http://example.com/a.png"))
        assertEquals(false, photo.usable("file:///a.png"))
    }

    @Test fun `routes without a Back link all draw their own way back or close`() {
        assertEquals(
            setOf(Route.Welcome, Route.Main, Route.Session, Route.Paywall, Route.NotebookSafe, Route.DeleteAccount, Route.Blocklist, Route.GroupMembers, Route.AddLimitApp),
            com.lockin.android.ui.OWN_WAY_BACK,
        )
    }
}
