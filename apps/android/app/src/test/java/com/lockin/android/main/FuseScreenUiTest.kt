package com.lockin.android.main

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.lockin.android.domain.PickableApp
import com.lockin.android.domain.SessionText
import com.lockin.android.ui.theme.NotebookTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The fuse: "Keep going" is the main button, under the ring, in view without scrolling at 1.0 and 1.3 on tall and
 * short phones; two short lines, no boxed paragraphs. 24dp above and below stand in for the system bars.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FuseScreenUiTest {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private var kept = 0

    private fun show(fontScale: Float, parrot: Boolean = true) = compose.setContent {
        val d = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(d.density, fontScale)) {
            NotebookTheme {
                Box(Modifier.padding(vertical = 24.dp)) {
                    FuseScreen(fuseMs = 5 * 60_000L, endsInMs = 4 * 60_000L + 20_000, showParrot = parrot, onKeepGoing = { kept++ }, onBack = {})
                }
            }
        }
    }

    private fun bounds(text: String) = compose.onNodeWithText(text).fetchSemanticsNode().boundsInRoot

    private fun assertInView(text: String) {
        val node = bounds(text)
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val bar = 24 * compose.activity.resources.displayMetrics.density
        assertTrue("$text: $node not in view in $root", node.top >= root.top + bar - 0.5f && node.bottom <= root.bottom - bar + 0.5f)
    }

    private fun assertFuse() {
        assertInView(SessionText.KEEP_GOING)
        assertInView("Your apps open in 4:20.")
        assertTrue("under the ring", bounds(SessionText.KEEP_GOING).top >= bounds("4:20").bottom)
    }

    @Test fun `keep going in view at 1_0`() { show(1f); assertFuse() }

    @Test fun `keep going in view at 1_3`() { show(1.3f); assertFuse() }

    @Test @Config(qualifiers = "w360dp-h640dp")
    fun `keep going in view on a short phone at 1_0`() { show(1f); assertFuse() }

    @Test @Config(qualifiers = "w360dp-h640dp")
    fun `keep going in view on a short phone at 1_3`() { show(1.3f); assertFuse() }

    @Test fun `two short lines, no boxed paragraphs, and keep going works`() {
        show(1f, parrot = false)
        compose.onNodeWithText(SessionText.FUSE_STILL_THERE).assertExists()
        compose.onNodeWithText("Your apps stay blocked until the fuse runs out.").assertDoesNotExist()
        compose.onNodeWithText("won't count toward", substring = true).assertDoesNotExist()
        compose.onNodeWithText("still be there in 5 minutes", substring = true).assertDoesNotExist()
        compose.onNodeWithText(SessionText.KEEP_GOING).performClick()
        assertEquals(1, kept)
    }

    @Test fun `the rules moved into the sheet before the hold`() {
        compose.setContent {
            NotebookTheme {
                Session06Screen(
                    lengthMs = 25 * 60_000L, remainingMs = 18 * 60_000L, endsAt = "10:12 am",
                    bailOutsLeft = 1, showParrot = false,
                    refusal = null, onBail = {}, onBack = {},
                )
            }
        }
        compose.onNodeWithText(SessionText.NEED_A_BREAK).performClick()
        compose.onNodeWithText(SessionText.BREAK_RULES).assertExists()
    }

    @Test fun `the countdown line reads the time left`() {
        assertEquals("Your apps open in 4:20.", SessionText.appsOpenIn(4 * 60_000L + 20_000))
        assertEquals("Your apps open in 0:05.", SessionText.appsOpenIn(5_000))
    }
}
