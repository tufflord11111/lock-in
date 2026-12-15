package com.lockin.android.a11y

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import com.lockin.android.billing.FakeBilling
import com.lockin.android.billing.NotebookSafeCopy
import com.lockin.android.billing.NotebookSafeScreen
import com.lockin.android.billing.Offer
import com.lockin.android.billing.PaywallActions
import com.lockin.android.billing.PaywallCopy
import com.lockin.android.billing.Plan
import com.lockin.android.billing.SubscriptionInfo
import com.lockin.android.billing.SubscriptionScreen
import com.lockin.android.billing.TrialCard
import com.lockin.android.billing.TrialReminder
import com.lockin.android.billing.TrialStartedScreen
import com.lockin.android.domain.FinishA
import com.lockin.android.domain.FinishKind
import com.lockin.android.domain.SessionText
import com.lockin.android.main.FuseScreen
import com.lockin.android.domain.PickableApp
import com.lockin.android.ui.theme.NotebookTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.Locale

/**
 * Every new 0.6 screen on the smallest phone we support (320 × 568 dp) with text at 1.3:
 * - everything tappable has a label a screen reader can say (its text or a content description);
 * - everything tappable is at least 48 × 48 dp;
 * - no text is cut off (taller than its box, ellipsized, or a line wider than its box) or pushed past the screen's sides.
 * (Contrast is checked on the palette in A11yContrastTest; "remove animations" in MotionSpec's own tests.)
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w320dp-h568dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class A11yAuditUiTest {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    private val sgd = Locale("en", "SG")
    private val offers = listOf(
        Offer("yearly", null, "y", FakeBilling.YEARLY),
        Offer("yearly", "trial-7d", "yt", FakeBilling.YEARLY, 7),
        Offer("monthly", null, "m", FakeBilling.MONTHLY),
    )
    private val actions = PaywallActions({}, {}, {}, {}, {}, {})

    private fun at(scale: Float = 1.3f, content: @Composable () -> Unit) = compose.setContent {
        val d = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(d.density, scale)) { NotebookTheme { content() } }
    }

    private val dp get() = compose.activity.resources.displayMetrics.density

    private fun label(n: SemanticsNode): String {
        val c = n.config
        val parts = (c.getOrNull(SemanticsProperties.ContentDescription) ?: emptyList()) +
            (c.getOrNull(SemanticsProperties.Text)?.map { it.text } ?: emptyList())
        return parts.joinToString(" ").trim()
    }

    /** Runs the three checks on what is composed now; [screen] names it in failures. */
    private fun audit(screen: String) {
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitForIdle()
        val problems = mutableListOf<String>()
        // A sheet or dialog is a second window with its own root; each node's bounds are within its own window, and
        // every window here fills the screen, so the first root's bounds are the screen's.
        val root = compose.onAllNodes(isRoot()).fetchSemanticsNodes().first().boundsInRoot

        val tappable = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick), useUnmergedTree = false)
            .fetchSemanticsNodes()
        for (n in tappable) {
            if (n.config.getOrNull(SemanticsProperties.Disabled) != null) continue
            val name = label(n)
            if (name.isEmpty()) problems += "a tappable node has no label (${n.boundsInRoot})"
            val w = n.size.width / dp
            val h = n.size.height / dp
            if (w < 47.5f || h < 47.5f) problems += "\"$name\" is ${"%.1f".format(w)} × ${"%.1f".format(h)} dp"
        }

        val texts = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true)
            .fetchSemanticsNodes()
        for (n in texts) {
            val results = mutableListOf<TextLayoutResult>()
            n.config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
            val r = results.firstOrNull() ?: continue
            val text = r.layoutInput.text.text
            // Not hasVisualOverflow: under Robolectric a paragraph reports the full max width, so didOverflowWidth is
            // true for any wrap-content text. These three are what "cut off" looks like.
            val ellipsized = (0 until r.lineCount).any { r.isLineEllipsized(it) }
            val tooWide = (0 until r.lineCount).any { r.getLineRight(it) - r.getLineLeft(it) > r.size.width + 1f }
            if (r.didOverflowHeight || ellipsized || tooWide) problems += "\"$text\" is cut off (height=${r.didOverflowHeight} ellipsized=$ellipsized wide=$tooWide)"
            val b = n.boundsInRoot
            if (b.left < root.left - 0.5f || b.right > root.right + 0.5f) problems += "\"$text\" runs past the screen's side ($b)"
        }
        assertTrue("$screen:\n" + problems.joinToString("\n"), problems.isEmpty())
    }

    @Test fun `notebook safe, access unknown`() {
        at { NotebookSafeScreen(NotebookSafeCopy.SAVED, false, true, actions, onRetry = {}) {} }
        audit("notebook safe, unknown")
    }

    @Test fun `trial started`() {
        at { TrialStartedScreen(trial = true, notificationsOn = false, showParrot = true, progressStep = null, onTurnOn = {}, onNext = {}) }
        audit("trial started")
    }

    @Test fun `the reminder card`() {
        at { TrialCard(TrialReminder.text("Monday 14 December 2026", "yearly", "S$44.98", 200), {}, {}) }
        audit("reminder card")
    }

    @Test fun `settings - subscription`() {
        at { SubscriptionScreen(SubscriptionInfo("Early supporter", "Cancelled, still on", "Ends 16 Dec 2026"), false, null, {}, {}) }
        audit("subscription")
    }

    @Test fun `the fuse - taking a break`() {
        at { FuseScreen(fuseMs = 5 * 60_000L, endsInMs = 4 * 60_000L + 20_000, showParrot = true, onKeepGoing = {}, onBack = {}) }
        audit("fuse")
    }

    @Test fun `the fuse shared from the other device`() {
        at {
            FuseScreen(fuseMs = 5 * 60_000L, endsInMs = 4 * 60_000L, showParrot = true, onKeepGoing = {}, onBack = {},
                sharedNote = SessionText.FUSE_SHARED_BY_OTHER)
        }
        audit("fuse, shared")
    }

    private val session06 = @Composable {
        com.lockin.android.main.Session06Screen(
            lengthMs = 25 * 60_000L, remainingMs = 18 * 60_000L, endsAt = "10:12 am",
            bailOutsLeft = 1, showParrot = true, refusal = null, onBail = {}, onBack = {}, whyLine = "for study",
        )
    }

    @Test fun `paywall with a trial`() {
        at {
            com.lockin.android.billing.OfferScreen(
                com.lockin.android.billing.OfferWeek(com.lockin.android.domain.WeekNumber(21, false), "studying"),
                PaywallCopy.build(offers, false, Plan.YEARLY, sgd), false, false, null, true, actions, onClose = {},
            )
        }
        audit("paywall")
    }

    @Test fun `paywall without a trial`() {
        at {
            com.lockin.android.billing.OfferScreen(
                com.lockin.android.billing.OfferWeek(com.lockin.android.domain.WeekNumber(21, false), "studying"),
                PaywallCopy.build(offers, true, Plan.YEARLY, sgd), false, false, null, true, actions, onClose = {},
            )
        }
        audit("paywall, no trial")
    }

    @Test fun `session with the need a break link`() {
        at { session06() }
        audit("session")
    }

    @Test fun `the take a break sheet`() {
        at { session06() }
        compose.onNodeWithText(SessionText.NEED_A_BREAK).performClick()
        audit("break sheet")
    }

    @Test fun `finish`() {
        at {
            com.lockin.android.main.Finish06Screen(
                kind = FinishKind.Completed, minutes = 25, why = "study", devices = null, streakDays = 3, showParrot = true,
                showBackup = true, onBackUp = {}, onConnect = {}, onDone = {}, sameTime = "at 9:40 for 25 min",
            )
        }
        audit("finish")
    }

    @Test fun `home`() {
        at {
            com.lockin.android.main.Home06Screen(
                greeting = "Good morning", profile = com.lockin.android.main.Profile(initial = "M"), lengths = com.lockin.android.domain.FocusLengths.presets(false), minutes = 25,
                showParrot = true, onMinutes = {}, onStart = {}, onYou = {}, canStart = true, onPickApps = {},
            )
        }
        audit("home")
    }

    // Onboarding V2, every new screen.

    private val v2 = com.lockin.android.qa.OnboardingV2Shots.all + com.lockin.android.qa.Phase3Shots.all

    @Test fun `onboarding v2 - goal`() = v2("goal")
    @Test fun `onboarding v2 - apps`() = v2("apps")
    @Test fun `onboarding v2 - real number`() = v2("real-number")
    @Test fun `onboarding v2 - guess`() = v2("guess")
    @Test fun `onboarding v2 - your number, measured`() = v2("your-number-measured")
    @Test fun `onboarding v2 - your number, estimate`() = v2("your-number-estimate")
    @Test fun `onboarding v2 - when`() = v2("when")
    @Test fun `onboarding v2 - quiet hours`() = v2("quiet-hours")
    @Test fun `onboarding v2 - laptop`() = v2("laptop")
    @Test fun `onboarding v2 - tried before`() = v2("tried")
    @Test fun `onboarding v2 - one lock`() = v2("one-lock")
    @Test fun `onboarding v2 - follow through`() = v2("follow-through")
    @Test fun `onboarding v2 - first wait`() = v2("first-wait")
    @Test fun `onboarding v2 - turn on by itself`() = v2("auto-lock")
    @Test fun `onboarding v2 - your plan`() = v2("plan-ready")
    @Test fun `onboarding v2 - make it official`() = v2("official")

    @Test fun `onboarding v2 - permissions, a schedule picked`() = v2("permissions-alarms")
    @Test fun `onboarding v2 - how your free week works`() = v2("free-week")
    @Test fun `onboarding v2 - the offer`() = v2("offer")

    @Test fun `onboarding v2 - create your account`() = v2("account")
    @Test fun `free version - the upgrade sheet`() = v2("free-sheet-session")
    @Test fun `free version - plan`() = v2("free-plan")
    @Test fun `free version - progress`() = v2("free-progress")

    @Test fun `pack - the first-run step`() = v2("step")
    @Test fun `pack - signed out`() = v2("pack-signed-out")
    @Test fun `pack - the board`() = v2("pack-sharing")
    @Test fun `pack - requests`() = v2("pack-request")
    @Test fun `pack - add by username`() = v2("pack-add")

    private fun v2(id: String) {
        at { com.lockin.android.qa.OnboardingV2Shots.Framed(v2.first { it.id == id }) }
        audit(id)
    }
}
