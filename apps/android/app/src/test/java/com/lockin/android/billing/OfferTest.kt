package com.lockin.android.billing

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import com.lockin.android.domain.WeekNumber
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
import org.robolectric.annotation.GraphicsMode
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

private val SG = Locale("en", "SG")
private val BOTH = listOf(
    Offer("yearly", null, "y", FakeBilling.YEARLY),
    Offer("yearly", "trial-7d", "yt", FakeBilling.YEARLY, 7),
    Offer("monthly", null, "m", FakeBilling.MONTHLY),
    Offer("monthly", "trial-7d", "mt", FakeBilling.MONTHLY, 7),
)

/** Onboarding V2's paywall: the words and the numbers. */
class OfferTest {
    private val zone = ZoneId.of("Asia/Singapore")
    private fun at(m: Int, d: Int, h: Int = 9) = ZonedDateTime.of(2026, m, d, h, 0, 0, 0, zone).toInstant().toEpochMilli()
    private val plans = setOf(Plan.MONTHLY, Plan.YEARLY)
    private fun steps(m: Int, d: Int) = OfferCopy.steps(at(m, d), plans, zone, Locale.UK)

    @Test fun `half the week, rounded, for the goal`() {
        assertEquals(11, OfferCopy.backHours(WeekNumber(21, false)))
        assertEquals(17, OfferCopy.backHours(WeekNumber(34, true)))
        assertNull(OfferCopy.backHours(null)); assertNull(OfferCopy.backHours(WeekNumber(0, true)))
        assertEquals("About 17 h a week back for studying", OfferCopy.back(17, "studying"))
        assertEquals("About 17 h a week back", OfferCopy.back(17, null))
        assertTrue(OfferCopy.ESTIMATE.startsWith("An estimate"))
    }

    @Test fun `the saving is worked out from Play's prices, or not said`() {
        assertEquals(53, OfferCopy.savePercent(FakeBilling.MONTHLY, FakeBilling.YEARLY))
        assertNull("no saving", OfferCopy.savePercent(Price(1_000_000, "SGD", "S$1"), Price(12_000_000, "SGD", "S$12")))
        assertNull("two currencies", OfferCopy.savePercent(Price(1_000_000, "USD", "$1"), FakeBilling.YEARLY))
        assertNull(OfferCopy.savePercent(null, FakeBilling.YEARLY))
    }

    @Test fun `1 week free only on a plan whose offer has the free week`() {
        val both = PaywallCopy.build(BOTH, false, Plan.YEARLY, SG)
        assertEquals("S$7.98/month · 1 week free", OfferCopy.detail(both.monthly!!, both.savePercent))
        assertEquals("S$44.98/year · 1 week free · Save 53%", OfferCopy.detail(both.yearly!!, both.savePercent))
        assertEquals(plans, both.freeWeeks)
        // Play as it is today: yearly only.
        val yearlyOnly = PaywallCopy.build(BOTH.dropLast(1), false, Plan.MONTHLY, SG)
        assertEquals("S$7.98/month", OfferCopy.detail(yearlyOnly.monthly!!, yearlyOnly.savePercent))
        assertEquals(setOf(Plan.YEARLY), yearlyOnly.freeWeeks)
        assertEquals("Subscribe", OfferCopy.button(yearlyOnly))
        assertEquals("Your yearly plan starts.", OfferCopy.howStarts(yearlyOnly.freeWeeks))
        val used = PaywallCopy.build(BOTH, true, Plan.YEARLY, SG)
        assertTrue(used.freeWeeks.isEmpty()); assertFalse(used.trial)
        assertEquals("S$44.98/year · Save 53%", OfferCopy.detail(used.yearly!!, used.savePercent))
    }

    @Test fun `what is charged and when`() {
        val m = PaywallCopy.build(BOTH, false, Plan.YEARLY, SG)
        assertEquals("Free until Fri 18 Dec, then S$44.98/year.", OfferCopy.charge(m.yearly!!, at(12, 11), zone, Locale.UK))
        val used = PaywallCopy.build(BOTH, true, Plan.MONTHLY, SG)
        assertEquals("Today: S$7.98, then every month.", OfferCopy.charge(used.monthly!!, at(12, 11), zone, Locale.UK))
    }

    // The reminder is TrialReminder.due, the same rule the server's email uses.

    @Test fun `how it works - started Fri 11 Dec, reminder Sun 13, plan starts Fri 18`() {
        assertEquals(
            listOf("Today" to OfferCopy.HOW_TODAY, "Sun 13 Dec" to OfferCopy.HOW_REMIND, "Fri 18 Dec" to OfferCopy.HOW_STARTS),
            steps(12, 11),
        )
    }

    @Test fun `how it works - other starts, the weekend and Christmas`() {
        assertEquals(listOf("Today", "Sat 12 Dec", "Thu 17 Dec"), steps(12, 10).map { it.first })
        assertEquals(listOf("Today", "Mon 14 Dec", "Sat 19 Dec"), steps(12, 12).map { it.first })
        assertEquals(listOf("Today", "Thu 17 Dec", "Wed 23 Dec"), steps(12, 16).map { it.first })
        assertEquals(listOf("Today", "Mon 21 Dec", "Mon 28 Dec"), steps(12, 21).map { it.first })
    }

