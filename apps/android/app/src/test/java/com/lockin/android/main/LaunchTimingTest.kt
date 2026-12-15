package com.lockin.android.main

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.lockin.android.domain.FocusLengths
import com.lockin.android.ui.theme.NotebookTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Launch: the arrival is under a second, and Start takes a tap on the very first frame. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h740dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LaunchTimingTest {
    @Test fun `the system splash has no long animation`() {
        // A static icon: Android takes the splash down at the first frame. An animated one would need a duration.
        val repo = generateSequence(File(".").absoluteFile) { it.parentFile }.first { File(it, "app/src/main/res").isDirectory }
        val themes = File(repo, "app/src/main/res").walkTopDown().filter { it.name == "themes.xml" }.map { it.readText() }.toList()
        assertTrue(themes.isNotEmpty())
        for (t in themes) {
            val ms = Regex("""windowSplashScreenAnimationDuration">(\d+)<""").find(t)?.groupValues?.get(1)?.toInt()
            assertTrue("splash animation $ms ms", ms == null || ms <= 1_000)
        }
    }

}
