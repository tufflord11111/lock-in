package com.lockin.android

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyChild
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.lockin.android.main.SessionScreen
import com.lockin.android.ui.theme.NotebookTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The 2-second hold's accessible alternative: a "bail out" custom action that asks before lighting the fuse. */
@RunWith(AndroidJUnit4::class)
class BailOutAccessibilityTest {

    @get:Rule val rule = createComposeRule()

    @Test fun bailOutActionAsksFirstAndCancelDoesNothing() {
        var bailed = 0
        rule.setContent {
            NotebookTheme {
                SessionScreen(
                    lengthMs = 120_000, remainingMs = 60_000, endsAt = "3:40 pm", apps = emptyList(),
                    bailOutsLeft = 1, showParrot = false, refusal = null, onBail = { bailed++ },
                )
            }
        }
        val button = rule.onNode(
            hasAnyChild(hasText("hold to bail out")) and SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions),
        )
        val node = button.fetchSemanticsNode()
        assertEquals(Role.Button, node.config[SemanticsProperties.Role])
        val actions = node.config[SemanticsActions.CustomActions]
        assertEquals(listOf("bail out"), actions.map { it.label })

        // The action opens the confirm dialog; nothing is lit yet.
        rule.runOnUiThread { actions.first().action() }
        rule.onNodeWithText("start the 5-minute bail-out?").assertIsDisplayed()
        assertEquals(0, bailed)

        // "cancel" closes it and still nothing is lit.
        rule.onNodeWithText("cancel").performClick()
        rule.onNodeWithText("start the 5-minute bail-out?").assertDoesNotExist()
        assertEquals(0, bailed)

        // "start it" lights the fuse, once.
        rule.runOnUiThread { actions.first().action() }
        rule.onNodeWithText("start it").performClick()
        rule.waitForIdle()
        assertEquals(1, bailed)
        rule.onNodeWithText("start the 5-minute bail-out?").assertDoesNotExist()
    }
}