    @Test fun `3 working days is only said when it's true`() {
        // Every start in 2026: the words follow the rule.
        var day = ZonedDateTime.of(2026, 1, 1, 9, 0, 0, 0, zone)
        while (day.year == 2026) {
            val now = day.toInstant().toEpochMilli()
            val end = now + 7 * TrialReminder.DAY_MS
            val said = OfferCopy.steps(now, plans, zone, Locale.UK)[1].second
            assertEquals("$day", TrialReminder.inWindow(TrialReminder.due(end), end), said == OfferCopy.HOW_REMIND)
            day = day.plusDays(1)
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h740dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OfferUiTest {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private var closed = 0
    private var picked: Plan? = null

    private fun show(scale: Float, offers: List<Offer> = BOTH, message: String? = null) = compose.setContent {
        val d = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(d.density, scale)) {
            NotebookTheme {
                OfferScreen(
                    OfferWeek(WeekNumber(34, true), "studying"), PaywallCopy.build(offers, false, Plan.YEARLY, SG), loading = false, busy = false,
                    message = message, showParrot = false, actions = PaywallActions({ picked = it }, {}, {}, {}, {}, {}), onClose = { closed++ },
                )
            }
        }
    }

    private fun whole(text: String) {
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val n = compose.onNodeWithText(text).fetchSemanticsNode()
        assertTrue("$text is cut: ${n.boundsInRoot}", kotlin.math.abs(n.boundsInRoot.height - n.size.height) < 1f && n.boundsInRoot.bottom <= root.bottom + 0.5f)
    }

    @Test fun `monthly first, yearly picked, and a tap changes the plan`() {
        show(1.0f)
        val monthly = compose.onNodeWithText("Monthly").fetchSemanticsNode()
        val yearly = compose.onNodeWithText("Yearly").fetchSemanticsNode()
        assertTrue(monthly.boundsInRoot.top < yearly.boundsInRoot.top)
        assertEquals(true, yearly.config.getOrNull(SemanticsProperties.Selected))
        compose.onNodeWithText("Monthly").performClick()
        assertEquals(Plan.MONTHLY, picked)
        whole("Start my free week"); whole("Yearly"); whole(OfferCopy.RENEWS)
    }

    @Test fun `text 1_3 - the button, the terms and an error stay whole`() {
        show(1.3f, message = PaywallMore.failed(BuyResult.PlayUnavailable))
        whole("Start my free week"); whole(OfferCopy.RENEWS); whole(PaywallMore.failed(BuyResult.PlayUnavailable)!!)
    }

    /** [text] is whole above the fixed area, or whole in it. */
    private fun bothPlansAndButton() {
        val edge = compose.onNodeWithTag(com.lockin.android.ui.PAGE_BOTTOM).fetchSemanticsNode().boundsInRoot.top
        for (plan in listOf("Monthly", "Yearly")) {
            val n = compose.onNodeWithText(plan, substring = true).fetchSemanticsNode()
            assertTrue("$plan is cut: ${n.boundsInRoot}", kotlin.math.abs(n.boundsInRoot.height - n.size.height) < 1f && n.boundsInRoot.bottom <= edge + 0.5f)
        }
        whole("Start my free week")
    }

    // 660 dp: a 748 dp phone like the Mate 20 X less its status and navigation bars is 689.
    @Test @Config(qualifiers = "w360dp-h660dp-xxhdpi") fun `both plans and the button on screen without scrolling, text 1_3`() {
        show(1.3f)
        bothPlansAndButton()
        compose.onNodeWithText(OfferCopy.PARROT, substring = true).assertDoesNotExist()
        compose.onNodeWithText(OfferCopy.EVERYTHING).assertIsDisplayed()
    }

    @Test @Config(qualifiers = "w360dp-h660dp-xxhdpi") fun `both plans and the button on screen without scrolling, text 1_15`() { show(1.15f); bothPlansAndButton() }

    @Test @Config(qualifiers = "w360dp-h660dp-xxhdpi") fun `both plans and the button on screen without scrolling, text 1_0`() { show(1.0f); bothPlansAndButton() }

    @Test fun `with room, the parrot line is there`() {
        show(1.0f)
        compose.onNodeWithText("${OfferCopy.EVERYTHING} ${OfferCopy.PARROT}").assertIsDisplayed()
    }

    @Test fun `the X and system back both go on without a plan`() {
        show(1.0f)
        compose.onNodeWithContentDescription(OfferCopy.CLOSE).assertIsDisplayed().performClick()
        assertEquals(1, closed)
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        assertEquals(2, closed)
    }

    @Test fun `no prices from Play - none shown, the button off`() {
        show(1.0f, offers = emptyList())
        compose.onNodeWithTag(OFFER_ERROR).assertIsDisplayed()
        compose.onNodeWithText(OfferCopy.SUBSCRIBE).assertIsNotEnabled()
        compose.onNodeWithText("Monthly").assertDoesNotExist()
    }
}
