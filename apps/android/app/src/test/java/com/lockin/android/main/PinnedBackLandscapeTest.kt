package com.lockin.android.main

import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import com.lockin.android.ui.LocalBack
import com.lockin.android.ui.PINNED_BACK
import com.lockin.android.ui.theme.NotebookTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Landscape on a short screen: Settings' Back stays whole at the top while the page scrolls under it. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w780dp-h360dp-land-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PinnedBackLandscapeTest {
    @get:Rule val compose = createComposeRule()

    @Test fun `Back stays whole at the top of Settings while it scrolls`() {
        var back = 0
        compose.setContent {
            NotebookTheme {
                CompositionLocalProvider(LocalBack provides { back++ }) {
                    SettingsPage("Settings") { repeat(30) { Text("row $it") } }
                }
            }
        }
        fun check(when_: String) {
            // The word itself (the tagged row reports its 48 dp touch area, not what's drawn).
            val pinned = compose.onNodeWithText("Back", useUnmergedTree = true).fetchSemanticsNode()
            compose.onNodeWithTag(PINNED_BACK).assertExists()
            val shown = pinned.boundsInRoot
            assertTrue("$when_: Back $shown cut (size ${pinned.layoutInfo.coordinates.size})", kotlin.math.abs(shown.height - pinned.layoutInfo.coordinates.size.height) < 1f && shown.height > 0f)
            val title = compose.onNodeWithText("Settings").fetchSemanticsNode().boundsInRoot
            assertTrue("$when_: Back $shown not above the page $title", shown.bottom <= title.top + 0.5f || title.height == 0f)
        }
        check("at the top")
        compose.onRoot().performTouchInput { swipeUp() }
        compose.onRoot().performTouchInput { swipeUp() }
        compose.waitForIdle()
        check("scrolled")
        compose.onNodeWithText("Back").performClick()
        assertEquals(1, back)
    }
}
