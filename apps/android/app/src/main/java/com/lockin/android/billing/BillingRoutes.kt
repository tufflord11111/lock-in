package com.lockin.android.billing

import androidx.datastore.preferences.core.edit
import com.lockin.android.store
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

// The stateful side of the billing screens: Billing's read, Play's offers, a purchase or restore in flight.

private val NO_OFFERS = MutableStateFlow<List<Offer>>(emptyList())
private val IDLE = MutableStateFlow<PurchaseState>(PurchaseState.Idle)

object PurchaseCopy {
    const val PENDING = "Your payment is pending. Lock-In opens as soon as Google Play confirms it."
    const val NOTHING = "Nothing to restore on this account."
    fun failed(reason: String) = "Couldn't confirm the purchase ($reason). Try Restore in a moment."
}

/** Everything a page with plans on it shares: the paywall and the notebook screen. */
private class Shop(
    val model: PaywallModel?,
    val loading: Boolean,
    val busy: Boolean,
    val message: String?,
    val actions: PaywallActions,
)

@Composable
private fun rememberShop(
    signedIn: Boolean, onSignIn: () -> Unit, onBought: (trial: Boolean) -> Unit,
    plan: Plan = Plan.YEARLY, onPlan: (Plan) -> Unit = {},
): Shop {
    val context = LocalContext.current
    val activity = androidx.activity.compose.LocalActivity.current
    val scope = rememberCoroutineScope()
    val repo by Billing.repo.collectAsState()
    val billing by Billing.state.collectAsState()
    val offers by (repo?.offers ?: NO_OFFERS).collectAsState()
    val purchase by (repo?.purchase ?: IDLE).collectAsState()
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    // Only a purchase started here moves on: an old Verified from earlier doesn't.
    var awaiting by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { Billing.configure(context); Billing.refresh(context) }
    LaunchedEffect(repo) {
        val r = repo ?: return@LaunchedEffect
        runCatching { r.refreshOffers() }
        loading = false
    }
    // Kept for the trial reminder, which must say the price that starts.
    LaunchedEffect(offers) {
        val prices = PlanPrices.encode(offers) ?: return@LaunchedEffect
        runCatching { context.store.edit { it[com.lockin.android.data.AppKeys.PLAN_PRICES] = prices } }
    }

    suspend fun done() {
        val e = Billing.refresh(context).getOrNull() ?: repo?.entitlement?.value
        awaiting = false
        onBought(e?.status == "trial")
    }

    LaunchedEffect(purchase, awaiting) {
        if (!awaiting) return@LaunchedEffect
        when (val s = purchase) {
            PurchaseState.Verified, is PurchaseState.AlreadyActive -> { Billing.took(context, repo?.entitlement?.value); done() }
            PurchaseState.Pending -> message = PurchaseCopy.PENDING
            is PurchaseState.Failed -> { message = PurchaseCopy.failed(s.reason); awaiting = false }
            else -> {}
        }
    }

    // Live read, else (no answer yet, offline) the last one the server sent; nothing known: used.
    val trialUsed = billing.trialUsed
    val model = if (loading && offers.isEmpty()) null else PaywallCopy.build(offers, trialUsed, plan)
    val needsAccount = Billing.fake == null && !signedIn

    val actions = PaywallActions(
        onPlan = onPlan,
        onBuy = {
            val r = repo
            if (needsAccount) onSignIn()
            else if (r != null && activity != null && !busy) scope.launch {
                busy = true
                message = null
                awaiting = true
                val result = r.buy(plan, ActivityHost(activity))
                if (result is BuyResult.Blocked && result.gate is Gate.AlreadyActive) done()
                else if (result !is BuyResult.Launched) { awaiting = false; message = PaywallMore.failed(result) }
                busy = false
            }
        },
        onRestore = {
            val r = repo
            if (needsAccount) onSignIn()
            else if (r != null && !busy) scope.launch {
                busy = true
                message = null
                r.restore()
                val e = Billing.refresh(context)
                busy = false
                if (e.getOrNull()?.active == true) onBought(e.getOrNull()?.status == "trial")
                else message = if (e.isFailure) PaywallMore.failed(BuyResult.Blocked(Gate.Unknown)) else PurchaseCopy.NOTHING
            }
        },
        onManage = { openLink(context, manageSubscriptionUrl(context.packageName)) },
        onTerms = { openLink(context, PaywallCopy.TERMS_URL) },
        onPrivacy = { openLink(context, PaywallCopy.PRIVACY_URL) },
    )
    return Shop(model, loading, busy, message, actions)
}

