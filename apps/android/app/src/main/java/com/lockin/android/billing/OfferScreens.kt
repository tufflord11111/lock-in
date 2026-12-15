package com.lockin.android.billing

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lockin.android.domain.WeekNumber
import com.lockin.android.onboarding.Page
import com.lockin.android.parrot.Act
import com.lockin.android.parrot.FittedParrot
import com.lockin.android.ui.ChoiceRow
import com.lockin.android.ui.NotebookCard
import com.lockin.android.ui.PrimaryButton
import com.lockin.android.ui.theme.CardShape
import com.lockin.android.ui.theme.Ink
import com.lockin.android.ui.theme.NotebookText

// Onboarding V2's screens 16 and 17 (docs/spec/SCREENS.md "Paywall"). Plain models in, callbacks out.

/** What the offer says back: the user's own week and goal, nothing else. */
data class OfferWeek(val week: WeekNumber?, val goal: String?)

const val OFFER_ERROR = "offer-error"

/** 16. Today, the reminder, the day the plan starts. Only shown when Play offers a free week and it isn't used. */
@Composable
fun FreeWeekScreen(plans: Set<Plan>, progressStep: Int?, now: Long = System.currentTimeMillis(), onNext: () -> Unit) =
    Page(progressStep, bottom = { PrimaryButton(OfferCopy.NEXT, onClick = onNext) }) {
        Text(OfferCopy.HOW_TITLE, style = NotebookText.h1, modifier = Modifier.semantics { heading() })
        NotebookCard(Modifier.fillMaxWidth()) {
            OfferCopy.steps(now, plans).forEachIndexed { i, (day, what) ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(vertical = 6.dp)) {
                    Box(
                        Modifier.defaultMinSize(32.dp, 32.dp).clip(CardShape).background(Ink.accent).border(2.dp, Ink.ink, CardShape).padding(horizontal = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text("${i + 1}", style = NotebookText.body) }
                    Column(Modifier.weight(1f)) {
                        Text(day, style = NotebookText.button, color = Ink.ink)
                        Text(what, style = NotebookText.body)
                    }
                }
            }
        }
        Text(OfferCopy.CANCEL, style = NotebookText.body)
    }

/** 17. The offer. The × (and system back) goes on without a plan. Monthly first, yearly already picked. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OfferScreen(
    week: OfferWeek,
    model: PaywallModel?,
    loading: Boolean,
    busy: Boolean,
    message: String?,
    showParrot: Boolean,
    actions: PaywallActions,
    onClose: () -> Unit,
    now: Long = System.currentTimeMillis(),
) {
    androidx.activity.compose.BackHandler(onBack = onClose)
    val usable = model != null && !model.unavailable
    val chosen = model?.let { if (it.selected == Plan.YEARLY) it.yearly else it.monthly }
    val fine = NotebookText.secondary.copy(fontSize = 15.sp, lineHeight = 19.sp)
    Page(fits = OFFER_FITS, bottom = {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            // Errors in the fixed area: always whole, never under the scroll's fade.
            val error = message ?: if (!loading && !usable) PaywallCopy.UNAVAILABLE else null
            if (error != null) Text(
                error, style = NotebookText.body, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp).testTag(OFFER_ERROR).semantics { liveRegion = LiveRegionMode.Polite },
            )
            if (chosen != null) Text(
                OfferCopy.charge(chosen, now), style = NotebookText.body.copy(fontSize = 18.sp, lineHeight = 22.sp),
                textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
            )
            Text(OfferCopy.RENEWS, style = fine, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 8.dp))
            PrimaryButton(OfferCopy.button(model), enabled = usable && !busy, onClick = actions.onBuy)
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                FineLink(PaywallCopy.RESTORE, actions.onRestore)
                FineLink(PaywallCopy.TERMS, actions.onTerms)
                FineLink(PaywallCopy.PRIVACY, actions.onPrivacy)
            }
        }
    }) {
        // 0: everything, with the parrot. 1: no parrot and no parrot line. 2: the same words, smaller, so both plans and
        // the button are on screen together at large text.
        val fit = com.lockin.android.onboarding.LocalFit.current
        val small = fit >= 2
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            CloseX(onClose, Modifier.offset(x = (-14).dp))
            Text(
                OfferCopy.TITLE, style = if (small) NotebookText.h1.copy(fontSize = 25.sp, lineHeight = 29.sp) else NotebookText.h1,
                modifier = Modifier.weight(1f).offset(x = (-8).dp).semantics { heading() },
            )
        }
        OfferCopy.backHours(week.week)?.let { h ->
            if (small) Text("${OfferCopy.back(h, week.goal)}. ${OfferCopy.ESTIMATE}", style = NotebookText.body.copy(fontSize = 18.sp, lineHeight = 22.sp))
            else Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(OfferCopy.back(h, week.goal), style = NotebookText.body.copy(fontSize = 22.sp, lineHeight = 28.sp))
                Text(OfferCopy.ESTIMATE, style = NotebookText.secondary)
            }
        }
        Text(
            if (fit == 0) "${OfferCopy.EVERYTHING} ${OfferCopy.PARROT}" else OfferCopy.EVERYTHING,
            style = if (small) NotebookText.body.copy(fontSize = 18.sp, lineHeight = 22.sp) else NotebookText.body,
        )
        for (card in listOfNotNull(model?.monthly, model?.yearly)) {
            val name = if (card.plan == Plan.MONTHLY) OfferCopy.MONTHLY else OfferCopy.YEARLY
            val lines = OfferCopy.lines(card, model?.savePercent)
            ChoiceRow(
                if (small) "$name · ${lines.first}" else name,
                selected = card.plan == model?.selected,
                detail = if (small) lines.second else listOfNotNull(lines.first, lines.second).joinToString(" · "),
            ) { actions.onPlan(card.plan) }
        }
        // Under the plans, and only where there's room: at large text the plans come first.
        if (showParrot && fit == 0) Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            if (com.lockin.android.onboarding.LocalFitProbe.current) Box(Modifier.size(150.dp, 90.dp))
            else FittedParrot(Act("happy", still = "happy"), maxScale = 0.5f, modifier = Modifier.size(150.dp, 90.dp))
        }
    }
}

private const val OFFER_FITS = 3

/** The top-left close: an ink "×" on a 48 dp target, "Close" for TalkBack. */
@Composable
private fun CloseX(onClose: () -> Unit, modifier: Modifier = Modifier) = Box(
    modifier
        .size(48.dp)
        .clip(CircleShape)
        .clickable(role = Role.Button, onClickLabel = OfferCopy.CLOSE, onClick = onClose)
        .semantics { contentDescription = OfferCopy.CLOSE },
    contentAlignment = Alignment.Center,
) {
    Canvas(Modifier.size(16.dp)) {
        val w = 2.5.dp.toPx()
        drawLine(Ink.ink, Offset(0f, 0f), Offset(size.width, size.height), w, cap = StrokeCap.Round)
        drawLine(Ink.ink, Offset(size.width, 0f), Offset(0f, size.height), w, cap = StrokeCap.Round)
    }
}

@Composable
private fun FineLink(text: String, onClick: () -> Unit) = Box(
    Modifier.heightIn(min = 48.dp).defaultMinSize(minWidth = 48.dp).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 12.dp),
    contentAlignment = Alignment.Center,
) { Text(text, style = NotebookText.secondary.copy(fontSize = 16.sp, lineHeight = 20.sp, color = Ink.label)) }
