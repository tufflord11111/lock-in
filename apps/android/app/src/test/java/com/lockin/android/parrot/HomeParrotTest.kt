package com.lockin.android.parrot

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.lockin.android.OpenRule
import com.lockin.android.domain.ParrotLines
import com.lockin.android.domain.Schedule
import com.lockin.android.ui.theme.NotebookTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.ZoneId
import java.time.ZonedDateTime

/** Home's L.White: one line each time the app opens, said from the left, then back to the middle. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h740dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeParrotTest {
    @get:Rule val compose = createComposeRule()
    private val context get() = RuntimeEnvironment.getApplication()

    // Tuesday 15 December 2026.
    private fun at(h: Int, m: Int = 0) = ZonedDateTime.of(2026, 12, 15, h, m, 0, 0, ZoneId.of("Asia/Singapore"))
    private val night = Schedule("first-run-night", (1..7).toSet(), 23 * 60 + 30, 7 * 60)
    private fun line(now: ZonedDateTime, schedules: List<Schedule> = listOf(night), done: Int = 3, goal: Int? = 5, opens: Int = 0, friend: String? = null, ask: String? = null) =
        ParrotLines.pick(now, schedules, is24h = false, weekDone = done, goal = goal, opens = opens, friend = friend, ask = ask)

    @Test fun `the line - a schedule within 12 hours, then the goal, then a friendly one`() {
        assertEquals("Night lock at 11:30. A quick 25 first?", line(at(19)))
        assertEquals("Night lock at 11:30. A quick 25 first?", line(at(11, 30)))
        // More than 12 hours away, off, or none: the goal.
        assertEquals("2 sessions to your goal!", line(at(11, 29)))
        assertEquals("2 sessions to your goal!", line(at(19), listOf(night.copy(enabled = false))))
        assertEquals("1 session to your goal!", line(at(19), emptyList(), done = 4))
        // No room for 25 minutes before it: no offer.
        assertEquals("Night lock at 11:30.", line(at(23, 10)))
        assertEquals("Your schedule at 9:00. A quick 25 first?", line(at(7), listOf(Schedule("x", (1..7).toSet(), 9 * 60, 10 * 60))))
        // Goal met, or no goal: a friendly one, a different one next time.
        assertEquals(ParrotLines.FRIENDLY[0], line(at(19), emptyList(), done = 5))
        assertEquals(ParrotLines.FRIENDLY[1], line(at(19), emptyList(), goal = null, opens = 1))
        assertEquals("the once-a-week question isn't kept waiting by a daily schedule", "ask", line(at(19), ask = "ask"))
        // A friend who just locked in comes before everything: it's only true for half an hour.
        assertEquals("ANA just locked in. Join them?", line(at(19), friend = "ANA just locked in. Join them?", ask = "ask"))
    }

    @Test fun `the app opens - the first time, and after 5 minutes away`() {
        val r = OpenRule()
        assertTrue(r.start(1_000))
        r.stop(10_000)
        assertFalse("a rotation, a trip to Settings", r.start(10_000 + OpenRule.AWAY_MS - 1))
        r.stop(400_000)
        assertTrue(r.start(400_000 + OpenRule.AWAY_MS))
        assertFalse(r.start(999_999_999))
    }

    @Test fun `he walks left, turns, talks for 5 seconds and walks back facing the way he goes`() {
        val (sheet, _) = ParrotAssets.sheet(context)
        val s = SpeechWalk(sheet, 120f)
        // 12 frames of 10 px at 10 a second.
        assertEquals(1_200, s.walkMs)
        assertEquals(SpeechWalk.Moment(Pick("idle", 0), 0f, left = true, bubble = false), s.at(0))
        val over = s.at(SpeechWalk.SETTLE_MS + 600)!!
        assertEquals("walk", over.pick.row); assertEquals(0.5f, over.at, 0.01f); assertTrue(over.left); assertFalse(over.bubble)
        val said = s.at(SpeechWalk.SETTLE_MS + 1_200)!!
        assertEquals("talk", said.pick.row); assertEquals(1f, said.at, 0f); assertFalse(said.left); assertTrue(said.bubble)
        val shown = (0..s.totalMs).count { s.at(it)?.bubble == true }
        assertEquals(5_000, shown)
        val back = s.at(s.totalMs - 600)!!
        assertEquals("walk", back.pick.row); assertEquals(0.5f, back.at, 0.01f); assertFalse(back.left); assertFalse(back.bubble)
        assertNull(s.at(s.totalMs))
    }

    private fun show(line: String, onSaid: () -> Unit) {
        compose.mainClock.autoAdvance = false
        compose.setContent { NotebookTheme { Box(Modifier.fillMaxSize()) { HomeParrot(line, onSaid, Act("idle"), room = 330.dp) } } }
    }

    /** [ms] of the screen's clock, with a moment for the frames, which are cut on another thread. */
    private fun run(ms: Int) = repeat(ms / 50) {
        compose.mainClock.advanceTimeBy(50)
        Thread.sleep(20)
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
    }
    private fun birds() = compose.onAllNodesWithTag(LWHITE_TAG, useUnmergedTree = true).fetchSemanticsNodes().size

    @Test fun `while he speaks he can't be touched, then he can again`() {
        var said = 0
        show("2 sessions to your goal!") { said++ }
        run(500)
        assertEquals("nothing to drag or pet on the way", 0, birds())
        run(3_000)
        val bubble = compose.onNodeWithText("2 sessions to your goal!").fetchSemanticsNode().boundsInRoot
        assertTrue("on the right: $bubble", bubble.left > 360 / 2 && bubble.right <= 360)
        assertEquals(0, birds())
        assertEquals(0, said)
        run(7_000)
        assertEquals(1, said)
        assertEquals(0, compose.onAllNodesWithTag(SPEECH_TAG).fetchSemanticsNodes().size)
        assertEquals("his touchable self is back", 1, birds())
    }

    @Test fun `animations off - no walk, only the bubble above him`() {
        android.provider.Settings.Global.putFloat(context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        var said = 0
        show("Ready when you are.") { said++ }
        run(200)
        val bubble = compose.onNodeWithTag(SPEECH_TAG).fetchSemanticsNode().boundsInRoot
        val bird = compose.onNodeWithTag(LWHITE_TAG, useUnmergedTree = true).fetchSemanticsNode()
        assertTrue("$bubble is in the screen", bubble.top >= 0f)
        assertEquals("centred over him", 180f, bubble.center.x, 2f)
        assertTrue(bubble.bottom < bird.positionInRoot.y + bird.size.height / 2)
        run(5_200)
        assertEquals(1, said)
        assertEquals(0, compose.onAllNodesWithTag(SPEECH_TAG).fetchSemanticsNodes().size)
    }

    // ─ However he was touched, he ends on the branch

    private var view: android.view.View? = null
    private fun picture(): Int {
        val v = view!!
        val img = android.graphics.Bitmap.createBitmap(v.width, v.height, android.graphics.Bitmap.Config.ARGB_8888)
        v.draw(android.graphics.Canvas(img))
        val px = IntArray(img.width * img.height)
        img.getPixels(px, 0, img.width, 0, 0, img.width, img.height)
        return px.contentHashCode()
    }
    private fun bird() = compose.onNodeWithTag(LWHITE_TAG, useUnmergedTree = true)
    /** A finger on his face, so he has to hop up above it. */
    private fun androidx.compose.ui.test.TouchInjectionScope.face() = androidx.compose.ui.geometry.Offset(centerX - width * 0.2f, height * 0.25f)
    private fun place() = bird().fetchSemanticsNode().positionInRoot

    /** Every picture of him standing still: his idle row, frame by frame. */
    private fun standing(): Set<Int> = (0 until 60).map { run(50); picture() }.toSet()

    private fun atRest(gesture: () -> Unit) {
        compose.mainClock.autoAdvance = false
        compose.setContent { view = androidx.compose.ui.platform.LocalView.current; NotebookTheme { Box(Modifier.fillMaxSize()) { HomeParrot(null, {}, Act("idle"), room = 330.dp) } } }
        run(1_000)
        val home = place()
        val before = standing()
        gesture()
        // Two seconds after the last touch: nothing in the air, no heart, no flight left.
        run(3_500)
        assertEquals("back where he stands", home, place())
        repeat(10) {
            run(100)
            assertTrue("the same picture as before he was touched", picture() in before)
        }
    }

    @Test fun `a pet - up while the finger is there, straight down when it lifts`() = atRest {
        val home = place()
        bird().performTouchInput { down(face()) }
        run(1_200)
        assertTrue("he hops up over the finger: ${place()} from $home", place().y < home.y - 5)
        bird().performTouchInput { up() }
        run(300)
        assertEquals("on the branch again at once", home, place())
    }

    @Test fun `pets one after another, the next begun before he has settled`() = atRest {
        repeat(3) {
            bird().performTouchInput { down(face()) }
            run(700)
            bird().performTouchInput { up() }
            run(100)
        }
    }

    @Test fun `a tap`() = atRest { bird().performTouchInput { down(center); up() } }

    @Test fun `a drag - let go anywhere, he flies back and lands`() = atRest {
        val home = place()
        bird().performTouchInput { down(center); moveBy(androidx.compose.ui.geometry.Offset(0f, 60f)); moveBy(androidx.compose.ui.geometry.Offset(40f, 60f)) }
        run(200)
        assertTrue("with the finger: ${place()}", place().y > home.y + 20)
        bird().performTouchInput { up() }
    }

    @Test fun `a drag right after a pet, and caught again on the way back`() = atRest {
        bird().performTouchInput { down(face()) }
        run(800)
        bird().performTouchInput { up() }
        run(50)
        repeat(2) {
            bird().performTouchInput { down(center); moveBy(androidx.compose.ui.geometry.Offset(0f, 60f)); moveBy(androidx.compose.ui.geometry.Offset(-30f, 80f)) }
            run(150)
            bird().performTouchInput { up() }
            run(100)
        }
    }

    @Test fun `the walk and the bubble end in the very picture he rests in`() {
        var line by mutableStateOf<String?>(null)
        compose.mainClock.autoAdvance = false
        compose.setContent { view = androidx.compose.ui.platform.LocalView.current; NotebookTheme { Box(Modifier.fillMaxSize()) { HomeParrot(line, { line = null }, Act("idle"), room = 330.dp) } } }
        run(1_000)
        val before = standing()
        line = "Ready when you are."
        run(11_000)
        assertNull("said and done", line)
        repeat(10) {
            run(100)
            assertTrue(picture() in before)
        }
    }

    @Test fun `rubbing him shows one heart at a time`() {
        compose.mainClock.autoAdvance = false
        compose.setContent { NotebookTheme { Box(Modifier.fillMaxSize()) { HomeParrot(null, {}, Act("idle"), room = 330.dp) } } }
        run(1_000)
        bird().performTouchInput { down(center) }
        repeat(30) {
            run(100)
            bird().performTouchInput { moveBy(androidx.compose.ui.geometry.Offset(if (it % 2 == 0) 3f else -3f, 0f)) }
            assertTrue(compose.onAllNodesWithTag(HEART_TAG, useUnmergedTree = true).fetchSemanticsNodes().size <= 1)
        }
    }
}
