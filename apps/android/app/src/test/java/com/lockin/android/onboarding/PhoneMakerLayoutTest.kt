package com.lockin.android.onboarding

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import com.lockin.android.domain.PhoneMaker
import com.lockin.android.domain.PhoneMakerCopy06
import com.lockin.android.ui.PAGE_BOTTOM
import com.lockin.android.ui.theme.NotebookTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The phone-maker screen at the owner's phone size (360 dp, density 3.0): for every brand, nothing that scrolls
 * reaches into Done / Skip, and Open settings, scrolled to, sits whole above them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h740dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhoneMakerLayoutTest {
    @get:Rule val compose = createComposeRule()

    private val brands = listOf(
        PhoneMaker.Huawei to "Huawei", PhoneMaker.Xiaomi to "Redmi", PhoneMaker.Oppo to "Oppo",
        PhoneMaker.Vivo to "Vivo", PhoneMaker.Samsung to "Samsung",
    )

    private fun check(scale: Float) {
        var current by androidx.compose.runtime.mutableStateOf(brands.first())
        compose.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale)) {
                NotebookTheme {
                    androidx.compose.runtime.key(current) {
                        PhoneSettingsScreen(current.first, 8, {}, {}, brand = current.second, onBack = {})
                    }
                }
            }
        }
        for (b in brands) {
            current = b
            compose.waitForIdle()
            val where = "${b.second} at text $scale"
            val bottom = compose.onNodeWithTag(PAGE_BOTTOM).fetchSemanticsNode().boundsInRoot
            fun noneInBottom() {
                val texts = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true).fetchSemanticsNodes()
                for (n in texts) {
                    val r = n.boundsInRoot
                    if (r.width <= 0f || r.height <= 0f) continue
                    val inBottom = r.top >= bottom.top - 0.5f
                    val above = r.bottom <= bottom.top + 0.5f
                    assertTrue("$where: \"${n.config[SemanticsProperties.Text].joinToString()}\" $r reaches into $bottom", inBottom || above)
                }
            }
            noneInBottom()
            compose.onNodeWithText(PhoneMakerCopy06.OPEN).performScrollTo()
            compose.waitForIdle()
            noneInBottom()
            val open = compose.onNodeWithText(PhoneMakerCopy06.OPEN).fetchSemanticsNode().boundsInRoot
            assertTrue("$where: Open settings $open not whole above $bottom", open.height > 20f && open.bottom <= bottom.top + 0.5f)
        }
    }

    @Test fun `every brand, text 1_0`() = check(1.0f)

    @Test fun `every brand, text 1_3`() = check(1.3f)
}
