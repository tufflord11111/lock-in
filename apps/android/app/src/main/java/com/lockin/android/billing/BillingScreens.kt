package com.lockin.android.billing

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.lockin.android.onboarding.Page
import com.lockin.android.parrot.Act
import com.lockin.android.parrot.FittedParrot
import com.lockin.android.ui.Label
import com.lockin.android.ui.NotebookCard
import com.lockin.android.ui.PrimaryButton
import com.lockin.android.ui.TextLink
import com.lockin.android.ui.theme.CardBorder
import com.lockin.android.ui.theme.CardShape
import com.lockin.android.ui.theme.Ink
import com.lockin.android.ui.theme.NotebookText

// The billing screens: plain models in, callbacks out (BillingRoutes.kt holds the state). None of them may stand
// between the user and a call, a running session, their history, account deletion or the cancel link.

/** A page title with the parrot beside it (shrunk to its slot, or gone), so the plans stay near the top at 1.3. */
@Composable
private fun TitleWithParrot(title: String, act: Act?) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = NotebookText.h1, modifier = Modifier.weight(1f).semantics { heading() })
        if (act != null) FittedParrot(act, maxScale = 0.4f, modifier = Modifier.width(120.dp))
    }
}

/** The small links under every price: cancel, restore, terms, privacy. Always there, never greyed. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BillingLinks(onManage: () -> Unit, onRestore: () -> Unit, onTerms: () -> Unit, onPrivacy: () -> Unit) {
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
        TextLink(PaywallCopy.CANCEL_ANYTIME, onClick = onManage)
        TextLink(PaywallCopy.RESTORE, onClick = onRestore)
        TextLink(PaywallCopy.TERMS, onClick = onTerms)
        TextLink(PaywallCopy.PRIVACY, onClick = onPrivacy)
    }
}

/** What the paywall needs besides its model. */
class PaywallActions(
    val onPlan: (Plan) -> Unit,
    val onBuy: () -> Unit,
    val onRestore: () -> Unit,
    val onManage: () -> Unit,
    val onTerms: () -> Unit,
    val onPrivacy: () -> Unit,
)

@Composable
private fun Message(text: String?) {
    if (text != null) Text(text, style = NotebookText.secondary, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
}

/** After a purchase: one line, the happy parrot, then the notifications ask (for the day-5 reminder). */
@Composable
fun TrialStartedScreen(
    trial: Boolean,
    notificationsOn: Boolean,
    showParrot: Boolean,
    progressStep: Int?,
    onTurnOn: () -> Unit,
    onNext: () -> Unit,
) = Page(progressStep, bottom = {
    if (trial && !notificationsOn) {
        PrimaryButton(TrialStartedCopy.TURN_ON, onClick = onTurnOn)
        TextLink(TrialStartedCopy.NOT_NOW, Modifier.align(Alignment.CenterHorizontally), onClick = onNext)
    } else {
        PrimaryButton(TrialStartedCopy.NEXT, onClick = onNext)
    }
}) {
    if (showParrot) Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        FittedParrot(Act("happy", intro = listOf("happy"), still = "happy"), maxScale = 0.5f)
    }
    Text(if (trial) TrialStartedCopy.TRIAL else TrialStartedCopy.PAID, style = NotebookText.h1, modifier = Modifier.semantics { heading() })
    if (trial && !notificationsOn) Text(TrialStartedCopy.ASK, style = NotebookText.body)
    if (trial && notificationsOn) Text(TrialStartedCopy.REMIND, style = NotebookText.body)
}

/**
 * "Keep your sessions with Lock-In Pro" when access couldn't be checked (the read failed, or offline with nothing kept):
 * no plans and no prices, only "Couldn't check your subscription. Try again." A lapsed account whose access is known
 * gets the offer instead (AppNav).
 */
@Composable
fun NotebookSafeScreen(
    line: String,
    busy: Boolean,
    showParrot: Boolean,
    actions: PaywallActions,
    onRetry: () -> Unit,
    onBack: () -> Unit,
) = Page(bottom = {
    PrimaryButton(NotebookSafeCopy.TRY_AGAIN, enabled = !busy, onClick = onRetry)
    BillingLinks(actions.onManage, actions.onRestore, actions.onTerms, actions.onPrivacy)
}) {
    TextLink("Back", Modifier.offset(x = (-8).dp), onClick = onBack)
    TitleWithParrot(NotebookSafeCopy.TITLE, if (showParrot) Act("sleep") else null)
    Text(line, style = NotebookText.body)
    Message(NotebookSafeCopy.CANT_CHECK)
}

/** Focus, from the reminder (TrialReminder.due) until the free week ends: the reminder, "Keep it", "Manage in Google Play". */
@Composable
fun TrialCard(text: String, onKeepIt: () -> Unit, onManage: () -> Unit, modifier: Modifier = Modifier) {
    // White, not the yellow pick: the blue links are about 5:1 here, 3.4:1 on yellow.
    NotebookCard(modifier.fillMaxWidth()) {
        Text(text, style = NotebookText.body)
        Spacer(Modifier.padding(top = 4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextLink(TrialReminder.KEEP_IT, onClick = onKeepIt)
            TextLink(TrialReminder.MANAGE, onClick = onManage)
        }
    }
}

/** Settings → Subscription. */
@Composable
fun SubscriptionScreen(info: SubscriptionInfo, busy: Boolean, message: String?, onManage: () -> Unit, onRestore: () -> Unit) =
    com.lockin.android.main.SettingsPage(SubscriptionCopy.TITLE) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            NotebookCard(Modifier.fillMaxWidth()) {
                SubLine("plan", info.plan)
                SubLine("status", info.status)
                if (info.date != null) SubLine("date", info.date)
            }
            PrimaryButton(SubscriptionCopy.MANAGE, onClick = onManage)
            com.lockin.android.ui.SecondaryButton(SubscriptionCopy.RESTORE, onClick = { if (!busy) onRestore() })
            Message(message)
        }
    }

@Composable
private fun ColumnScope.SubLine(label: String, text: String) {
    Column(Modifier.padding(vertical = 4.dp).semantics(mergeDescendants = true) {}) {
        Label(label)
        Text(text, style = NotebookText.body)
    }
}

/** Opens a web page or Play's subscription page; nothing happens if no app can (never a crash). */
fun openLink(context: Context, url: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}
