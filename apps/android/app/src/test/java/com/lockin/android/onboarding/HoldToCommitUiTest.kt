package com.lockin.android.onboarding

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import com.lockin.android.domain.DealCopy
import com.lockin.android.domain.OnboardingV2Copy
import com.lockin.android.domain.WeeklyGoal
import com.lockin.android.ui.theme.NotebookTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The rules screen (0.6): "Hold: I'm in" is held 1.5 s; then a haptic tick, the parrot's hop, and on. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class HoldToCommitUiTest {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private var next = 0
    private val ticks = mutableListOf<HapticFeedbackType>()

    private fun show() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            val haptics = object : HapticFeedback {
                override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) { ticks += hapticFeedbackType }
            }
            CompositionLocalProvider(LocalHapticFeedback provides haptics) {
                NotebookTheme { OfficialScreen(goal = "studying", showParrot = false, progressStep = null, onNext = { next++ }) }
            }
        }
        compose.mainClock.advanceTimeBy(500)
    }

    private fun button() = compose.onNode(hasText(OnboardingV2Copy.OFFICIAL_HOLD) and SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick))

    @Test fun `the goal is said back`() {
        show()
        compose.onNodeWithText("I'm taking back my time for studying.").assertExists()
    }

    @Test fun `a full hold ticks once and moves on after the hop`() {
        show()
        button().performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(DealCopy.HOLD_MS + 100)
        assertEquals(listOf(HapticFeedbackType.SegmentTick), ticks)
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(1, next)
        button().performTouchInput { up() }
        compose.mainClock.advanceTimeBy(2_000)
        assertEquals("once only", 1, next)
    }

    @Test fun `letting go early commits to nothing`() {
        show()
        button().performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(DealCopy.HOLD_MS - 300)
        button().performTouchInput { up() }
        compose.mainClock.advanceTimeBy(3_000)
        assertEquals(0, next)
        assertEquals(emptyList<HapticFeedbackType>(), ticks)
    }

    @Test fun `a tap is not a hold`() {
        show()
        button().performTouchInput { down(center); up() }
        compose.mainClock.advanceTimeBy(3_000)
        assertEquals(0, next)
    }

    @Test fun `a screen reader commits with one action`() {
        show()
        compose.mainClock.autoAdvance = true
        button().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.waitUntil(3_000) { next == 1 }
        assertEquals(1, ticks.size)
    }

}
