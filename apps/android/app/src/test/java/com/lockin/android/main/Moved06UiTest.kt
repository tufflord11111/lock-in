package com.lockin.android.main

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.lockin.android.domain.FinishA
import com.lockin.android.domain.FinishKind
import com.lockin.android.ui.theme.NotebookTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Checks moved from the pre-0.6 Finish and Focus tests to the 0.6 screens that kept the same parts. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h2000dp")
class Moved06UiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun `finish - same time tomorrow asks weekdays or every day, and doesn't end the screen by itself`() {
        var picked: Set<Int>? = null
        var done = false
        compose.setContent {
            NotebookTheme {
                Finish06Screen(
                    kind = FinishKind.Completed, minutes = 25, why = "study", devices = null, streakDays = 3, showParrot = false,
                    showBackup = false, onBackUp = {}, onConnect = {}, onDone = { done = true },
                    sameTime = "at 9:40 for 25 min", onSameTime = { picked = it },
                )
            }
        }
        compose.onNodeWithText(FinishA.SAME_TIME).performClick()
        compose.onNodeWithText(FinishA.EVERY_DAY).assertExists()
        compose.onNodeWithText(FinishA.WEEKDAYS).performClick()
        assertEquals((1..5).toSet(), picked)
        assertFalse(done)
    }

    @Test fun `custom length steps in fives`() {
        var set: Int? = null
        compose.setContent { NotebookTheme { CustomLengthDialog(start = 40, onSet = { set = it }, onCancel = {}) } }
        compose.onNodeWithText("40 min").assertExists()
        compose.onNodeWithContentDescription("5 minutes more").performClick()
        compose.onNodeWithText("45 min").assertExists()
        compose.onNodeWithContentDescription("5 minutes less").performClick()
        compose.onNodeWithContentDescription("5 minutes less").performClick()
        compose.onNodeWithText("Set").performClick()
        assertEquals(35, set)
    }
}
