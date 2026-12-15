package com.lockin.android.main

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.lockin.android.cloud.HonestMinutes
import com.lockin.android.domain.FinishCopy06
import com.lockin.android.domain.FinishKind
import com.lockin.android.domain.ProgressCopy06
import com.lockin.android.domain.TodayModel
import com.lockin.android.ui.theme.NotebookTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 0.6 finish words and the device count (pure). */
class FinishCopy06Test {
    @Test fun `the finish lines`() {
        assertEquals("25 minutes for study", FinishCopy06.minutesFor(25, "study"))
        assertEquals("1 minute", FinishCopy06.minutesFor(1, null))
        assertEquals("Locked in on 2 devices", FinishCopy06.devices(2))
        assertEquals("Phone only", FinishCopy06.devices(1))
        assertEquals("3-day streak ✓ · L.White kept watch.", FinishCopy06.streak(3))
        assertEquals("Stopped early. 12 minutes still count.", FinishCopy06.stoppedEarly(12))
        assertEquals("Stopped early. 1 minute still counts.", FinishCopy06.stoppedEarly(1))
        assertEquals("Honest minutes: 75", ProgressCopy06.honest(75))
        assertEquals("Phone only: 25 min", ProgressCopy06.phoneOnly(25))
    }

    @Test fun `devices - the phone plus every other device that was locked, never more than the data shows`() {
        assertEquals(1, HonestMinutes.devices(null, "phone"))
        assertEquals(1, HonestMinutes.devices(mapOf("phone" to 25), "phone"))
        assertEquals(2, HonestMinutes.devices(mapOf("phone" to 25, "laptop" to 20), "phone"))
        assertEquals(2, HonestMinutes.devices(mapOf("laptop" to mapOf("lockedMinutes" to 20), "tablet" to 0), "phone"))
        assertEquals(1, HonestMinutes.devices(mapOf("laptop" to "junk"), "phone"))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h740dp")
class Finish06UiTest {
    @get:Rule val compose = createComposeRule()

    private fun finish(kind: FinishKind, devices: Int?, onConnect: () -> Unit = {}) = compose.setContent {
        NotebookTheme {
            Finish06Screen(
                kind = kind, minutes = 25, why = "study", devices = devices, streakDays = 3, showParrot = false,
                showBackup = false, onBackUp = {}, onConnect = onConnect, onDone = {},
            )
        }
    }

    @Test fun `two devices - locked in on both, no connect link`() {
        finish(FinishKind.Completed, 2)
        compose.onNodeWithText("Locked in.").assertIsDisplayed()
        compose.onNodeWithText("25 minutes for study").assertIsDisplayed()
        compose.onNodeWithText("Locked in on 2 devices").assertIsDisplayed()
        compose.onNodeWithText("3-day streak ✓ · L.White kept watch.").assertIsDisplayed()
        assertEquals(0, compose.onAllNodesWithText(FinishCopy06.CONNECT).fetchSemanticsNodes().size)
    }

    @Test fun `phone only - plainly said, with one quiet connect link`() {
        var connect = false
        finish(FinishKind.Completed, 1) { connect = true }
        compose.onNodeWithText("Phone only").assertIsDisplayed()
        compose.onNodeWithText(FinishCopy06.CONNECT).performClick()
        assertTrue(connect)
    }

    @Test fun `device status off - no devices line at all`() {
        finish(FinishKind.Completed, null)
        assertEquals(0, compose.onAllNodesWithText("Phone only").fetchSemanticsNodes().size)
        assertEquals(0, compose.onAllNodesWithText("devices", substring = true).fetchSemanticsNodes().size)
    }

    @Test fun `after a break - one calm line, no minutes, no streak`() {
        finish(FinishKind.NotCounted, 1)
        compose.onNodeWithText(FinishCopy06.NOT_COUNTED).assertIsDisplayed()
        assertEquals(0, compose.onAllNodesWithText("Locked in", substring = true).fetchSemanticsNodes().size)
        assertEquals(0, compose.onAllNodesWithText("streak", substring = true).fetchSemanticsNodes().size)
    }

    @Test fun `progress - honest minutes and phone only, side by side, only when given`() {
        compose.setContent {
            NotebookTheme {
                YouScreen(
                    profile = com.lockin.android.main.Profile(initial = "M"), links = com.lockin.android.main.YouLinks({}, {}),
                    streak = "3-day streak", bars = emptyList(), weekTotal = "", goal = "", bailOuts = "",
                    limits = TodayModel(0, 0, 0, emptyList(), emptyList()), label = { it }, days = emptyList(),
                    honest = listOf(ProgressCopy06.honest(75), ProgressCopy06.HONEST_NOTE, ProgressCopy06.phoneOnly(25)),
                )
            }
        }
        compose.onNodeWithText("Honest minutes: 75").assertIsDisplayed()
        compose.onNodeWithText("Phone only: 25 min").assertIsDisplayed()
    }
}
