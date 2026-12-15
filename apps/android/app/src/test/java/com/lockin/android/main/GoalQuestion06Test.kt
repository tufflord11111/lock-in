package com.lockin.android.main

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.lockin.android.data.AppKeys
import com.lockin.android.data.AppPrefs
import com.lockin.android.data.OnboardingKeys
import com.lockin.android.domain.HomeGates06
import com.lockin.android.domain.ProgressCopy06
import com.lockin.android.domain.SharedSettings
import com.lockin.android.domain.TodayModel
import com.lockin.android.domain.WeekBars
import com.lockin.android.domain.WeeklyGoal
import com.lockin.android.store
import com.lockin.android.ui.theme.NotebookTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import com.lockin.android.data.weeklyGoal
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** 0.6: the weekly goal left first run; Progress asks for it once, from session 3. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h740dp")
class GoalQuestion06Test {
    @get:Rule val compose = createComposeRule()

    @Test fun `asked from session 3, only with no goal, and only until answered`() {
        assertFalse(HomeGates06.askGoal(sessionsEnded = 2, hasGoal = false, asked = false))
        assertTrue(HomeGates06.askGoal(sessionsEnded = 3, hasGoal = false, asked = false))
        assertTrue(HomeGates06.askGoal(sessionsEnded = 9, hasGoal = false, asked = false))
        // A goal set before 0.6 is kept, and nobody is asked twice.
        assertFalse(HomeGates06.askGoal(sessionsEnded = 9, hasGoal = true, asked = false))
        assertFalse(HomeGates06.askGoal(sessionsEnded = 9, hasGoal = false, asked = true))
        assertEquals("5 · Weekdays", ProgressCopy06.goalOption(WeeklyGoal.Weekdays))
    }

    @Test fun `answering saves the goal (or not) and the question is never asked again`() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        AppPrefs.answerGoal06(context, WeeklyGoal.Weekdays)
        var p = context.store.data.first()
        assertEquals(5, p[OnboardingKeys.WEEKLY_GOAL])
        assertEquals(true, p[AppKeys.GOAL06_ASKED])
        context.store.updateData { it.toMutablePreferences().apply { clear() } }
        AppPrefs.answerGoal06(context, null)
        p = context.store.data.first()
        assertEquals(null, p[OnboardingKeys.WEEKLY_GOAL])
        assertEquals(true, p[AppKeys.GOAL06_ASKED])
    }

    @Test fun `on Progress - a tap on an option or Not now answers`() {
        val answers = mutableListOf<WeeklyGoal?>()
        compose.setContent {
            NotebookTheme {
                val monday = java.time.LocalDate.of(2026, 12, 7)
                YouScreen(
                    profile = com.lockin.android.main.Profile(initial = "M"), links = com.lockin.android.main.YouLinks({}, {}),
                    streak = "3-day streak", bars = (0L..6L).map { WeekBars.Bar(monday.plusDays(it), 0L, future = false) },
                    weekTotal = "", goal = "3 sessions", bailOuts = "1 left today",
                    limits = TodayModel(0, 0, 0, emptyList(), emptyList()), label = { it }, days = emptyList(),
                    onGoal = { answers += it },
                )
            }
        }
        compose.onNodeWithText(ProgressCopy06.GOAL_TITLE).assertExists()
        compose.onNodeWithText(ProgressCopy06.goalOption(WeeklyGoal.Daily)).performScrollTo().performClick()
        compose.onNodeWithText(ProgressCopy06.GOAL_NOT_NOW).performScrollTo().performClick()
        assertEquals(listOf(WeeklyGoal.Daily, null), answers)
    }

    @Test fun `a tap on the goal changes it - None, 3, 5 or 7`() {
        var goal by androidx.compose.runtime.mutableStateOf<WeeklyGoal?>(null)
        compose.setContent {
            NotebookTheme {
                YouScreen(
                    profile = com.lockin.android.main.Profile(initial = "M"), links = com.lockin.android.main.YouLinks({}, {}),
                    streak = "3-day streak", bars = emptyList(), weekTotal = "", goal = "3 sessions", bailOuts = "1 left today",
                    limits = TodayModel(0, 0, 0, emptyList(), emptyList()), label = { it }, days = emptyList(),
                    goalNow = goal, onPickGoal = { goal = it },
                )
            }
        }
        fun pick(open: String, option: String) {
            compose.onNodeWithText(open, substring = true).performScrollTo().performClick()
            compose.onNodeWithText(option).performClick()
            compose.waitForIdle()
            compose.onNodeWithText(ProgressCopy06.GOAL_SHEET).assertDoesNotExist()
        }
        for (g in WeeklyGoal.entries) {
            pick(if (goal == null) ProgressCopy06.GOAL_SET else ProgressCopy06.GOAL_CHANGE, ProgressCopy06.goalOption(g))
            assertEquals(g, goal)
        }
        compose.onNodeWithText(ProgressCopy06.GOAL_CHANGE, substring = true).performScrollTo().performClick()
        compose.onNodeWithText(ProgressCopy06.goalOption(WeeklyGoal.Daily)).assertIsSelected()
        compose.onNodeWithText(ProgressCopy06.GOAL_NONE).performClick()
        assertEquals(null, goal)
    }

    @Test fun `a pick goes to the account, None as no goal`() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        suspend fun here() = context.store.data.first().let { val g = it.weeklyGoal(); SharedSettings(g.sessions, true, g.next) }
        val today = java.time.LocalDate.of(2026, 12, 15)
        AppPrefs.pickGoal(context, WeeklyGoal.Weekdays, today)
        assertEquals(mapOf("weeklyGoal" to 5), SharedSettings.step(SharedSettings(3, true), here(), mapOf("weeklyGoal" to 3L), today).write)
        // None waits for Monday: the goal stays, and what waits goes with it.
        AppPrefs.pickGoal(context, null, today)
        assertEquals(
            mapOf("weeklyGoalNext" to mapOf("goal" to 0L, "from" to "2026-12-21")),
            SharedSettings.step(SharedSettings(5, true), here(), mapOf("weeklyGoal" to 5L), today).write,
        )
        assertEquals("on Monday it is None", mapOf("weeklyGoal" to null, "weeklyGoalNext" to null),
            SharedSettings.step(SharedSettings(5, true, here().next), here(), mapOf("weeklyGoal" to 5L, "weeklyGoalNext" to mapOf("goal" to 0L, "from" to "2026-12-21")), today.plusDays(6)).write)
        assertEquals("and it isn't asked again", true, context.store.data.first()[AppKeys.GOAL06_ASKED])
    }

    @Test fun `not asked - no question on Progress`() {
        compose.setContent {
            NotebookTheme {
                YouScreen(
                    profile = com.lockin.android.main.Profile(initial = "M"), links = com.lockin.android.main.YouLinks({}, {}),
                    streak = "3-day streak", bars = emptyList(), weekTotal = "", goal = "3 sessions", bailOuts = "1 left today",
                    limits = TodayModel(0, 0, 0, emptyList(), emptyList()), label = { it }, days = emptyList(),
                )
            }
        }
        assertEquals(0, compose.onAllNodesWithText(ProgressCopy06.GOAL_TITLE).fetchSemanticsNodes().size)
    }
}
