package com.lockin.android.cloud

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.hasSetTextAction
import com.lockin.android.domain.UsernameCopy
import com.lockin.android.main.ChangeUsernameScreen
import com.lockin.android.ui.theme.NotebookTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Settings → Change username: starts from the current one, says what's wrong, saves the new one. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h740dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChangeUsernameUiTest {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    @Test fun `starts from the current name, refuses a hyphen, saves a good one`() {
        val saved = mutableListOf<String>()
        var done = 0
        var back = 0
        compose.setContent {
            NotebookTheme {
                ChangeUsernameScreen(onDone = { done++ }, onBack = { back++ }, current = { "focus_4821" }, save = { saved += it })
            }
        }
        compose.onNodeWithText(UsernameCopy.LINE).assertExists()
        compose.onNode(hasSetTextAction()).assertExists()
        compose.onNodeWithText("focus_4821").assertExists()

        compose.onNode(hasSetTextAction()).performTextReplacement("ana-b")
        compose.onNodeWithText("use letters, numbers and underscore only.").assertExists()
        compose.onNodeWithText(UsernameCopy.SAVE).assertIsNotEnabled()

        compose.onNode(hasSetTextAction()).performTextReplacement("ana_b")
        compose.onNodeWithText(UsernameCopy.SAVE).assertIsEnabled().performClick()
        compose.waitForIdle()
        assertEquals(listOf("ana_b"), saved)
        assertEquals(1, done)

        compose.onNodeWithText("Back").performClick()
        assertEquals(1, back)
    }

    @Test fun `a taken name says so and stays on the screen`() {
        var done = 0
        compose.setContent {
            NotebookTheme {
                ChangeUsernameScreen(onDone = { done++ }, current = { "focus_4821" }, save = { throw Cloud.UsernameTaken() })
            }
        }
        compose.onNode(hasSetTextAction()).performTextReplacement("bob")
        compose.onNodeWithText(UsernameCopy.SAVE).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("That username is taken. Pick another.").assertExists()
        assertTrue(done == 0)
    }
}
