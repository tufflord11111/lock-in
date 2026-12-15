package com.lockin.android.billing

import java.text.NumberFormat
import java.util.Currency
import java.util.Locale

// The pure paywall: who may start what, what the paywall says, when the trial reminder fires. No Android here.
// The server's /entitlements/$uid is the only truth; nothing below ever decides someone has paid.

/** Where an account stands, from one read of /entitlements/$uid. */
enum class Access {
    /** BILLING_ENABLED is off (release, for now): everything is open, as before billing. */
    Open,
    /** Paid: active, legacy, grace, or cancelled but still in the paid period. */
    Entitled,
    /** In the free week. */
    Trial,
    /** Read fine, and there's no active entitlement: trial ended, expired, or never subscribed. */
    NotEntitled,
    /** Not read yet, or the read failed, and nothing to go on: fail closed for new sessions only. */
    Unknown;

    companion object {
        /**
         * [read] is null before the first read. Signed out reads as success(null): not entitled. With no answer
         * yet (null, or offline: [EntitlementOffline]) the last entitlement the server sent this account
         * ([cached], see [CachedEntitlement.forAccount]) stands in, so a paying account stays unlocked offline. Any
         * other failure (the server refused, an unusable answer) never falls back to the cache: Unknown.
         */
        fun of(enabled: Boolean, read: Result<Entitlement?>?, cached: CachedEntitlement? = null): Access = when {
            !enabled -> Open
            read != null && read.isSuccess -> from(read.getOrNull())
            read == null || read.isOffline() -> if (cached != null) from(cached.entitlement) else Unknown
            else -> Unknown
        }

        private fun from(e: Entitlement?): Access = when {
            e?.active != true -> NotEntitled
            e.status == "trial" -> Trial
            else -> Entitled
        }
    }
}

/** What each access state lets the user do. A running session is never touched. */
object AccessRules {
    /** Everything open: no free-version limits (FreeMode) on sessions, schedules, limits, laptop sync or the week. */
    fun pro(a: Access): Boolean = a == Access.Open || a == Access.Entitled || a == Access.Trial

    /** Ending, bailing out of, or finishing a running session: always. */
    @Suppress("UNUSED_PARAMETER")
    fun canFinishRunning(a: Access): Boolean = true

    /** Reading history and progress: always. */
    @Suppress("UNUSED_PARAMETER")
    fun canReadHistory(a: Access): Boolean = true

    /** The paywall shows at the end of onboarding only when billing is on and the account isn't entitled. */
    fun paywallAfterOnboarding(a: Access): Boolean = a == Access.NotEntitled || a == Access.Unknown
}

/** ISO 8601 periods as Play writes them ("P7D", "P1W", "P1M", "P1Y"). */
object PlayPeriod {
    fun days(period: String?): Int {
        val m = Regex("""P(?:(\d+)Y)?(?:(\d+)M)?(?:(\d+)W)?(?:(\d+)D)?""").matchEntire(period ?: return 0) ?: return 0
        val (y, mo, w, d) = m.destructured
        return (y.toIntOrNull() ?: 0) * 365 + (mo.toIntOrNull() ?: 0) * 30 + (w.toIntOrNull() ?: 0) * 7 + (d.toIntOrNull() ?: 0)
    }
}

object PriceText {
    /**
     * The yearly price over 12 months, written the way Play wrote the yearly one (same symbol, same separators):
     * "S$44.98" gives "S$3.74". Rounded down to the cent, so it never reads higher than what is billed.
     */
    fun perMonth(yearly: Price, locale: Locale = Locale.getDefault()): String {
        val cents = yearly.micros / 12 / 10_000
        // Digits, with . , space or no-break space between them.
        val number = Regex("[0-9][0-9.,\\u00A0 ]*[0-9]|[0-9]").find(yearly.formatted)
        if (number == null) {
            val f = NumberFormat.getCurrencyInstance(locale)
            runCatching { f.currency = Currency.getInstance(yearly.currency) }
            return f.format(cents / 100.0)
        }
        val raw = number.value
        // The last . or , followed by exactly two digits is the decimal mark; the other one groups thousands.
        val decMatch = Regex("""[.,](?=\d{2}$)""").find(raw)
        val dec = decMatch?.value
        // Play's own thousands separator, if it used one ("59,000", "549.000", "1 234,50"), for the whole part.
        val group = raw.withIndex().firstOrNull { (i, c) -> !c.isDigit() && i != decMatch?.range?.first }?.value
        val whole = (cents / 100).toString().let { w -> if (group == null) w else w.reversed().chunked(3).joinToString(group.toString()).reversed() }
        val frac = cents % 100
        val text = if (dec != null) "$whole$dec${frac.toString().padStart(2, '0')}" else whole
        return yearly.formatted.replaceRange(number.range, text)
    }
}

