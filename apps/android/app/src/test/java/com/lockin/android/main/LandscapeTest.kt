package com.lockin.android.main

import com.lockin.android.domain.HomeCopy06
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.lockin.android.domain.PickableApp
import com.lockin.android.domain.SessionLength
import com.lockin.android.ui.ScreenShape
import com.lockin.android.ui.theme.NotebookTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A phone on its side: Start and the bail-out are whole on screen with no scrolling, at a big phone (2340×1080 at
 * 420dpi: 891×411dp) and a small one (1496×720 at 320dpi: 748×360dp; checked at the smaller 640×360dp). Robolectric
 * has no system bars, so 24dp above and below stand in for them.
 */
@RunWith(RobolectricTestRunner::class)
class LandscapeTest {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    private fun show(content: @Composable () -> Unit) = compose.setContent {
        NotebookTheme { Box(Modifier.padding(vertical = 24.dp)) { content() } }
    }

    /** The node is whole inside the screen, less the stand-in bars: seen without scrolling. */
    private fun assertWhole(text: String) {
        val node = compose.onNodeWithText(text).fetchSemanticsNode().boundsInRoot
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val bar = 24 * compose.activity.resources.displayMetrics.density
        assertTrue("$text: $node not inside $root", node.top >= root.top + bar - 0.5f && node.bottom <= root.bottom - bar + 0.5f)
        assertTrue("$text: $node not inside $root", node.left >= root.left && node.right <= root.right)
    }

    @Composable
    private fun Focus(inSession: Boolean = false) = Tabs(
        Tab.Focus,
        onTab = {},
        banner = if (inSession) ({ SessionBar("Locked in · 18:42 left · YouTube") {} }) else null,
    ) {
        Home06Screen(
            greeting = "Good morning", profile = com.lockin.android.main.Profile(initial = "M"),
            lengths = SessionLength.choices(false),
            minutes = 25,
            showParrot = false,
            onMinutes = {}, onStart = {}, onYou = {},
            canStart = true, onPickApps = {},
            inSession = inSession,
        )
    }

    @Composable
    private fun Session() = Session06Screen(
        lengthMs = 25 * 60_000L,
        remainingMs = 18 * 60_000L,
        endsAt = "10:12 am",
        bailOutsLeft = 1,
        showParrot = false,
        refusal = null,
        onBail = {},
        onBack = {},
    )

    @Test @Config(qualifiers = "w891dp-h411dp-land")
    fun `home lock in is in view on a big phone on its side`() {
        show { Focus() }
        assertWhole(HomeCopy06.HOLD_LOCK_IN)
        assertWhole("Lock in")
        assertWhole("Pack")
    }

    @Test @Config(qualifiers = "w640dp-h360dp-land")
    fun `home lock in is in view on a small phone on its side`() {
        show { Focus() }
        assertWhole(HomeCopy06.HOLD_LOCK_IN)
        assertWhole("Pack")
    }

    @Test @Config(qualifiers = "w640dp-h360dp-land")
    fun `the session bar still shows on its side`() {
        show { Focus(inSession = true) }
        assertWhole("Locked in · 18:42 left · YouTube")
        assertWhole("Back to session")
    }

    @Test @Config(qualifiers = "w891dp-h411dp-land")
    fun `session break link is in view on a big phone on its side`() {
        show { Session() }
        assertWhole("Need a break?")
        assertWhole("18:00")
    }

    @Test @Config(qualifiers = "w640dp-h360dp-land")
    fun `session break link is in view on a small phone on its side`() {
        show { Session() }
        assertWhole("Need a break?")
        assertWhole("18:00")
    }

    @Test fun `two columns on a phone on its side, one on a tablet`() {
        assertTrue(ScreenShape.wide(891, 411, 411))
        assertTrue(ScreenShape.wide(640, 360, 360))
        assertFalse(ScreenShape.wide(411, 891, 411))
        // A tablet on its side keeps one centred column, 600dp at most.
        assertFalse(ScreenShape.wide(1280, 800, 800))
        assertTrue(ScreenShape.capped(600))
        assertFalse(ScreenShape.capped(411))
    }

    @Test @Config(qualifiers = "sw800dp-w1280dp-h800dp-land")
    fun `a tablet caps the content at 600dp, centred`() {
        compose.setContent { NotebookTheme { com.lockin.android.ui.AdaptiveRoot { Focus() } } }
        val start = compose.onNodeWithText(HomeCopy06.HOLD_LOCK_IN).fetchSemanticsNode().boundsInRoot
        val density = compose.activity.resources.displayMetrics.density
        assertTrue("Start is ${start.width / density}dp wide", start.width / density <= 600f)
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        assertEquals("centred", root.width / 2, (start.left + start.right) / 2, 2 * density)
    }

    @Test @Config(qualifiers = "w891dp-h411dp-land")
    fun `the You page's week card is whole on a big phone on its side`() {
        val monday = java.time.LocalDate.of(2026, 11, 30)
        show {
            run {
                YouScreen(
                    profile = com.lockin.android.main.Profile(initial = "M"), links = com.lockin.android.main.YouLinks({}, {}),
                    streak = "4-day streak",
                    bars = (0L..6L).map { com.lockin.android.domain.WeekBars.Bar(monday.plusDays(it), if (it < 3) 25L * (it + 1) else 0L, future = it > 3) },
                    weekTotal = "2 h 30 min",
                    goal = "3 of 5 sessions",
                    bailOuts = "1 left today",
                    limits = com.lockin.android.domain.TodayModel(0, 0, 0, emptyList(), emptyList()),
                    label = { it },
                    days = emptyList(),
                )
            }
        }
        assertWhole("Breaks")
        assertWhole("1 left today")
        assertWhole("3 of 5 sessions")
    }
}
