package com.lockin.android.onboarding

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.lockin.android.Grants
import com.lockin.android.domain.Onboarding06Copy
import com.lockin.android.ui.theme.NotebookTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 8. Permissions (0.6): about 30 words, each long explanation behind an "i", Next once the first two switches are on. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h740dp")
class Permissions06UiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun `the screen's words - about 30 plus the usage disclosure, the long explanations hidden`() {
        // Usage access's own line says what it's for and that it stays here; when it's used is behind the "i".
        val u = Onboarding06Copy.PERM_USAGE_WHY
        assertTrue(u, u.contains("which app is open") && u.contains("Never sent anywhere"))
        val more = Onboarding06Copy.PERM_USAGE_MORE
        assertTrue(more, more.contains("no session is running") && more.contains("limit or pause") && more.contains("last week once"))
        val shown = listOf(
            Onboarding06Copy.permTitle("TikTok and YouTube"),
            Onboarding06Copy.PERM_USAGE, "To see which app is open.",
            Onboarding06Copy.PERM_OVERLAY, Onboarding06Copy.PERM_OVERLAY_WHY,
            Onboarding06Copy.PERM_NOTIFY, Onboarding06Copy.PERM_NOTIFY_WHY,
        )
        val words = shown.sumOf { it.split(' ').size }
        assertTrue("$words words", words in 25..35)
        assertEquals("Three switches so Lock-In can lock your apps.", Onboarding06Copy.permTitle(null))
    }

    @Test fun `each i shows and hides its explanation, and Next waits for usage and overlay`() {
        var grants by mutableStateOf(Grants(usage = false, overlay = false, notifications = false))
        var allowed = ""
        var next = 0
        compose.setContent {
            NotebookTheme {
                Permissions06Content(listOf("TikTok"), grants, 7, SwitchActions({ allowed += "u" }, { allowed += "o" }, { allowed += "n" }), { next++ })
            }
        }
        compose.onNodeWithText(Onboarding06Copy.permTitle("TikTok")).assertExists()
        assertEquals(0, compose.onAllNodesWithText(Onboarding06Copy.PERM_OVERLAY_MORE).fetchSemanticsNodes().size)
        compose.onNodeWithContentDescription(Onboarding06Copy.permMoreA11y(Onboarding06Copy.PERM_OVERLAY)).performClick()
        compose.onNodeWithText(Onboarding06Copy.PERM_OVERLAY_MORE).assertExists()
        compose.onNodeWithContentDescription(Onboarding06Copy.permMoreA11y(Onboarding06Copy.PERM_OVERLAY)).performClick()
        assertEquals(0, compose.onAllNodesWithText(Onboarding06Copy.PERM_OVERLAY_MORE).fetchSemanticsNodes().size)

        compose.onNodeWithText(Onboarding06Copy.NEXT).assertIsNotEnabled()
        compose.onAllNodesWithText(Onboarding06Copy.PERM_ALLOW)[1].performClick()
        assertEquals("o", allowed)
        // Back from the list without turning it on: the hint shows on the row.
        compose.onNodeWithText(Onboarding06Copy.PERM_OVERLAY_NOT_YET).assertExists()
        grants = Grants(usage = true, overlay = true, notifications = false)
        compose.waitForIdle()
        assertEquals(0, compose.onAllNodesWithText(Onboarding06Copy.PERM_OVERLAY_NOT_YET).fetchSemanticsNodes().size)
        assertEquals(2, compose.onAllNodesWithText(Onboarding06Copy.PERM_ALLOWED).fetchSemanticsNodes().size)
        compose.onNodeWithText(Onboarding06Copy.NEXT).assertIsEnabled().performClick()
        assertEquals(1, next)
    }

    @Test fun `with a schedule picked, an optional Alarms row that opens its page and never holds Next`() {
        var alarms by mutableStateOf<Boolean?>(null)
        var asked = 0
        compose.setContent {
            NotebookTheme {
                Permissions06Content(
                    listOf("TikTok"), Grants(usage = true, overlay = true, notifications = true), 7,
                    SwitchActions({}, {}, {}, alarms = { asked++ }), {}, alarms = alarms,
                )
            }
        }
        assertEquals("no schedule, no row", 0, compose.onAllNodesWithText(Onboarding06Copy.PERM_ALARMS).fetchSemanticsNodes().size)
        compose.onNodeWithText("Three switches so Lock-In can lock TikTok.").assertExists()
        alarms = false
        compose.waitForIdle()
        compose.onNodeWithText("Four switches so Lock-In can lock TikTok.").assertExists()
        compose.onNodeWithText(Onboarding06Copy.PERM_ALARMS_WHY).assertExists()
        compose.onNodeWithText(Onboarding06Copy.NEXT).assertIsEnabled()
        compose.onNodeWithText(Onboarding06Copy.PERM_ALLOW).performClick()
        assertEquals(1, asked)
        alarms = true
        compose.waitForIdle()
        assertEquals(0, compose.onAllNodesWithText(Onboarding06Copy.PERM_ALLOW).fetchSemanticsNodes().size)
    }

    @Test fun `each explanation is full width under its title, Allow on the title row`() {
        compose.setContent {
            com.lockin.android.ui.theme.NotebookTheme {
                Permissions06Content(listOf("TikTok"), Grants(usage = true, overlay = false, notifications = false), 7, SwitchActions({}, {}, {}), {})
            }
        }
        val card = { why: String -> compose.onNodeWithText(why).fetchSemanticsNode().boundsInRoot }
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        compose.onNodeWithText(Onboarding06Copy.PERM_USAGE).assertExists()
        for ((title, why) in listOf(
            Onboarding06Copy.PERM_OVERLAY to Onboarding06Copy.PERM_OVERLAY_WHY,
            Onboarding06Copy.PERM_NOTIFY to Onboarding06Copy.PERM_NOTIFY_WHY,
        )) {
            val t = compose.onNodeWithText(title).fetchSemanticsNode().boundsInRoot
            val w = card(why)
            assertTrue("$why $w is under $title $t", w.top >= t.bottom - 0.5f)
            // Full width: the card's inner width, not the narrow column beside the button.
            assertTrue("$why is ${w.width} of ${root.width}", w.width > root.width * 0.7f)
        }
        assertEquals("allowed: one line", 0, compose.onAllNodesWithText(Onboarding06Copy.PERM_USAGE_WHY).fetchSemanticsNodes().size)
        val allowed = compose.onNodeWithText(Onboarding06Copy.PERM_ALLOWED).fetchSemanticsNode().boundsInRoot
        val usage = compose.onNodeWithText(Onboarding06Copy.PERM_USAGE).fetchSemanticsNode().boundsInRoot
        assertTrue("Allowed $allowed beside the title $usage", allowed.top < usage.bottom && allowed.bottom > usage.top)
    }
}