/** One plan as the paywall shows it. */
data class PlanCard(val plan: Plan, val price: String, val perMonth: String?, val offer: Offer) {
    /** Buying this starts the free week: Play lists a 7-day free phase on the offer that would be launched. */
    val freeWeek: Boolean get() = offer.offerId == BillingIds.TRIAL_OFFER && offer.trialDays == TrialReminder.TRIAL_DAYS
}

/** Everything the paywall says, built from Play's offers and the server's trialUsed. */
data class PaywallModel(
    val yearly: PlanCard?,
    val monthly: PlanCard?,
    val selected: Plan,
    /** True when the selected plan would start the free week. */
    val trial: Boolean,
    /** Play listed nothing to buy (not set up, offline): no prices are shown and the button is off. */
    val unavailable: Boolean,
    /** "Save 53%" on yearly, from Play's two prices ([OfferCopy.savePercent]); null: nothing to say. */
    val savePercent: Int? = null,
) {
    /** The plans that would start a free week. */
    val freeWeeks: Set<Plan> get() = listOfNotNull(yearly, monthly).filter { it.freeWeek }.map { it.plan }.toSet()
}

object PaywallCopy {
    const val CANCEL_ANYTIME = "Cancel anytime in Google Play"
    const val RESTORE = "Restore"
    const val TERMS = "Terms"
    const val PRIVACY = "Privacy"
    const val TERMS_URL = "https://lockinme.com/terms"
    const val PRIVACY_URL = "https://lockinme.com/privacy"
    const val UNAVAILABLE = "Prices aren't loading right now. Check your connection and try again."

    /**
     * Whether the free week counts as used, for what the paywall says: the server's trialUsed from a successful read
     * (signed out reads as success(null): not used). With no answer yet (before the first read, or offline), what
     * the server last sent this account ([cached]) if it sent an entitlement; nothing known, or any other failure:
     * used. So the screen never promises 7 free days it can't vouch for (desktop: trialUsedFor).
     */
    fun trialUsed(read: Result<Entitlement?>?, cached: CachedEntitlement? = null): Boolean = when {
        read != null && read.isSuccess -> read.getOrNull()?.trialUsed == true
        read == null || read.isOffline() -> cached?.entitlement?.trialUsed ?: true
        else -> true
    }

    fun build(
        offers: List<Offer>, trialUsed: Boolean, selected: Plan, locale: Locale = Locale.getDefault(),
    ): PaywallModel {
        fun card(plan: Plan): PlanCard? {
            // The price is the base plan's: an offer's first phase may be free.
            val base = offers.firstOrNull { it.basePlanId == plan.basePlanId && it.offerId == null } ?: return null
            val price = base.price ?: return null
            val buy = OfferChoice.choose(offers, plan, trialUsed) ?: return null
            return PlanCard(plan, price.formatted, if (plan == Plan.YEARLY) PriceText.perMonth(price, locale) else null, buy)
        }
        val yearly = card(Plan.YEARLY)
        val monthly = card(Plan.MONTHLY)
        val chosen = when (selected) { Plan.YEARLY -> yearly; Plan.MONTHLY -> monthly }
        fun base(plan: Plan) = offers.firstOrNull { it.basePlanId == plan.basePlanId && it.offerId == null }?.price
        return PaywallModel(
            yearly = yearly,
            monthly = monthly,
            selected = selected,
            trial = chosen?.freeWeek == true,
            unavailable = chosen == null,
            savePercent = OfferCopy.savePercent(base(Plan.MONTHLY), base(Plan.YEARLY)),
        )
    }
}

