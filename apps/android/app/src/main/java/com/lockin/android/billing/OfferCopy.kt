package com.lockin.android.billing

import com.lockin.android.domain.WeekNumber
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/**
 * The paywall at the end of first run (Onboarding V2, screens 16 and 17): the words and the numbers. Pure. The hours
 * come from the user's own week (measured or guessed) and say they are an estimate; prices, the free week and the
 * saving all come from what Play lists, never typed in.
 */
object OfferCopy {
    // 16. How your free week works
    const val HOW_TITLE = "How your free week works"
    const val TODAY = "Today"
    const val HOW_TODAY = "Everything unlocks, free."
    const val HOW_REMIND = "We remind you, at least 3 working days before any charge."
    /** A week too full of public holidays to keep the 3 working days: the promise without the number. */
    const val HOW_REMIND_SHORT = "We remind you before any charge."
    const val HOW_STARTS = "Your plan starts: monthly or yearly, you pick next."
    const val CANCEL = "Cancel anytime in Google Play."
    const val NEXT = "Next"

    // 17. The offer
    const val TITLE = "Get your nights back"
    const val ESTIMATE = "An estimate."
    const val EVERYTHING = "Full lock on every device when they're online, from today."
    /** After [EVERYTHING], only where it fits with both plans and the button on screen. */
    const val PARROT = "Plus your parrot buddy."
    const val MONTHLY = "Monthly"
    const val YEARLY = "Yearly"
    const val WEEK_FREE = "1 week free"
    const val START_FREE_WEEK = "Start my free week"
    const val SUBSCRIBE = "Subscribe"
    /** Right above the button, every time: that it renews and how to cancel. */
    const val RENEWS = "Renews automatically. Cancel anytime in Google Play."
    /** The top-left ×, for TalkBack. */
    const val CLOSE = "Close"

    /** Only one plan has a free week on Play: it says which. */
    fun howStarts(plans: Set<Plan>): String =
        if (plans.size > 1) HOW_STARTS else "Your ${if (Plan.MONTHLY in plans) "monthly" else "yearly"} plan starts."

    /** Half of the week, rounded. Null: nothing worth saying. */
    fun backHours(week: WeekNumber?): Int? = week?.let { (it.hours / 2.0).roundToInt() }?.takeIf { it > 0 }

    fun back(hours: Int, goal: String?): String = "About $hours h a week back" + if (goal.isNullOrBlank()) "" else " for $goal"

    fun price(plan: Plan, price: String): String = if (plan == Plan.MONTHLY) "$price/month" else "$price/year"

    /**
     * What the yearly plan saves next to 12 months of the monthly one, in whole percent, rounded down, from Play's own
     * prices. Null: no saving, or the two aren't in the same currency.
     */
    fun savePercent(monthly: Price?, yearly: Price?): Int? {
        if (monthly == null || yearly == null || monthly.currency != yearly.currency || monthly.micros <= 0) return null
        return (100 - 100.0 * yearly.micros / (12.0 * monthly.micros)).toInt().takeIf { it > 0 }
    }

    /** A plan's second line: "S$44.98/year · 1 week free · Save 53%". */
    fun detail(card: PlanCard, save: Int?): String = lines(card, save).let { (price, extras) -> listOfNotNull(price, extras).joinToString(" · ") }

    /** The same in two parts: the price, and "1 week free · Save 53%" (null: neither). */
    fun lines(card: PlanCard, save: Int?): Pair<String, String?> = price(card.plan, card.price) to
        listOfNotNull(WEEK_FREE.takeIf { card.freeWeek }, save?.takeIf { card.plan == Plan.YEARLY }?.let { "Save $it%" }).joinToString(" · ").ifEmpty { null }

    /** What is charged and when, for the picked plan: "Free until Fri 18 Dec, then S$44.98/year." */
    fun charge(card: PlanCard, now: Long, zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault()): String =
        if (card.freeWeek) "Free until ${shortDate(trialEnd(now), zone, locale)}, then ${price(card.plan, card.price)}."
        else "Today: ${card.price}, then every ${if (card.plan == Plan.MONTHLY) "month" else "year"}."

    fun button(model: PaywallModel?): String = if (model == null || model.trial) START_FREE_WEEK else SUBSCRIBE

    private fun trialEnd(now: Long) = now + TrialReminder.TRIAL_DAYS * TrialReminder.DAY_MS

    /** "Sat 12 Dec". */
    fun shortDate(ms: Long, zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault()): String =
        DateTimeFormatter.ofPattern("EEE d MMM", locale).format(Instant.ofEpochMilli(ms).atZone(zone))

    /** Screen 16's three steps, for a free week started [now]: the reminder and the end are the app's own rule. */
    fun steps(now: Long, plans: Set<Plan>, zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault()): List<Pair<String, String>> {
        val end = trialEnd(now)
        val remind = TrialReminder.due(end)
        return listOf(
            TODAY to HOW_TODAY,
            shortDate(remind, zone, locale) to if (TrialReminder.inWindow(remind, end)) HOW_REMIND else HOW_REMIND_SHORT,
            shortDate(end, zone, locale) to howStarts(plans),
        )
    }
}
