package com.lockin.android.main

import android.content.res.Configuration
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.lockin.android.HOLD_MS
import com.lockin.android.domain.PickableApp
import com.lockin.android.ui.theme.NotebookTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Turning the phone rebuilds the screen from saved state. Each test edits or presses something in portrait, then
 * rebuilds it in landscape as a rotation does: the edits, the tab's place and open dialogs come back; a half-done
 * "hold to bail out" is dropped, never completed.
 */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(qualifiers = "w411dp-h891dp")
class RotationTest {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private val tester = StateRestorationTester(compose)
    private var land by mutableStateOf(false)

    /** Portrait 411×891dp or landscape 891×411dp, switched with the rebuild like a real rotation. */
    private fun show(content: @Composable () -> Unit) = tester.setContent {
        val c = Configuration(LocalConfiguration.current).apply {
            screenWidthDp = if (land) 891 else 411
            screenHeightDp = if (land) 411 else 891
            smallestScreenWidthDp = 411
            orientation = if (land) Configuration.ORIENTATION_LANDSCAPE else Configuration.ORIENTATION_PORTRAIT
        }
        CompositionLocalProvider(LocalConfiguration provides c) { NotebookTheme { content() } }
    }

    private fun rotate() {
        land = !land
        tester.emulateSavedInstanceStateRestore()
    }

    private var bails = 0

    /** The dashed hold button in the confirm sheet: the node with the "Take a break" action. */
    private fun hold() = compose.onNode(
        SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsActions.CustomActions) and
            androidx.compose.ui.test.hasAnyChild(androidx.compose.ui.test.hasText("Hold to take a break")),
    )

    /** "Need a break?" opens the confirm sheet, which holds the hold. */
    private fun openSheet() {
        // The sheet opens on the real clock (its window settles with it); the hold is then timed on the paused one.
        val paused = !compose.mainClock.autoAdvance
        compose.mainClock.autoAdvance = true
        compose.onNodeWithText(com.lockin.android.domain.SessionText.NEED_A_BREAK).performClick()
        compose.waitForIdle()
        compose.mainClock.autoAdvance = !paused
    }

    @Composable
    private fun Session() = Session06Screen(
        lengthMs = 25 * 60_000L,
        remainingMs = 18 * 60_000L,
        endsAt = "10:12 am",
        bailOutsLeft = 1,
        showParrot = false,
        refusal = null,
        onBail = { bails++ },
        onBack = {},
    )

    @Test fun `a full hold bails out (the control for the rotation test)`() {
        compose.mainClock.autoAdvance = false
        show { Session() }
        openSheet()
        hold().performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(HOLD_MS + 500)
        compose.waitForIdle()
        assertEquals(1, bails)
    }

    @Test fun `rotating mid hold cancels it and never bails out`() {
        compose.mainClock.autoAdvance = false
        show { Session() }
        openSheet()
        hold().performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(HOLD_MS / 2)
        rotate()
        compose.mainClock.advanceTimeBy(HOLD_MS * 3)
        compose.waitForIdle()
        assertEquals(0, bails)
        // The new screen is whole and waiting for a fresh hold.
        hold().assert(SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.Role))
    }

    @Test fun `an open bail-out dialog comes back after rotating, and nothing starts`() {
        show { Session() }
        openSheet()
        compose.onNodeWithText("Take a 5-minute break?").assertExists()
        rotate()
        compose.onNodeWithText("Take a 5-minute break?").assertExists()
        assertEquals(0, bails)
        rotate()
        compose.onNodeWithText("Take a 5-minute break?").assertExists()
        assertEquals(0, bails)
    }

    @Test fun `a half-edited schedule keeps its changes`() {
        var saved: com.lockin.android.domain.Schedule? = null
        show { ScheduleEditScreen(schedule = null, is24h = false, onSave = { saved = it }, onDelete = null) }
        compose.onNodeWithText("sat").performClick()
        compose.onNodeWithText("mon").performClick()
        rotate()
        compose.onNodeWithText("sat").assertIsSelected()
        compose.onNodeWithText("mon").assertIsNotSelected()
        rotate()
        compose.onNodeWithText("sat").assertIsSelected()
        assertEquals(null, saved)
    }

    @Test fun `a half-typed custom limit keeps its text`() {
        var set: Int? = -1
        show {
            LimitEditScreen(
                item = LimitItem("com.example.video", "YouTube", null, null, null),
                usedMin = 0, isGroup = false, members = emptyList(), cooldownMin = 5,
                onLimit = { set = it }, onPause = {}, onCooldown = {}, onMembers = {}, onDone = {},
            )
        }
        compose.onNodeWithText("Custom").performClick()
        compose.onNode(androidx.compose.ui.test.hasSetTextAction()).performTextInput("42")
        rotate()
        assertTrue(compose.onAllNodesWithText("42").fetchSemanticsNodes().isNotEmpty())
        // Typed, not set: rotating doesn't press "Set".
        assertEquals(-1, set)
    }

    @Test fun `the tab keeps its scroll place across the switch to the rail`() {
        val scroll = rememberScrollStateHolder()
        show {
            Tabs(Tab.Plan, onTab = {}) {
                val s = rememberScrollState()
                scroll.state = s
                Column(Modifier.verticalScroll(s)) { repeat(60) { Text("row $it", Modifier.height(48.dp)) } }
            }
        }
        compose.runOnIdle { kotlinx.coroutines.runBlocking { scroll.state!!.scrollTo(900) } }
        rotate()
        compose.runOnIdle { assertEquals(900, scroll.state!!.value) }
        rotate()
        compose.runOnIdle { assertEquals(900, scroll.state!!.value) }
    }

    private class Holder { var state: androidx.compose.foundation.ScrollState? = null }
    private fun rememberScrollStateHolder() = Holder()

    private fun androidx.compose.ui.test.SemanticsNodeInteraction.performSemanticsActionCustom(label: String) {
        val action = fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsActions.CustomActions].first { it.label == label }
        compose.runOnUiThread { action.action() }
        compose.waitForIdle()
    }
}