/** The day-5 reminder: two days before the free week ends. */
/**
 * The free week's reminder: a notification, and a Focus card from then until the trial ends.
 *
 * When: trial start + 2 days (5 calendar days before the end). Singapore's CPFTA opt-out rules want the notice at
 * least [MIN_WORKING_DAYS] and at most [MAX_WORKING_DAYS] working days before the end ([SgWorkingDays.between]), so
 * while fewer are left it moves a day earlier, never before the trial starts. A week that can't give 3 (a public
 * holiday on two weekdays, e.g. Chinese New Year) gets the reminder at the trial start, the earliest there is.
 */
object TrialReminder {
    const val DAY_MS = 24 * 60 * 60_000L
    const val TRIAL_DAYS = 7
    const val AFTER_START_DAYS = 2
    const val MIN_WORKING_DAYS = 3
    const val MAX_WORKING_DAYS = 14

    /** When the reminder is due for a free week ending at [end]. */
    fun due(end: Long): Long {
        val start = end - TRIAL_DAYS * DAY_MS
        var at = start + AFTER_START_DAYS * DAY_MS
        while (at - DAY_MS >= start && SgWorkingDays.between(at, end) < MIN_WORKING_DAYS) at -= DAY_MS
        return at
    }

    /** Within the notice window the rules ask for. */
    fun inWindow(at: Long, end: Long): Boolean = SgWorkingDays.between(at, end) in MIN_WORKING_DAYS..MAX_WORKING_DAYS


    /**
     * When to post the reminder, or null: no running trial, already sent for this end ([sentFor]), or the trial over.
     * Missed (the phone was off, the app not opened): as soon as possible, while the trial still runs.
     */
    fun at(e: Entitlement?, now: Long, sentFor: Long? = null): Long? {
        if (e?.active != true || e.status != "trial") return null
        val end = e.trialEndsAt ?: return null
        if (sentFor == end || now >= end) return null
        return maxOf(due(end), now + 60_000L)
    }

    /** The Focus card: from the reminder time until the trial ends. */
    fun showCard(e: Entitlement?, now: Long): Boolean {
        if (e?.active != true || e.status != "trial") return false
        val end = e.trialEndsAt ?: return false
        return now >= due(end) && now < end
    }

    /** "Monday 14 December 2026", in the phone's time zone. */
    fun endDate(end: Long, zone: java.time.ZoneId = java.time.ZoneId.systemDefault(), locale: Locale = Locale.getDefault()): String =
        java.time.format.DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", locale).format(java.time.Instant.ofEpochMilli(end).atZone(zone))

    /** "Lock-In Yearly starts at S$44.98 a year"; without a price from Play, where to see it. */
    fun charge(plan: String?, price: String?): String {
        val monthly = plan == BillingIds.MONTHLY
        val name = if (monthly) "Lock-In Monthly" else "Lock-In Yearly"
        return if (price != null) "$name starts at $price ${if (monthly) "a month" else "a year"}"
        else "$name starts at the price shown in Google Play"
    }

    fun text(endDate: String, plan: String?, price: String?, focusedMinutes: Long): String =
        "Your free week ends on $endDate. Then ${charge(plan, price)}. To cancel before then: $MANAGE. " +
            "You've locked in ${com.lockin.android.domain.FinishA.backTime(focusedMinutes)} so far."

    const val KEEP_IT = "Keep it"
    const val MANAGE = "Manage in Google Play"
}

/** The base plans' prices as Play last listed them ("yearly=S$44.98"), kept so the reminder can say what starts. */
object PlanPrices {
    fun encode(offers: List<Offer>): String? =
        offers.filter { it.offerId == null && it.price != null }
            .joinToString("\n") { "${it.basePlanId}=${it.price!!.formatted}" }.ifEmpty { null }

    fun of(stored: String?, plan: String?): String? =
        stored?.lineSequence()?.firstOrNull { it.substringBefore('=') == (plan ?: BillingIds.YEARLY) }?.substringAfter('=')
}

/** Play's subscription page for this app (the cancel/manage link). */
fun manageSubscriptionUrl(packageName: String): String =
    "https://play.google.com/store/account/subscriptions?sku=${BillingIds.PRODUCT}&package=$packageName"

