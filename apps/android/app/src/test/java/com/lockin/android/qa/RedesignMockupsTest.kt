package com.lockin.android.qa

import android.graphics.Bitmap
import android.os.Looper
import androidx.compose.runtime.Composable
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
import com.lockin.android.billing.TrialReminder
import com.lockin.android.redesign.FinishMock
import com.lockin.android.redesign.HomeNewMock
import com.lockin.android.redesign.HomeThreeMock
import com.lockin.android.redesign.PaywallMock
import com.lockin.android.redesign.SessionMock
import com.lockin.android.redesign.Timeline
import com.lockin.android.redesign.WelcomeMock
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
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The 0.6 redesign's phase-1 mockups (docs/redesign/0.6-REDESIGN.md), drawn like the gallery: 360 dp at text 1.0 and
 * 1.3, fake answers, into the same `build/gallery-screens` folder under the flow "Redesign". Opt-in like the gallery.
 * It also checks the doc's two layout promises: no text cut off, and the paywall's button fully on screen at 1.3.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RedesignMockupsTest(private val id: String, private val config: String) {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    class Mock(val id: String, val title: String, val note: String, val content: @Composable () -> Unit)

    companion object {
        private val CONFIGS = mapOf("360-1.0" to 1.0f, "360-1.3" to 1.3f)

        /** A trial started Thursday 10 Dec 2026 in Singapore: the reminder and charge days from the app's own rule. */
        val TIMELINE: Timeline = run {
            val zone = ZoneId.of("Asia/Singapore")
            val start = ZonedDateTime.of(2026, 12, 10, 10, 0, 0, 0, zone).toInstant().toEpochMilli()
            val end = start + TrialReminder.TRIAL_DAYS * TrialReminder.DAY_MS
            val f = DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK)
            fun day(ms: Long) = f.format(Instant.ofEpochMilli(ms).atZone(zone))
            Timeline(day(TrialReminder.due(end)), day(end), "S$44.98")
        }

        val MOCKS = listOf(
            Mock("rd-welcome", "Welcome", "The connected-system headline and the loophole line; one button, one quiet link.") { WelcomeMock() },
            Mock("rd-home-new", "Home · new user", "Parrot, one Lock in button (tap the time for lengths) and the device row. No tabs yet.") { HomeNewMock() },
            Mock("rd-home-3", "Home · after 3 sessions", "Tabs unlocked (Plan after 1, Progress after 3, one-time dot); the streak line: 3 days in a row. L.White noticed.") { HomeThreeMock() },
            Mock("rd-session", "Session", "L.White has landed on the ring and sleeps; both devices locked; the break is a quiet link.") { SessionMock() },
            Mock("rd-paywall-without", "Paywall · Without Lock-In", "21 h on your phone this week; the strip in their apps' colours with a hatched laptop cap (no number); L.White sad beside it.") {
                PaywallMock(with = false, t = TIMELINE)
            },
            Mock("rd-paywall-with", "Paywall · With Lock-In", "About 10 h back for study; the same bars, bottom half grey (still yours), top half blue (back for study); L.White happy on Sunday's bar. The toggle recolours bottom-up in 400 ms and L.White hops (reduce motion: crossfade).") {
                PaywallMock(with = true, t = TIMELINE)
            },
            Mock("rd-paywall-monthly", "Paywall · monthly picked", "After tapping \"or S$7.98/month, no trial\": the button reads Subscribe monthly; the free week goes back behind the yearly line.") {
                PaywallMock(with = true, t = TIMELINE, monthly = true)
            },
            Mock("rd-finish", "Finish · two devices", "Locked in on 2 devices; Same time tomorrow? as the one button.") { FinishMock(devices = true) },
            Mock("rd-finish-phone", "Finish · phone only", "No laptop connected: plainly \"Phone only\", one quiet Connect your laptop link, no shaming.") { FinishMock(devices = false) },
        )

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0} {1}")
        fun params(): List<Array<Any>> = MOCKS.flatMap { m -> CONFIGS.keys.map { arrayOf<Any>(m.id, it) } }
    }

    private val out: File? = File("build/gallery-screens").takeIf { it.isFile }?.readText()?.trim()?.let(::File)

    private fun drawWindows(): Bitmap {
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
        assumeTrue("only on request (build/gallery-screens)", dir != null)
        val mock = MOCKS.first { it.id == id }
        val scale = CONFIGS.getValue(config)
        RuntimeEnvironment.setQualifiers("w360dp-h740dp-xxhdpi")
        compose.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale)) { NotebookTheme { mock.content() } }
        }
        // The parrot cuts its frames on a background thread: give it a moment, then draw again.
        repeat(3) {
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
                val text = r.layoutInput.text.text
                val ell = (0 until r.lineCount).any { r.isLineEllipsized(it) }
                val wide = (0 until r.lineCount).any { r.getLineRight(it) - r.getLineLeft(it) > r.size.width + 1f }
                val past = n.boundsInRoot.right > root.right + 0.5f || n.boundsInRoot.left < root.left - 0.5f
                // The doc's promise: the paywall's one button is whole on screen, at 1.0 and at 1.3.
                val button = text == "Start my free week" && n.boundsInRoot.bottom > root.bottom + 0.5f
                if (text != "✓" && (r.didOverflowHeight || ell || wide || past || button))
                    "$id--$config: \"$text\" height=${r.didOverflowHeight} ellipsized=$ell wide=$wide past=$past offscreen=$button" else null
            }
        // Fits one screen: nothing to scroll (the doc's promise for the paywall at 1.0).
        val scrolls = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollBy)).fetchSemanticsNodes()
            .any { (it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)?.maxValue?.invoke() ?: 0f) > 1f }

        dir!!.mkdirs()
        val name = "$id--$config.png"
        File(dir, name).outputStream().use { drawWindows().compress(Bitmap.CompressFormat.PNG, 100, it) }
        val note = mock.note + if (scrolls) " (scrolls at this size)" else ""
        synchronized(RedesignMockupsTest::class.java) {
            File(dir, "shots.tsv").appendText(
                listOf(MOCKS.indexOf(mock).toString(), "Redesign", id, config, mock.title, "test · redesign/Mockups.kt (not built)", note, name)
                    .joinToString("\t") + "\n",
            )
            File(dir, "problems.txt").appendText(problems.joinToString("") { "$it\n" })
            if (scrolls) File(dir, "scrolls.txt").appendText("$id--$config\n")
        }
    }
}
