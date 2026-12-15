package com.lockin.android.billing

import java.security.MessageDigest

/**
 * The pure rules of Play billing: which offer to sell, whether a purchase may start, and the account id Play is
 * given. No Android or Play classes here, so they unit-test with plain JUnit (BillingRulesTest).
 *
 * Model (functions/BILLING.md, "Model as of 9 Dec 2026"): one subscription per Lock-In account, from Play or
 * Stripe; the 7-day trial is on either plan and once per account; the server's /entitlements/$uid is the only
 * truth about whether someone has paid.
 */
object BillingIds {
    const val PRODUCT = "lockin_pro"
    const val YEARLY = "yearly"
    const val MONTHLY = "monthly"
    const val TRIAL_OFFER = "trial-7d"
}

enum class Plan(val basePlanId: String) { YEARLY(BillingIds.YEARLY), MONTHLY(BillingIds.MONTHLY) }

/** A price as Play's ProductDetails gives it: never typed into the app. [formatted] is Play's own text ("S$44.98"). */
data class Price(val micros: Long, val currency: String, val formatted: String)

/** One pricing phase of an offer, as ProductDetails lists it (a free trial phase has 0 micros). */
data class PricingPhase(val micros: Long, val currency: String, val formatted: String)

/** The price sent with verifyPlayPurchase as `displayPrice`. */
object DisplayPrice {
    /** The recurring (paid) phase: the last phase with a price above 0, never the free trial. */
    fun recurring(phases: List<PricingPhase>): Price? =
        phases.lastOrNull { it.micros > 0L }?.let { Price(it.micros, it.currency, it.formatted) }

    /**
     * Play's formatted price of the yearly base plan's recurring phase, from the ProductDetails the paywall loaded;
     * null (omitted from the call) when they haven't loaded or list no paid yearly base plan.
     */
    fun of(offers: List<Offer>): String? =
        offers.firstOrNull { it.basePlanId == BillingIds.YEARLY && it.offerId == null }
            ?.price?.takeIf { it.micros > 0L }?.formatted
}

/**
 * One purchasable option of lockin_pro: a base plan (offerId null) or an offer on it. [price] is what it renews at
 * (the last pricing phase), [trialDays] the length of a free first phase (0 without one). Both from ProductDetails.
 */
data class Offer(
    val basePlanId: String,
    val offerId: String?,
    val offerToken: String,
    val price: Price? = null,
    val trialDays: Int = 0,
)

/** /entitlements/$uid as the server wrote it (functions/src/entitlement.ts). Read only: the app never writes it. */
data class Entitlement(
    val active: Boolean,
    val source: String?,
    val status: String?,
    val plan: String?,
    val trialUsed: Boolean,
    val currentPeriodEnd: Long?,
    /** When the free week ends (only while status is trial). */
    val trialEndsAt: Long? = null,
) {
    companion object {
        /** Parses the database value (or the callable's `entitlement` map). Null when absent or unusable. */
        fun from(value: Any?): Entitlement? {
            val m = value as? Map<*, *> ?: return null
            val active = m["active"] as? Boolean ?: return null
            return Entitlement(
                active = active,
                source = m["source"] as? String,
                status = m["status"] as? String,
                plan = m["plan"] as? String,
                trialUsed = m["trialUsed"] == true,
                currentPeriodEnd = (m["currentPeriodEnd"] as? Number)?.toLong(),
                trialEndsAt = (m["trialEndsAt"] as? Number)?.toLong(),
            )
        }
    }
}

object OfferChoice {
    /**
     * The offer to launch for [plan]:
     * - trial never used: the plan's trial-7d offer if Play lists it with its 7 free days, else the base plan;
     * - trial used: the base plan itself, never the trial offer (Play's own eligibility is per Google account, so it
     *   would hand a second trial to someone who trialed on the web or on another Google account).
     * Null when Play doesn't list the base plan. Other offers (none exist yet) are never chosen.
     */
    fun choose(offers: List<Offer>, plan: Plan, trialUsed: Boolean): Offer? {
        val forPlan = offers.filter { it.basePlanId == plan.basePlanId }
        val base = forPlan.firstOrNull { it.offerId == null }
        if (!trialUsed) {
            return forPlan.firstOrNull { it.offerId == BillingIds.TRIAL_OFFER && it.trialDays == TrialReminder.TRIAL_DAYS } ?: base
        }
        return base
    }
}

/** Whether a purchase may start. Anything but [Allowed] means the purchase flow is not launched. */
sealed interface Gate {
    data object Allowed : Gate
    /** BuildConfig.BILLING_ENABLED is false (release, for now). */
    data object Disabled : Gate
    data object SignedOut : Gate
    /** /entitlements/$uid couldn't be read: never sell blind. */
    data object Unknown : Gate
    /** Already entitled (play, stripe or legacy): selling again would be a second subscription. */
    data class AlreadyActive(val source: String?) : Gate

    companion object {
        fun of(enabled: Boolean, uid: String?, entitlement: Result<Entitlement?>): Gate = when {
            !enabled -> Disabled
            uid.isNullOrBlank() -> SignedOut
            entitlement.isFailure -> Unknown
            entitlement.getOrNull()?.active == true -> AlreadyActive(entitlement.getOrNull()?.source)
            else -> Allowed
        }
    }
}

/**
 * BillingFlowParams.setObfuscatedAccountId: the SHA-256 hex of the Firebase uid (64 chars, Play's limit). The
 * server's verifyPlayPurchase refuses a purchase whose id isn't sha256(caller's uid); the raw uid never goes to Play.
 */
fun obfuscatedAccountId(uid: String): String =
    MessageDigest.getInstance("SHA-256").digest(uid.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