/** Settings → Subscription. */
data class SubscriptionInfo(val plan: String, val status: String, val date: String?)

object SubscriptionCopy {
    const val TITLE = "Subscription"
    const val MANAGE = "Manage in Google Play"
    const val RESTORE = "Restore purchases"

    /** [date] formats an epoch-ms time for the user ("12 Dec 2026"). */
    fun info(e: Entitlement?, read: Access, date: (Long) -> String): SubscriptionInfo {
        if (read == Access.Unknown) return SubscriptionInfo("—", "Couldn't check right now", null)
        if (e == null) return SubscriptionInfo("None", "Not subscribed", null)
        val plan = when (e.plan) {
            "yearly" -> "Yearly"
            "monthly" -> "Monthly"
            "legacy" -> "Early supporter"
            else -> e.plan?.replaceFirstChar { it.uppercase() } ?: "Lock-In"
        }
        val end = e.currentPeriodEnd
        return when {
            e.status == "trial" -> SubscriptionInfo(plan, "Free trial", e.trialEndsAt?.let { "Trial ends ${date(it)}" })
            e.plan == "legacy" || e.source == "legacy" -> SubscriptionInfo(plan, "Active", null)
            e.status == "canceled" && e.active -> SubscriptionInfo(plan, "Cancelled, still on", end?.let { "Ends ${date(it)}" })
            e.status == "grace" -> SubscriptionInfo(plan, "Payment issue, still on", end?.let { "Fix by ${date(it)}" })
            e.status == "on_hold" -> SubscriptionInfo(plan, "On hold: payment failed", null)
            e.active -> SubscriptionInfo(plan, "Active", end?.let { "Renews ${date(it)}" })
            else -> SubscriptionInfo(plan, "Expired", end?.let { "Ended ${date(it)}" })
        }
    }
}

/** "Keep your sessions with Lock-In Pro": what a not-entitled account sees instead of a new session, a limit or a schedule. */
object NotebookSafeCopy {
    /** It sells the subscription (plan cards, Continue), so it says so; "Back up your sessions" is the sign-in card. */
    const val TITLE = "Keep your sessions with Lock-In Pro"
    /** The one plain line on what's saved: session history is what goes to the account (CloudPaths). */
    const val SAVED = "Your sessions are kept in your account, next to your laptop's."
    const val SIGN_IN_TO_SAVE = "Sign in to keep your sessions in your account, next to your laptop's."

    fun saved(signedIn: Boolean): String = if (signedIn) SAVED else SIGN_IN_TO_SAVE
    /**
     * Access unknown (the read failed and nothing is kept for this account): no plans, no sales. The account may well
     * be paying; this asks to try the read again.
     */
    const val CANT_CHECK = "Couldn't check your subscription. Try again."
    const val TRY_AGAIN = "Try again"

}

/** The screen after a purchase. */
object TrialStartedCopy {
    const val TRIAL = "Your 7 free days start now."
    const val PAID = "You're in. Thanks for backing Lock-In."
    const val ASK = "Turn on notifications so we can remind you before your free week ends."
    /** Notifications already on: the promise, plainly. */
    const val REMIND = "We'll remind you before your free week ends."
    const val TURN_ON = "Turn on notifications"
    const val NEXT = "Next"
    const val NOT_NOW = "Not now"
}

object PaywallMore {
    const val SIGN_IN_FIRST = "Sign in first, so the plan follows your account."

    fun failed(r: BuyResult): String? = when (r) {
        is BuyResult.Launched -> null
        is BuyResult.Blocked -> when (r.gate) {
            is Gate.AlreadyActive -> "You already have Lock-In on this account."
            Gate.Unknown -> NotebookSafeCopy.CANT_CHECK
            Gate.SignedOut -> SIGN_IN_FIRST
            else -> "Buying isn't on in this version."
        }
        BuyResult.PlayUnavailable -> "Google Play isn't answering. Try again in a moment."
        BuyResult.NoOffer -> "That plan isn't available right now."
        is BuyResult.LaunchFailed -> "Google Play couldn't open the purchase (${r.code})."
    }
}