/** The offer (screen 17), live. [plan] is kept by the caller, so signing in on the way doesn't lose the pick. */
@Composable
fun OfferRoute(
    week: OfferWeek,
    signedIn: Boolean,
    showParrot: Boolean,
    plan: Plan,
    onPlan: (Plan) -> Unit,
    onSignIn: () -> Unit,
    onBought: (trial: Boolean) -> Unit,
    onClose: () -> Unit,
) {
    val shop = rememberShop(signedIn, onSignIn, onBought, plan, onPlan)
    OfferScreen(week, shop.model, shop.loading, shop.busy, shop.message, showParrot, shop.actions, onClose)
}

/** The plans that would start a free week, from Play's offers (loaded here) and the account: screen 16 shows only then. */
@Composable
fun rememberFreeWeeks(load: Boolean): Set<Plan> {
    val context = LocalContext.current
    val repo by Billing.repo.collectAsState()
    val billing by Billing.state.collectAsState()
    val offers by (repo?.offers ?: NO_OFFERS).collectAsState()
    LaunchedEffect(load, repo) {
        if (!load) return@LaunchedEffect
        Billing.configure(context)
        runCatching { repo?.refreshOffers() }
    }
    return if (load) PaywallCopy.build(offers, billing.trialUsed, Plan.YEARLY).freeWeeks else emptySet()
}

/** "Back up your sessions", live. */
@Composable
fun NotebookSafeRoute(
    signedIn: Boolean,
    showParrot: Boolean,
    onSignIn: () -> Unit,
    onBought: (trial: Boolean) -> Unit,
    onBack: () -> Unit,
) {
    // The shop only for Restore, Manage, Terms and Privacy: no plans are shown here.
    val shop = rememberShop(signedIn, onSignIn, onBought)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var retrying by remember { mutableStateOf(false) }
    NotebookSafeScreen(
        NotebookSafeCopy.saved(signedIn), shop.busy || retrying, showParrot, shop.actions, onBack = onBack,
        onRetry = {
            if (!retrying) scope.launch {
                retrying = true
                Billing.refresh(context)
                retrying = false
            }
        },
    )
}

/** Settings → Subscription, live. */
@Composable
fun SubscriptionRoute(signedIn: Boolean, onSignIn: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val read by Billing.read.collectAsState()
    val billing by Billing.state.collectAsState()
    val repo by Billing.repo.collectAsState()
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { Billing.refresh(context) }
    val access = billing.access
    val fmt = remember { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM) }
    // Offline, the last entitlement the server sent stands in for the read.
    val shown = read?.getOrNull() ?: if (read?.isSuccess == true) null else Billing.cached()?.entitlement
    val info = SubscriptionCopy.info(shown, access) { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).format(fmt) }
    SubscriptionScreen(
        info, busy, message,
        onManage = { openLink(context, manageSubscriptionUrl(context.packageName)) },
        onRestore = {
            if (Billing.fake == null && !signedIn) onSignIn()
            else scope.launch {
                busy = true
                message = null
                repo?.restore()
                val e = Billing.refresh(context)
                busy = false
                message = if (e.getOrNull()?.active == true) null else if (e.isFailure) PaywallMore.failed(BuyResult.Blocked(Gate.Unknown)) else PurchaseCopy.NOTHING
            }
        },
    )
}

/** "Trial started", with the notifications ask for the day-5 reminder. */
@Composable
fun TrialStartedRoute(trial: Boolean, showParrot: Boolean, progressStep: Int?, onNext: () -> Unit) {
    val context = LocalContext.current
    var on by remember { mutableStateOf(com.lockin.android.Permissions.check(context).notifications) }
    val ask = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
    ) { granted ->
        on = granted
        onNext()
    }
    TrialStartedScreen(
        trial = trial,
        notificationsOn = on,
        showParrot = showParrot,
        progressStep = progressStep,
        onTurnOn = {
            if (android.os.Build.VERSION.SDK_INT >= 33) ask.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            // Below 13 there's no prompt: notifications were switched off in settings, so open them there.
            else runCatching {
                context.startActivity(
                    android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
        },
        onNext = onNext,
    )
}
