package com.lockin.android.qa

import android.graphics.Bitmap
import android.os.Looper
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import com.lockin.android.ui.theme.NotebookTheme
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Every Onboarding V2 and Phase 2 screen at 360 dp, text 1.0 and 1.3, as PNGs. Only on request:
 * docs/screens/build_onboarding_v2.py writes the output folder into build/<set>-screens first. Text cut off goes to
 * problems.txt.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OnboardingV2GalleryTest(private val set: String, private val id: String, private val scale: Float) {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0} {1} {2}")
        fun params(): List<Array<Any>> = SETS.flatMap { (set, shots) -> shots.flatMap { s -> listOf(1.0f, 1.3f).map { arrayOf<Any>(set, s.id, it) } } }

        private val SETS = mapOf("onboarding-v2" to OnboardingV2Shots.all, "phase2" to Phase2Shots.all, "phase3" to Phase3Shots.all)
    }

    private val out: File? = File("build/$set-screens").takeIf { it.isFile }?.readText()?.trim()?.let(::File)

    private fun draw(): Bitmap {
        val wmg = Class.forName("android.view.WindowManagerGlobal").getMethod("getInstance").invoke(null)
        val field = wmg.javaClass.getDeclaredField("mViews").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val views = (field.get(wmg) as List<android.view.View>).filter { it.isAttachedToWindow && it.width > 0 }
        val base = compose.activity.window.decorView
        val bmp = Bitmap.createBitmap(base.width, base.height, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bmp)
        canvas.drawColor(android.graphics.Color.WHITE)
        val at = IntArray(2)
        for (v in views) {
            v.getLocationOnScreen(at)
            canvas.save(); canvas.translate(at[0].toFloat(), at[1].toFloat()); v.draw(canvas); canvas.restore()
        }
        return Bitmap.createScaledBitmap(bmp, 720, bmp.height * 720 / bmp.width, true)
    }

    @Test fun capture() {
        val dir = out
        assumeTrue("only on request (build/$set-screens)", dir != null)
        val shots = SETS.getValue(set)
        val shot = shots.first { it.id == id }
        RuntimeEnvironment.setQualifiers("w360dp-h740dp-xxhdpi")
        if (shot.at != null) compose.mainClock.autoAdvance = false
        compose.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale)) { NotebookTheme { OnboardingV2Shots.Framed(shot) } }
        }
        // The parrot cuts its frames on a background thread: give it a moment, then draw again.
        if (shot.at != null) repeat((shot.at / 50).toInt()) {
            compose.mainClock.advanceTimeBy(50)
            Thread.sleep(8)
        } else repeat(3) {
            compose.mainClock.advanceTimeBy(1_000)
            compose.waitForIdle()
            Thread.sleep(300)
        }
        shadowOf(Looper.getMainLooper()).idle()
        compose.waitForIdle()
        val root = compose.onAllNodes(isRoot()).fetchSemanticsNodes().first().boundsInRoot
        val problems = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true)
            .fetchSemanticsNodes().mapNotNull { n ->
                val rs = mutableListOf<TextLayoutResult>()
                n.config[SemanticsActions.GetTextLayoutResult].action?.invoke(rs)
                val r = rs.firstOrNull() ?: return@mapNotNull null
                val cut = (0 until r.lineCount).any { r.isLineEllipsized(it) || r.getLineRight(it) - r.getLineLeft(it) > r.size.width + 1f }
                val past = n.boundsInRoot.right > root.right + 0.5f || n.boundsInRoot.left < root.left - 0.5f
                r.layoutInput.text.text.takeIf { it != "✓" && (r.didOverflowHeight || cut || past) }
            }
        val scrolls = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollBy)).fetchSemanticsNodes()
            .any { (it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)?.maxValue?.invoke() ?: 0f) > 1f }
        dir!!.mkdirs()
        val name = "%02d-%s--%s.png".format(shots.indexOf(shot) + 1, id, scale)
        File(dir, name).outputStream().use { draw().compress(Bitmap.CompressFormat.PNG, 100, it) }
        File(dir, "shots.tsv").appendText(listOf(name, shot.title, scale.toString(), shot.note + if (scrolls) " (scrolls at this size)" else "").joinToString("\t") + "\n")
        if (problems.isNotEmpty()) File(dir, "problems.txt").appendText(problems.joinToString("") { "$name: $it\n" })
    }
}
