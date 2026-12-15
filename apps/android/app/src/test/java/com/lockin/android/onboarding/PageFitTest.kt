package com.lockin.android.onboarding

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import com.lockin.android.domain.OnboardingV2Copy
import com.lockin.android.domain.TriedBefore
import com.lockin.android.qa.OnboardingV2Shots
import com.lockin.android.ui.PAGE_BOTTOM
import com.lockin.android.ui.theme.NotebookTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The screens that must be whole without scrolling on a 360 dp phone (660 dp between its bars), text 1.0 to 1.3. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h660dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PageFitTest {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    private fun show(scale: Float, id: String, content: (@androidx.compose.runtime.Composable () -> Unit)? = null) {
        compose.setContent {
            val d = LocalDensity.current
            val shot = OnboardingV2Shots.all.first { it.id == id }
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale)) {
                NotebookTheme { OnboardingV2Shots.Framed(if (content == null) shot else OnboardingV2Shots.Shot(id, "", "", content = content)) }
            }
        }
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
    }

    private fun assertNoScroll() {
        val left = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollBy)).fetchSemanticsNodes()
            .map { it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)?.maxValue?.invoke() ?: 0f }
        assertEquals(listOf(0f), left)
    }

    private fun followThrough(scale: Float, tried: TriedBefore) {
        show(scale, "follow-through") { FollowThroughScreen(tried, 11) {} }
        assertNoScroll()
        compose.onNodeWithText(tried.line).assertExists()
        val edge = compose.onNodeWithTag(PAGE_BOTTOM).fetchSemanticsNode().boundsInRoot.top
        assertTrue(compose.onNodeWithText(OnboardingV2Copy.FOLLOW_PROGRESS_BODY).fetchSemanticsNode().boundsInRoot.bottom < edge)
    }

    @Test fun `follow through, 1_3, wellbeing`() = followThrough(1.3f, TriedBefore.Wellbeing)
    @Test fun `follow through, 1_3, deleting`() = followThrough(1.3f, TriedBefore.Deleting)
    @Test fun `follow through, 1_3, blockers`() = followThrough(1.3f, TriedBefore.Blockers)
    @Test fun `follow through, 1_3, willpower`() = followThrough(1.3f, TriedBefore.Willpower)
    @Test fun `follow through, 1_0`() = followThrough(1.0f, TriedBefore.Blockers)

    private fun firstSession(scale: Float, id: String) {
        show(scale, id)
        assertNoScroll()
        val edge = compose.onNodeWithTag(PAGE_BOTTOM).fetchSemanticsNode().boundsInRoot.top
        // His scene (branch and all) is drawn inside the part above the button.
        val bird = compose.onNodeWithTag(com.lockin.android.parrot.LWHITE_TAG, useUnmergedTree = true).fetchSemanticsNode()
        assertTrue("${bird.boundsInRoot} is past $edge", bird.positionInRoot.y + bird.size.height <= edge + 0.5f)
        assertEquals(bird.size.height.toFloat(), bird.boundsInRoot.height, 1f)
    }

    @Test fun `first session, 1_3 - the parrot is whole above the button`() = firstSession(1.3f, "first-session")
    @Test fun `first session on the free version, 1_3 - the parrot is whole above the button`() = firstSession(1.3f, "free-first-session")
    @Test fun `first session, 1_0 - the parrot is whole above the button`() = firstSession(1.0f, "first-session")
}
