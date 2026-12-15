package com.lockin.android.billing

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** What the purchase flow is launched from. The real one wraps an Activity (GooglePlayBilling.ActivityHost). */
interface BillingHost

/** A purchase as Play reports it. [obfuscatedAccountId] is what this app set when it launched the flow. */
data class PlayPurchase(
    val token: String,
    val products: List<String>,
    val purchased: Boolean,
    val obfuscatedAccountId: String?,
)

/** Google Play Billing, reduced to what the repository needs. GooglePlayBilling is the real one. */
interface PlayBilling {
    suspend fun connect(): Boolean
    /** lockin_pro's subscription offers (base plans and offers), empty when Play has none. */
    suspend fun offers(): List<Offer>
    /** Starts Play's purchase sheet. Returns Play's response code (0 = OK). */
    fun launch(host: BillingHost, offer: Offer, obfuscatedAccountId: String): Int
    /** Purchases Play still has for this Google account (queryPurchasesAsync, SUBS). */
    suspend fun purchases(): List<PlayPurchase>
    /** Purchases completed (or updated) in a purchase sheet. */
    val updates: Flow<List<PlayPurchase>>
}

/** A server read of /entitlements/$uid. Throws when it can't be read. */
fun interface EntitlementReader {
    suspend fun read(uid: String): Entitlement?
}

/** The verifyPlayPurchase callable (functions/src/billing/play.ts). */
fun interface PurchaseVerifier {
    /** [displayPrice]: Play's formatted yearly price ([DisplayPrice.of]); null leaves it out of the call. */
    suspend fun verify(purchaseToken: String, productId: String, displayPrice: String?): VerifyOutcome
}

sealed interface VerifyOutcome {
    data class Verified(val entitlement: Entitlement?) : VerifyOutcome
    data class AlreadyActive(val source: String?) : VerifyOutcome
    data class Failed(val reason: String) : VerifyOutcome
}

sealed interface BuyResult {
    data class Blocked(val gate: Gate) : BuyResult
    data object PlayUnavailable : BuyResult
    /** Play doesn't list the base plan (not set up in Play Console, or not available to this account). */
    data object NoOffer : BuyResult
    data class Launched(val offer: Offer) : BuyResult
    data class LaunchFailed(val code: Int) : BuyResult
}

sealed interface PurchaseState {
    data object Idle : PurchaseState
    /** Paid in Play, waiting for the server (or a pending payment Play hasn't confirmed). */
    data object Verifying : PurchaseState
    data object Pending : PurchaseState
    data object Verified : PurchaseState
    data class AlreadyActive(val source: String?) : PurchaseState
    data class Failed(val reason: String) : PurchaseState
}

/**
 * Play Billing groundwork; no paywall UI uses it yet.
 *
 * - Never launches a purchase while /entitlements/$uid is active (read from the server first; a failed read
 *   doesn't launch either).
 * - Yearly sells the trial-7d offer only while entitlements.trialUsed isn't true; after that, the base plan.
 * - Sets obfuscatedAccountId = sha256 hex of the Firebase uid.
 * - After a purchase, calls verifyPlayPurchase; the user counts as paid only when the server's entitlement says
 *   so. [entitlement] only ever holds what the server returned: there is no local "paid" flag, nothing is cached
 *   to disk here, and a purchase Play reports doesn't by itself change it.
 * - With [enabled] false (BuildConfig.BILLING_ENABLED, off in release) it never connects to Play.
 */
