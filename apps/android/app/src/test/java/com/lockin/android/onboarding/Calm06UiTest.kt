package com.lockin.android.onboarding

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import com.lockin.android.domain.Onboarding06Copy
import com.lockin.android.ui.theme.NotebookTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 3. Apps and 11. First session in the 0.6 words. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h740dp")
class Calm06UiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun `first session - one line from the length and the first app, Lock in or Not now`() {
        assertEquals("25 minutes. Then try opening TikTok.", Onboarding06Copy.firstBody(25, "TikTok"))
        assertEquals("50 minutes. Then try opening a blocked app.", Onboarding06Copy.firstBody(50, null))
        val taps = mutableListOf<String>()
        compose.setContent {
            NotebookTheme {
                FirstSession06Screen(listOf("TikTok", "YouTube"), 25, showParrot = false, progressStep = 10, onLockIn = { taps += "lock" }, onNotNow = { taps += "later" })
            }
        }
        compose.onNodeWithText(Onboarding06Copy.FIRST_TITLE).assertExists()
        compose.onNodeWithText("25 minutes. Then try opening TikTok.").assertExists()
        // Home's button: a plain tap doesn't start it, holding does.
        compose.onNodeWithText(com.lockin.android.domain.HomeCopy06.HOLD_LOCK_IN).assertExists()
        compose.onNodeWithContentDescription(com.lockin.android.domain.HomeCopy06.HOLD_LOCK_IN).performTouchInput { click() }
        compose.waitForIdle()
        assertEquals(emptyList<String>(), taps)
        compose.onNodeWithContentDescription(com.lockin.android.domain.HomeCopy06.HOLD_LOCK_IN).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnLongClick)
        compose.onNodeWithText(Onboarding06Copy.FIRST_NOT_NOW).performClick()
        assertEquals(listOf("lock", "later"), taps)
    }

    @Test fun `apps - the calm words, and the button waits for a pick`() {
        var next = 0
        compose.setContent { NotebookTheme { Apps06Screen(emptySet(), 2, {}, { next++ }) } }
        compose.onNodeWithText(Onboarding06Copy.APPS_TITLE).assertExists()
        compose.onNodeWithText(Onboarding06Copy.APPS_SMALL).assertExists()
        compose.onNodeWithText("Pick at least one app").assertIsNotEnabled()
    }

    @Test fun `apps - three picked, Block 3 apps`() {
        var next = 0
        compose.setContent { NotebookTheme { Apps06Screen(setOf("a", "b", "c"), 2, {}, { next++ }) } }
        compose.onNodeWithText("Block 3 apps").assertIsEnabled().performClick()
        assertEquals(1, next)
    }
}
