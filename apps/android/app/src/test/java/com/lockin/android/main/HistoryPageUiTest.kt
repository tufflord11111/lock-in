package com.lockin.android.main

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasText
import com.lockin.android.domain.HistoryWeeks
import com.lockin.android.domain.SessionEntry
import com.lockin.android.domain.TodayModel
import com.lockin.android.domain.WeekBars
import com.lockin.android.domain.YouCopy
import com.lockin.android.ui.theme.NotebookTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDateTime
import java.time.ZoneId

/** You's short list leads to the History page, which loads older weeks as it scrolls. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h800dp")
class HistoryPageUiTest {
    @get:Rule val compose = createComposeRule()
    private val zone = ZoneId.of("Asia/Singapore")
    private fun at(month: Int, d: Int, h: Int) = LocalDateTime.of(2026, month, d, h, 0).atZone(zone).toInstant().toEpochMilli()
    private val now = at(12, 15, 20)
    private fun count(t: String) = compose.onAllNodesWithText(t).fetchSemanticsNodes().size

    @Test fun `See all history opens the page`() {
        var went = 0
        compose.setContent {
            NotebookTheme {
                YouScreen(
                    profile = Profile(initial = "M"), links = YouLinks({}, {}), streak = "3-day streak",
                    bars = (0L..6L).map { WeekBars.Bar(java.time.LocalDate.of(2026, 12, 14).plusDays(it), 0, future = it > 1) },
                    weekTotal = "0 min", goal = "0 sessions", bailOuts = "1 left today", limits = TodayModel(0, 0, 0, emptyList(), emptyList()),
                    label = { it }, days = emptyList(), onAllHistory = { went++ },
                )
            }
        }
        compose.onNodeWithText(YouCopy.SEE_ALL).performScrollToNodeSelf().performClick()
        assertEquals(1, went)
    }

    @Test fun `weeks newest first, titled with their minutes, older ones as you scroll`() {
        // Ten weeks, one 25-minute session each, Thursdays back from 10 December.
        val all = (0L..9L).map { w ->
            val end = at(12, 10, 9) - w * 7 * 86_400_000L
            SessionEntry("s$w", end, end - 25 * 60_000L, 25 * 60_000L, 25 * 60_000L, "complete")
        }
        compose.setContent { NotebookTheme { HistoryScreen(all, now, zone, is24h = false) } }
        compose.onNodeWithText(YouCopy.HISTORY).assertIsDisplayed()
        compose.onNodeWithText("Mon 7 – Sun 13 · 25 min").assertIsDisplayed()
        val last = "Mon 5 – Sun 11 Oct · 25 min"
        assertEquals("not loaded at first", 0, count(last))
        compose.onNode(androidx.compose.ui.test.hasScrollAction()).performScrollToNode(hasText(last))
        assertTrue(count(last) == 1)
        assertTrue(HistoryWeeks.weeks(all, zone).size == 10)
    }

    @Test fun `nothing yet says so`() {
        compose.setContent { NotebookTheme { HistoryScreen(emptyList(), now, zone, is24h = false) } }
        compose.onNodeWithText(YouCopy.NO_SESSIONS).assertIsDisplayed()
    }

    private fun androidx.compose.ui.test.SemanticsNodeInteraction.performScrollToNodeSelf() = apply {
        compose.onNode(androidx.compose.ui.test.hasScrollAction()).performScrollToNode(hasText(YouCopy.SEE_ALL))
    }
}
