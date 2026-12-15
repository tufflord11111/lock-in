package com.lockin.android.qa

import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import com.lockin.android.billing.FakeBilling
import com.lockin.android.billing.Offer
import com.lockin.android.billing.PaywallActions
import com.lockin.android.billing.PaywallCopy
import com.lockin.android.billing.OfferScreen
import com.lockin.android.billing.Plan
import com.lockin.android.billing.OfferWeek
import com.lockin.android.domain.FinishKind
import com.lockin.android.domain.SessionText
import com.lockin.android.main.Finish06Screen
import com.lockin.android.main.FuseScreen
import com.lockin.android.main.Session06Screen
import com.lockin.android.ui.theme.NotebookTheme
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.Locale

/**
 * The QA matrix, as PNGs: each screen on 360 dp at text 1.0 / 1.3 / 2.0, 320 × 568 at 1.3, and the en-XA pseudo-locale.
 * Runs only on request (a file `build/qa-screens` holding the output folder), so the normal suite never writes
 * anything. Each capture also runs the audit's cut-off checks and appends what it finds to `problems.txt` there.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class QaScreensTest(private val screen: String, private val config: String) {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    companion object {
        private val CONFIGS = mapOf(
            "360-1.0" to ("w360dp-h740dp-xxhdpi" to 1.0f),
            "360-1.3" to ("w360dp-h740dp-xxhdpi" to 1.3f),
            "360-2.0" to ("w360dp-h740dp-xxhdpi" to 2.0f),
            "320x568-1.3" to ("w320dp-h568dp-xxhdpi" to 1.3f),
            "360-en-XA" to ("en-rXA-w360dp-h740dp-xxhdpi" to 1.0f),
        )
        private val SCREENS = listOf("paywall", "session", "break-sheet", "break", "finish")

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0} {1}")
        fun params(): List<Array<Any>> = SCREENS.flatMap { s -> CONFIGS.keys.map { c -> arrayOf<Any>(s, c) } }
    }

    private val out: File? = File("build/qa-screens").takeIf { it.isFile }?.readText()?.trim()?.let(::File)

    private val offers = listOf(
        Offer("yearly", null, "y", FakeBilling.YEARLY),
        Offer("yearly", "trial-7d", "yt", FakeBilling.YEARLY, 7),
        Offer("monthly", null, "m", FakeBilling.MONTHLY),
    )

    private val session = @Composable {
        Session06Screen(
            lengthMs = 25 * 60_000L, remainingMs = 18 * 60_000L + 42_000, endsAt = "10:12 am",
            bailOutsLeft = 1, showParrot = true, refusal = null, onBail = {}, onBack = {},
            whyLine = "for study",
        )
    }

    private fun content(): @Composable () -> Unit = when (screen) {
        "paywall" -> { {
            OfferScreen(
                OfferWeek(com.lockin.android.domain.WeekNumber(21, false), "studying"),
                PaywallCopy.build(offers, trialUsed = false, selected = Plan.YEARLY, locale = Locale("en", "SG")),
                false, false, null, true, PaywallActions({}, {}, {}, {}, {}, {}), onClose = {},
            )
        } }
        "session", "break-sheet" -> session
        "break" -> { { FuseScreen(fuseMs = 5 * 60_000L, endsInMs = 4 * 60_000L + 20_000, showParrot = true, onKeepGoing = {}, onBack = {}) } }
        "finish" -> { {
            Finish06Screen(
                kind = FinishKind.Completed, minutes = 25, why = "study", devices = null, streakDays = 3, showParrot = true,
                showBackup = true, onBackUp = {}, onConnect = {}, onDone = {}, sameTime = "at 9:40 for 25 min",
            )
        } }
        else -> error(screen)
    }

    private fun drawWindows(): Bitmap {
        val wmg = Class.forName("android.view.WindowManagerGlobal").getMethod("getInstance").invoke(null)
        val field = wmg.javaClass.getDeclaredField("mViews").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val all = field.get(wmg) as List<android.view.View>
        val views = all.filter { it.isAttachedToWindow && it.width > 0 }
        val base = compose.activity.window.decorView
        val bmp = Bitmap.createBitmap(base.width, base.height, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bmp)
        canvas.drawColor(android.graphics.Color.WHITE)
        val at = IntArray(2)
        for (v in views) {
            v.getLocationOnScreen(at)
            canvas.save()
            canvas.translate(at[0].toFloat(), at[1].toFloat())
            v.draw(canvas)
            canvas.restore()
        }
        return bmp
    }

    @Test fun capture() {
        val dir = out
        assumeTrue("only on request (build/qa-screens)", dir != null)
        val (qualifiers, scale) = CONFIGS.getValue(config)
        RuntimeEnvironment.setQualifiers(qualifiers)
        val body = content()
        compose.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale)) { NotebookTheme { body() } }
        }
        if (screen == "break-sheet") compose.onNodeWithText(SessionText.NEED_A_BREAK).performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(3_000)
        compose.waitForIdle()

        val roots = compose.onAllNodes(isRoot())
        // Every window drawn in order (the sheet is its own window, over the screen). captureToImage waits for a
        // quiet frame, which the idling parrot never gives under Robolectric; drawing the views needs none.
        val shot = drawWindows()
        dir!!.mkdirs()
        File(dir, "p4-$screen-$config.png").outputStream().use { shot.compress(Bitmap.CompressFormat.PNG, 100, it) }

        val root = roots[0].fetchSemanticsNode().boundsInRoot
        val problems = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true)
            .fetchSemanticsNodes().mapNotNull { n ->
                val rs = mutableListOf<TextLayoutResult>()
                n.config[SemanticsActions.GetTextLayoutResult].action?.invoke(rs)
                val r = rs.firstOrNull() ?: return@mapNotNull null
                val ell = (0 until r.lineCount).any { r.isLineEllipsized(it) }
                val wide = (0 until r.lineCount).any { r.getLineRight(it) - r.getLineLeft(it) > r.size.width + 1f }
                val past = n.boundsInRoot.right > root.right + 0.5f || n.boundsInRoot.left < root.left - 0.5f
                if (r.didOverflowHeight || ell || wide || past) "p4-$screen-$config: \"${r.layoutInput.text.text}\" height=${r.didOverflowHeight} ellipsized=$ell wide=$wide past=$past" else null
            }
        synchronized(QaScreensTest::class.java) {
            File(dir, "problems.txt").appendText(problems.joinToString("") { "$it\n" })
        }
    }
}
