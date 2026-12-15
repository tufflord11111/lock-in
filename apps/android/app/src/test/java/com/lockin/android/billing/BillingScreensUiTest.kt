package com.lockin.android.billing

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import com.lockin.android.ui.theme.NotebookTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.Locale

/** The billing screens from plain models: what each says, and that the button and links are in view at 1.3. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h640dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BillingScreensUiTest {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private val sgd = Locale("en", "SG")
    private val offers = listOf(
        Offer("yearly", null, "y", FakeBilling.YEARLY),
        Offer("yearly", "trial-7d", "yt", FakeBilling.YEARLY, 7),
        Offer("monthly", null, "m", FakeBilling.MONTHLY),
    )
    private var bought = 0
    private var picked: Plan? = null
    private val actions = PaywallActions({ picked = it }, { bought++ }, {}, {}, {}, {})

    private fun at(scale: Float, content: @androidx.compose.runtime.Composable () -> Unit) = compose.setContent {
        val d = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(d.density, scale)) { NotebookTheme { content() } }
    }

    private fun assertInView(text: String) {
        val b = compose.onNodeWithText(text).fetchSemanticsNode().boundsInRoot
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        assertTrue("$text $b not in $root", b.top >= root.top - 0.5f && b.bottom <= root.bottom + 0.5f)
    }

    @Test fun `keep your sessions - can't check says what failed`() {
        at(1.3f) {
            NotebookSafeScreen(NotebookSafeCopy.SAVED, false, true, PaywallActions({}, {}, {}, {}, {}, {}), onRetry = {}, onBack = {})
        }
        compose.onNodeWithText("Keep your sessions with Lock-In Pro").assertExists()
        compose.onNodeWithText("Couldn't check your subscription. Try again.").assertExists()
        assertInView(NotebookSafeCopy.TRY_AGAIN)
    }

    @Test fun `trial started - one line, then the notifications ask`() {
        var on = 0; var next = 0
        at(1.3f) { TrialStartedScreen(trial = true, notificationsOn = false, showParrot = true, progressStep = null, onTurnOn = { on++ }, onNext = { next++ }) }
        compose.onNodeWithText(TrialStartedCopy.TRIAL).assertExists()
        compose.onNodeWithText(TrialStartedCopy.ASK).assertExists()
        assertInView(TrialStartedCopy.TURN_ON)
        compose.onNodeWithText(TrialStartedCopy.TURN_ON).performClick()
        compose.onNodeWithText(TrialStartedCopy.NOT_NOW).performClick()
        assertEquals(1, on); assertEquals(1, next)
    }

    @Test fun `trial started with notifications already on - says we'll remind you, then Next`() {
        var next = 0
        at(1.3f) { TrialStartedScreen(trial = true, notificationsOn = true, showParrot = true, progressStep = null, onTurnOn = {}, onNext = { next++ }) }
        compose.onNodeWithText(TrialStartedCopy.TRIAL).assertExists()
        compose.onNodeWithText("We'll remind you before your free week ends.").assertExists()
        assertEquals(0, compose.onAllNodesWithText(TrialStartedCopy.ASK).fetchSemanticsNodes().size)
        compose.onNodeWithText(TrialStartedCopy.NEXT).performClick()
        assertEquals(1, next)
    }

    @Test fun `the reminder card`() {
        var keep = 0; var manage = 0
        at(1f) { TrialCard(TrialReminder.text("Monday 14 December 2026", "yearly", "S$44.98", 200), { keep++ }, { manage++ }) }
        compose.onNodeWithText("Your free week ends on Monday 14 December 2026. Then Lock-In Yearly starts at S$44.98 a year. To cancel before then: Manage in Google Play. You've locked in 3 h 20 m so far.").assertExists()
        compose.onNodeWithText("Keep it").performClick(); compose.onNodeWithText("Manage in Google Play").performClick()
        assertEquals(1, keep); assertEquals(1, manage)
    }

    @Test fun `settings - subscription`() {
        at(1.3f) { SubscriptionScreen(SubscriptionInfo("Yearly", "Free trial", "Trial ends 16 Dec 2026"), false, null, {}, {}) }
        compose.onNodeWithText("Free trial").assertExists()
        compose.onNodeWithText("Trial ends 16 Dec 2026").assertExists()
        compose.onNodeWithText("Manage in Google Play").assertExists()
        compose.onNodeWithText("Restore purchases").assertExists()
    }

}
