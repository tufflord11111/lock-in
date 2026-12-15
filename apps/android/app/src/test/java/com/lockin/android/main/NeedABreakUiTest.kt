package com.lockin.android.main

import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyChild
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.semantics.SemanticsActions
import com.lockin.android.domain.PickableApp
import com.lockin.android.domain.SessionText
import com.lockin.android.ui.theme.NotebookTheme
import androidx.compose.ui.test.onRoot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The session's way out: a small "Need a break?" link, then a confirm sheet that holds the hold. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class NeedABreakUiTest {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private var bails = 0

    private fun show(left: Int = 1) = compose.setContent {
        NotebookTheme {
            Session06Screen(
                lengthMs = 25 * 60_000L, remainingMs = 18 * 60_000L, endsAt = "10:12 am",
                bailOutsLeft = left, showParrot = false,
                refusal = null, onBail = { bails++ }, onBack = {},
            )
        }
    }

    private fun hold() = compose.onNode(
        SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions) and hasAnyChild(hasText("Hold to take a break")),
    )

    @Test fun `the screen has the small link, not the big hold button`() {
        show()
        compose.onNodeWithText(SessionText.NEED_A_BREAK).assertExists()
        compose.onNodeWithText("Hold to take a break").assertDoesNotExist()
        compose.onNodeWithText("Hold 2 s", substring = true).assertDoesNotExist()
    }

    @Test fun `the link sits at the foot of the screen, even with large text`() {
        compose.setContent {
            val d = androidx.compose.ui.platform.LocalDensity.current
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(d.density, 1.3f),
            ) {
                NotebookTheme {
                    Session06Screen(
                        lengthMs = 25 * 60_000L, remainingMs = 18 * 60_000L, endsAt = "10:12 am",
                        bailOutsLeft = 1, showParrot = false,
                        refusal = null, onBail = {}, onBack = {},
                    )
                }
            }
        }
        val link = compose.onNodeWithText(SessionText.NEED_A_BREAK).fetchSemanticsNode().boundsInRoot
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val dp = compose.activity.resources.displayMetrics.density
        // Only the bottom padding and the link's touch target between it and the screen's foot.
        assertTrue("link ends at ${link.bottom / dp}dp of ${root.bottom / dp}dp", root.bottom - link.bottom <= 40 * dp)
    }

    @Test fun `the link opens the sheet in plain words, and nothing starts`() {
        show()
        compose.onNodeWithText(SessionText.NEED_A_BREAK).performClick()
        compose.onNodeWithText("Take a 5-minute break?").assertExists()
        compose.onNodeWithText("After 5 minutes your apps open. Today's session won't count. You have 1 break left today.").assertExists()
        compose.onNodeWithText("Hold to take a break").assertExists()
        assertEquals(0, bails)
    }

    @Test fun `keep going closes the sheet without bailing`() {
        show()
        compose.onNodeWithText(SessionText.NEED_A_BREAK).performClick()
        compose.onNodeWithText(SessionText.KEEP_GOING).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(SessionText.BREAK_TITLE).assertDoesNotExist()
        assertEquals(0, bails)
    }

    @Test fun `the hold's accessible action bails out once, from the sheet`() {
        show()
        compose.onNodeWithText(SessionText.NEED_A_BREAK).performClick()
        val node = hold().fetchSemanticsNode()
        val action = node.config[SemanticsActions.CustomActions].first { it.label == "Take a break" }
        compose.runOnUiThread { action.action() }
        compose.waitForIdle()
        assertEquals(1, bails)
        compose.onNodeWithText(SessionText.BREAK_TITLE).assertDoesNotExist()
    }

    @Test fun `with none left the sheet says so`() {
        show(left = 0)
        compose.onNodeWithText(SessionText.NEED_A_BREAK).performClick()
        compose.onNodeWithText("You have no breaks left today.", substring = true).assertExists()
    }
}