class BillingRepository(
    private val enabled: Boolean,
    private val play: PlayBilling,
    private val entitlements: EntitlementReader,
    private val verifier: PurchaseVerifier,
    private val uid: () -> String?,
    private val scope: CoroutineScope,
) {
    private val _entitlement = MutableStateFlow<Entitlement?>(null)
    /** The server's entitlement for the signed-in account, as last read or returned by verifyPlayPurchase. */
    val entitlement: StateFlow<Entitlement?> = _entitlement

    private val _offers = MutableStateFlow<List<Offer>>(emptyList())
    val offers: StateFlow<List<Offer>> = _offers

    private val _purchase = MutableStateFlow<PurchaseState>(PurchaseState.Idle)
    val purchase: StateFlow<PurchaseState> = _purchase

    /** The signed-in account as Play and the cache know it: the SHA-256 hex of the uid. Null when signed out. */
    fun account(): String? = uid()?.takeIf { it.isNotBlank() }?.let(::obfuscatedAccountId)

    /** Paid means the server says active. Nothing else sets it. */
    val isPaid: Boolean get() = _entitlement.value?.active == true

    private var listening: Job? = null

    /** Starts handling purchase-sheet results. Call once; does nothing when billing is disabled. */
    fun start() {
        if (!enabled || listening != null) return
        listening = scope.launch { play.updates.collect { handle(it) } }
    }

    /** Re-reads /entitlements/$uid from the server. Null when signed out or there is none. */
    suspend fun refreshEntitlement(): Result<Entitlement?> {
        val u = uid()?.takeIf { it.isNotBlank() } ?: return Result.success(null).also { _entitlement.value = null }
        val r = runCatching { entitlements.read(u) }
        r.onSuccess { _entitlement.value = it }
        return r
    }

    /** lockin_pro's offers from Play (empty when disabled or Play is unavailable). */
    suspend fun refreshOffers(): List<Offer> {
        if (!enabled || !play.connect()) return emptyList()
        return play.offers().also { _offers.value = it }
    }

    /** The offer [buy] would launch for [plan], given the server's trialUsed. */
    fun offerFor(plan: Plan): Offer? =
        OfferChoice.choose(_offers.value, plan, _entitlement.value?.trialUsed == true)

    suspend fun buy(plan: Plan, host: BillingHost): BuyResult {
        val u = uid()
        // The gate decides on a fresh server read, never on a cached flow value.
        val read = if (enabled && !u.isNullOrBlank()) refreshEntitlement() else Result.success(null)
        val gate = Gate.of(enabled, u, read)
        if (gate != Gate.Allowed) return BuyResult.Blocked(gate)
        if (!play.connect()) return BuyResult.PlayUnavailable
        val offers = play.offers().also { _offers.value = it }
        val offer = OfferChoice.choose(offers, plan, read.getOrNull()?.trialUsed == true) ?: return BuyResult.NoOffer
        val code = play.launch(host, offer, obfuscatedAccountId(u!!))
        return if (code == 0) BuyResult.Launched(offer) else BuyResult.LaunchFailed(code)
    }

    /**
     * At start-up: sends any purchase Play still has for this account to the server (a purchase whose verify
     * never ran, e.g. the app was killed mid-purchase). Purchases made for another Lock-In account on the same
     * Google account are skipped: the server would refuse them anyway.
     */
    suspend fun restore() {
        if (!enabled || uid() == null || !play.connect()) return
        handle(play.purchases())
    }

    private suspend fun handle(purchases: List<PlayPurchase>) {
        val u = uid() ?: return
        val mine = purchases.filter {
            BillingIds.PRODUCT in it.products && it.obfuscatedAccountId == obfuscatedAccountId(u)
        }
        if (mine.isEmpty()) return
        for (p in mine) {
            if (!p.purchased) { _purchase.value = PurchaseState.Pending; continue }
            _purchase.value = PurchaseState.Verifying
            _purchase.value = when (val r = verifier.verify(p.token, BillingIds.PRODUCT, DisplayPrice.of(_offers.value))) {
                is VerifyOutcome.Verified -> {
                    _entitlement.value = r.entitlement
                    if (r.entitlement?.active == true) PurchaseState.Verified else PurchaseState.Pending
                }
                is VerifyOutcome.AlreadyActive -> {
                    refreshEntitlement()
                    PurchaseState.AlreadyActive(r.source)
                }
                is VerifyOutcome.Failed -> PurchaseState.Failed(r.reason)
            }
        }
    }
}
