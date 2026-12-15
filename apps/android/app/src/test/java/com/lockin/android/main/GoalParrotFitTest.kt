package com.lockin.android.main

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import com.lockin.android.domain.FinishKind
import com.lockin.android.parrot.LWHITE_TAG
import com.lockin.android.parrot.PARROT_TAG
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
 * L.White and his branch stay whole: on "Goal done" and "Locked in." at every size, and the branch itself never ends
 * in a straight cut (both ends are rounded and inked, so it looks finished wherever a screen puts it).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GoalParrotFitTest {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    private fun showAndCheck(fontScale: Float, tag: String = PARROT_TAG, screen: @Composable () -> Unit = {
        GoalScreen(sessions = 5, showParrot = true, onDone = {})
    }) {
        compose.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, fontScale)) {
                NotebookTheme { screen() }
            }
        }
        compose.waitForIdle()
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val parrots = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes()
        assertEquals("the parrot shows", 1, parrots.size)
        val b = parrots.single().boundsInRoot
        assertTrue("parrot has a size", b.width > 0f && b.height > 0f)
        assertTrue("parrot $b cut by the screen $root", b.left >= root.left - 0.5f && b.right <= root.right + 0.5f && b.top >= root.top - 0.5f)
    }

    @Test @Config(qualifiers = "w411dp-h891dp") fun `a normal phone`() = showAndCheck(1f)
    @Test @Config(qualifiers = "w411dp-h891dp") fun `a normal phone at 1_3`() = showAndCheck(1.3f)
    @Test @Config(qualifiers = "w360dp-h640dp") fun `a short phone`() = showAndCheck(1f)
    @Test @Config(qualifiers = "w360dp-h640dp") fun `a short phone at 1_3`() = showAndCheck(1.3f)
    @Test @Config(qualifiers = "w320dp-h568dp") fun `the smallest phone at 1_3`() = showAndCheck(1.3f)
    @Test @Config(qualifiers = "w891dp-h411dp-land") fun `on its side`() = showAndCheck(1f)
    @Test @Config(qualifiers = "sw800dp-w1280dp-h800dp-land") fun `a tablet`() = showAndCheck(1f)

    // ── "Locked in." (the finish screen) ──────────────────────────────────────────────────────────────────────
    private fun lockedIn(fontScale: Float) = showAndCheck(fontScale, LWHITE_TAG) {
        Finish06Screen(
            kind = FinishKind.Completed, minutes = 25, why = "study", devices = 1, streakDays = 3, showParrot = true,
            showBackup = false, onBackUp = {}, onConnect = {}, onDone = {},
        )
    }
    @Test @Config(qualifiers = "w360dp-h740dp") fun `locked in - 360 at 1_0`() = lockedIn(1f)
    @Test @Config(qualifiers = "w360dp-h740dp") fun `locked in - 360 at 1_3`() = lockedIn(1.3f)
    @Test @Config(qualifiers = "w320dp-h568dp") fun `locked in - the smallest phone at 1_3`() = lockedIn(1.3f)
    @Test @Config(qualifiers = "w891dp-h411dp-land") fun `locked in - on its side`() = lockedIn(1f)
    @Test @Config(qualifiers = "sw800dp-w1280dp-h800dp-land") fun `locked in - a tablet`() = lockedIn(1f)

    // ── The branch art: no straight cut at either end ─────────────────────────────────────────────────────────
    // Every row's last (and first) solid pixel is the dark outline, never bare bark: an end drawn round and inked.
    @Test fun `the branch is rounded and inked at both ends`() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val bmp = context.assets.open("parrot/branch@2x.png").use { android.graphics.BitmapFactory.decodeStream(it) }
        val bare = mutableListOf<String>()
        for (y in 0 until bmp.height) {
            val solid = (0 until bmp.width).filter { android.graphics.Color.alpha(bmp.getPixel(it, y)) > 200 }
            if (solid.isEmpty()) continue
            for ((end, x) in listOf("right" to solid.last(), "left" to solid.first())) {
                val c = bmp.getPixel(x, y)
                val sum = android.graphics.Color.red(c) + android.graphics.Color.green(c) + android.graphics.Color.blue(c)
                if (sum >= 330) bare += "$end end, row $y"
            }
        }
        assertTrue("bare bark at a branch end (a straight cut): ${bare.take(5)}", bare.isEmpty())
    }
}
