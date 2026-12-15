package com.lockin.android.main

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import com.lockin.android.cloud.GoogleCopy
import com.lockin.android.ui.theme.NotebookTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** "Continue with Google" sits above the email option wherever an account is made or opened. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ContinueWithGoogleUiTest {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    private fun top(text: String, substring: Boolean = false) =
        compose.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().first().boundsInRoot.top

    private fun assertAbove(upper: String, lower: String, substring: Boolean = false) {
        val a = top(upper); val b = top(lower, substring)
        assertTrue("$upper ($a) should sit above $lower ($b)", a < b)
    }

    @Test fun `sign in - Google above the email fields`() {
        compose.setContent { NotebookTheme { SignInScreen({}, {}, {}) } }
        compose.onNodeWithText(GoogleCopy.BUTTON).assertExists()
        assertAbove(GoogleCopy.BUTTON, GoogleCopy.OR)
        assertAbove(GoogleCopy.OR, "Email")
    }

    @Test fun `create account - Google above the email fields`() {
        compose.setContent { NotebookTheme { CreateAccountScreen({}) } }
        assertAbove(GoogleCopy.BUTTON, "Email")
    }

}
