package com.lockin.android.main

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.lockin.android.domain.FocusLengths
import com.lockin.android.domain.HomeCopy06
import com.lockin.android.domain.HomeGates06
import com.lockin.android.domain.PhoneMaker
import com.lockin.android.ui.theme.NotebookTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 0.6: phones the first run didn't show the maker steps to get them as a one-time nudge on Home after session 1. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h740dp")
class PhoneNudge06Test {
    @get:Rule val compose = createComposeRule()

    @Test fun `after session 1, only phones outside the five brands, once, never mid-session`() {
        // A Pixel, say: detect06 finds no maker, so the first run had no steps screen.
        assertNull(PhoneMaker.detect06("Google", "google"))
        assertFalse(HomeGates06.makerNudge(sessionsEnded = 0, makerInFirstRun = false, done = false, inSession = false))
        assertTrue(HomeGates06.makerNudge(sessionsEnded = 1, makerInFirstRun = false, done = false, inSession = false))
        assertFalse(HomeGates06.makerNudge(sessionsEnded = 1, makerInFirstRun = false, done = false, inSession = true))
        assertFalse(HomeGates06.makerNudge(sessionsEnded = 5, makerInFirstRun = false, done = true, inSession = false))
        // Huawei, Xiaomi, Samsung, Oppo, Vivo saw the steps in first run: no nudge.
        assertFalse(HomeGates06.makerNudge(sessionsEnded = 1, makerInFirstRun = PhoneMaker.detect06("OPPO", "realme") != null, done = false, inSession = false))
    }

    @Test fun `on Home - open or not now, each ends it`() {
        val taps = mutableListOf<String>()
        compose.setContent {
            NotebookTheme {
                Home06Screen(
                    greeting = "Good morning", profile = com.lockin.android.main.Profile(initial = "M"), lengths = FocusLengths.presets(false), minutes = 25, showParrot = false, onMinutes = {}, onStart = {},
                    onYou = {}, canStart = true, onPickApps = {}, nudge = PhoneNudge({ taps += "open" }, { taps += "later" }),
                )
            }
        }
        compose.onNodeWithText(HomeCopy06.NUDGE_TITLE).assertExists()
        compose.onNodeWithText(HomeCopy06.NUDGE_OPEN).performClick()
        compose.onNodeWithText(HomeCopy06.NUDGE_LATER).performClick()
        assertEquals(listOf("open", "later"), taps)
    }

    @Test fun `no nudge - nothing on Home`() {
        compose.setContent {
            NotebookTheme {
                Home06Screen(
                    greeting = "Good morning", profile = com.lockin.android.main.Profile(initial = "M"), lengths = FocusLengths.presets(false), minutes = 25, showParrot = false, onMinutes = {}, onStart = {},
                    onYou = {}, canStart = true, onPickApps = {},
                )
            }
        }
        assertEquals(0, compose.onAllNodesWithText(HomeCopy06.NUDGE_TITLE).fetchSemanticsNodes().size)
    }
}
