package com.lockin.android.main

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onLast
import com.lockin.android.domain.PlanText
import com.lockin.android.ui.theme.NotebookTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A paused app's limit screen: one plain line over the wait-free chips, then the chips. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h740dp-xxhdpi")
class LimitEditCopyUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun `after Open anyway - one line, then the chips`() {
        var picked = -1
        compose.setContent {
            NotebookTheme {
                LimitEditScreen(
                    item = LimitItem("com.example.video", "YouTube", null, null, 10),
                    usedMin = 0, isGroup = false, members = emptyList(), cooldownMin = 5,
                    onLimit = {}, onPause = {}, onCooldown = { picked = it }, onMembers = {}, onDone = {},
                )
            }
        }
        compose.onNodeWithText("After you tap Open anyway, skip the pause for:").assertExists()
        assertEquals("After you tap Open anyway, skip the pause for:", PlanText.SKIP_PAUSE)
        assertEquals(0, compose.onAllNodesWithText("No pause for", substring = true).fetchSemanticsNodes().size)
        assertEquals(0, compose.onAllNodesWithText("After \"open anyway\"").fetchSemanticsNodes().size)
        // The limit chips have a "15 min" too; the wait-free chips come after the line.
        compose.onAllNodesWithText("15 min").onLast().performClick()
        assertEquals(15, picked)
    }
}
