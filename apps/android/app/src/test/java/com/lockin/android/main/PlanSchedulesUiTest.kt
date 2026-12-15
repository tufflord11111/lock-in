package com.lockin.android.main

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.lockin.android.domain.Schedule
import com.lockin.android.domain.ScheduleMath
import com.lockin.android.domain.SessionEdits
import com.lockin.android.domain.TodayCopy
import com.lockin.android.domain.TodayPlan
import com.lockin.android.ui.theme.NotebookTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Plan's schedules: one-line times, and a locked switch that explains itself during a session. */
@RunWith(RobolectricTestRunner::class)
class PlanSchedulesUiTest {
    @get:Rule val compose = createComposeRule()

    private var view: android.view.View? = null
    private val nb = ' '

    @Test fun `times read 9-10 am on one line, am or pm once when both ends share it`() {
        assertEquals("9–10${nb}am", ScheduleMath.range(9 * 60, 10 * 60, false))
        assertEquals("9:30–11${nb}am", ScheduleMath.range(9 * 60 + 30, 11 * 60, false))
        assertEquals("11${nb}am–1${nb}pm", ScheduleMath.range(11 * 60, 13 * 60, false))
        assertEquals("10${nb}pm–7${nb}am", ScheduleMath.range(22 * 60, 7 * 60, false))
        assertEquals("12–1${nb}pm", ScheduleMath.range(12 * 60, 13 * 60, false))
        assertEquals("9:00–10:00", ScheduleMath.range(9 * 60, 10 * 60, true))
    }

    private fun plan(inSession: Boolean, toggled: MutableList<Pair<String, Boolean>>) = compose.setContent {
        view = androidx.compose.ui.platform.LocalView.current
        NotebookTheme {
            PlanScreen(
                blockedLabels = listOf("TikTok"), onBlocklist = {},
                schedules = listOf(Schedule("on", (1..5).toSet(), 9 * 60, 10 * 60, enabled = true), Schedule("off", setOf(6, 7), 13 * 60, 14 * 60, enabled = false)),
                is24h = false, canExact = true, onSchedule = {}, onToggleSchedule = { id, v -> toggled += id to v }, onAllowExact = {},
                groups = emptyList(), groupSize = { 0 }, apps = emptyList(), canWatch = true, browserTip = null,
                onLimit = {}, onGroupApps = {}, onAddApp = {}, onPermissions = {}, inSession = inSession,
            )
        }
    }

    @Test fun `in a session the on switch can't be turned off, and a tap says when it can`() {
        val toggled = mutableListOf<Pair<String, Boolean>>()
        plan(inSession = true, toggled)
        compose.onNodeWithText("Weekdays · 9–10${nb}am", substring = true).assertExists()
        assertEquals(0, compose.onAllNodesWithText(SessionEdits.AFTER_SESSION).fetchSemanticsNodes().size)
        // The first switch (on) is locked: its tap target explains; the second (off) can still be turned on.
        compose.onAllNodesWithContentDescription("Schedule on")[0].performClick()
        compose.waitForIdle()
        compose.onNodeWithText(SessionEdits.AFTER_SESSION).assertExists()
        assertEquals(emptyList<Pair<String, Boolean>>(), toggled)
    }

    @Test @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    fun `in a session the locked switch still looks on`() {
        plan(inSession = true, mutableListOf())
        val all = compose.onAllNodesWithContentDescription("Schedule on")
        all[0].assertIsOn().assertIsNotEnabled()
        all[1].assertIsOff().assertIsEnabled()
        fun tracks(i: Int): Boolean {
            val b = all[i].fetchSemanticsNode().boundsInRoot
            // captureToImage waits for a window redraw Robolectric doesn't send; drawing the view gives the same picture.
            val v = view!!.rootView
            val img = android.graphics.Bitmap.createBitmap(v.width, v.height, android.graphics.Bitmap.Config.ARGB_8888)
            v.draw(android.graphics.Canvas(img))
            val on = android.graphics.Color.valueOf(LOCKED_ON.red, LOCKED_ON.green, LOCKED_ON.blue)
            return (b.left.toInt() until b.right.toInt().coerceAtMost(img.width)).any { x -> (b.top.toInt() until b.bottom.toInt().coerceAtMost(img.height)).any { y ->
                val c = img.getColor(x, y)
                kotlin.math.abs(c.red() - on.red()) + kotlin.math.abs(c.green() - on.green()) + kotlin.math.abs(c.blue() - on.blue()) < 0.03f
            } }
        }
        assertTrue("the blue track", tracks(0))
        assertEquals("the one that is off has none", false, tracks(1))
    }

    @Test fun `outside a session every switch just works, no message`() {
        val toggled = mutableListOf<Pair<String, Boolean>>()
        plan(inSession = false, toggled)
        compose.onAllNodesWithContentDescription("Schedule on")[0].performClick()
        compose.waitForIdle()
        assertEquals(listOf("on" to false), toggled)
        assertEquals(0, compose.onAllNodesWithText(SessionEdits.AFTER_SESSION).fetchSemanticsNodes().size)
    }

    private fun today(rows: List<TodayPlan.Row>, free: Boolean, went: MutableList<String?>) = compose.setContent {
        NotebookTheme {
            PlanScreen(
                blockedLabels = emptyList(), onBlocklist = {}, schedules = emptyList(), is24h = false, canExact = true,
                onSchedule = { went += it }, onToggleSchedule = { _, _ -> }, onAllowExact = {}, groups = emptyList(), groupSize = { 0 },
                apps = emptyList(), canWatch = true, browserTip = null, onLimit = {}, onGroupApps = {}, onAddApp = {}, onPermissions = {},
                free = free, today = rows,
            )
        }
    }

    @Test fun `Today is at the top - a row opens its schedule, and New schedule a new one`() {
        val went = mutableListOf<String?>()
        today(listOf(TodayPlan.Row("a", "9–10 am", "Your schedule", TodayCopy.NOW)), free = false, went)
        val card = compose.onNodeWithText(TodayCopy.TITLE).fetchSemanticsNode().boundsInRoot
        assertTrue(card.top < compose.onNodeWithText("Blocked during sessions").fetchSemanticsNode().boundsInRoot.top)
        compose.onNodeWithText(TodayCopy.NOW, substring = true).performClick()
        compose.onNodeWithText(TodayCopy.NEW).performClick()
        assertEquals(listOf("a", null), went)
    }

    @Test fun `Today in the free version says the schedules are paused, not that one is on now`() {
        today(listOf(TodayPlan.Row("a", "9–10 am", "Your schedule", TodayCopy.NOW)), free = true, mutableListOf())
        compose.onNodeWithText("Paused — Pro", substring = true).assertExists()
        assertEquals(0, compose.onAllNodesWithText(TodayCopy.NOW).fetchSemanticsNodes().size)
    }

    @Test fun `nothing today says so`() {
        today(emptyList(), free = false, mutableListOf())
        compose.onNodeWithText(TodayCopy.NONE).assertExists()
    }
}
