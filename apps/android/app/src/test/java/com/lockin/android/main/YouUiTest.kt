package com.lockin.android.main

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.lockin.android.domain.FreeCopy
import com.lockin.android.domain.TodayModel
import com.lockin.android.domain.WeekBars
import com.lockin.android.domain.YouCopy
import com.lockin.android.ui.theme.NotebookTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The You page: the week, the phone time measured here, and the ways on. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h1400dp")
class YouUiTest {
    @get:Rule val compose = createComposeRule()
    private var went = ""

    private fun show(phone: PhoneTime?, billing: Boolean = false, free: Boolean = false) = compose.setContent {
        NotebookTheme {
            YouScreen(
                profile = Profile(initial = "M"),
                links = YouLinks({ went += "b" }, { went += "s" }, if (billing) ({ went += "p" }) else null, { went += "r" }),
                streak = "3-day streak", bars = (0L..6L).map { WeekBars.Bar(java.time.LocalDate.of(2026, 12, 14).plusDays(it), 25, future = false) },
                weekTotal = "1 h 40 min", goal = "4 sessions", bailOuts = "1 left today",
                limits = TodayModel(0, 0, 0, emptyList(), emptyList()), label = { it }, days = emptyList(), kept = listOf("Night lock kept: 6 of 7 nights", "Morning lock kept: 0 of 1 day"), keptTotal = 6 to 8,
                onWeekPro = if (free) ({ went += "w" }) else null, phone = phone,
            )
        }
    }
    private fun count(t: String) = compose.onAllNodesWithText(t).fetchSemanticsNodes().size

    @Test fun `the week, the phone time and every way on`() {
        show(PhoneTime(minutes = 620), billing = true)
        for (t in listOf(YouCopy.TITLE, YouCopy.LOCKED_IN, "1 h 40 min", "3-day streak", "Schedules kept: 6 of 8 ›", YouCopy.PHONE_TIME, "10 h 20 min", YouCopy.PHONE_TIME_NOTE)) {
            compose.onNodeWithText(t).assertIsDisplayed()
        }
        for (t in listOf(YouCopy.RECAP, YouCopy.BLOCKED_APPS, YouCopy.SUBSCRIPTION, YouCopy.SETTINGS)) compose.onNodeWithText(t).performScrollTo().performClick()
        assertEquals("rbps", went)
    }

    @Test fun `without usage access it says how to turn it on, and shows no number`() {
        show(PhoneTime(turnOn = { went += "u" }))
        compose.onNodeWithText(YouCopy.PHONE_TIME_OFF).assertIsDisplayed()
        compose.onNodeWithText(YouCopy.PHONE_TIME_ON).performClick()
        assertEquals("u", went)
        assertEquals(0, count(YouCopy.PHONE_TIME_NOTE))
        assertEquals("billing off: nothing to subscribe to", 0, count(YouCopy.SUBSCRIPTION))
    }

    @Test fun `one line for the schedules, the breakdown behind it`() {
        show(PhoneTime())
        assertEquals("the card stays short", 0, count("Night lock kept: 6 of 7 nights"))
        compose.onNodeWithText("Schedules kept: 6 of 8 ›").performClick()
        compose.onNodeWithText(YouCopy.KEPT_SHEET).assertIsDisplayed()
        compose.onNodeWithText("Night lock kept: 6 of 7 nights").assertIsDisplayed()
        compose.onNodeWithText("Morning lock kept: 0 of 1 day").assertIsDisplayed()
    }

    @Test fun `nothing measured yet says so`() {
        show(PhoneTime())
        compose.onNodeWithText(YouCopy.PHONE_TIME_NONE).assertIsDisplayed()
    }

    @Test fun `the free version - the streak stays, the week is one Pro row`() {
        show(PhoneTime(minutes = 60), free = true)
        compose.onNodeWithText("3-day streak").assertIsDisplayed()
        compose.onNodeWithText("1 h").assertIsDisplayed()
        assertEquals(0, count("1 h 40 min"))
        compose.onNodeWithText(FreeCopy.WEEK_ROW).performClick()
        assertEquals("w", went)
    }
}
