package com.lockin.android.billing

import android.app.Activity
import android.content.Context
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import com.android.billingclient.api.queryProductDetails
import com.android.billingclient.api.queryPurchasesAsync
import com.google.firebase.functions.FirebaseFunctions
import com.google.firebase.functions.FirebaseFunctionsException
import com.lockin.android.BuildConfig
import com.lockin.android.cloud.Cloud
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.tasks.await
import kotlin.coroutines.resume

/** The Activity Play's purchase sheet opens over. */
class ActivityHost(val activity: Activity) : BillingHost

/** Play Billing Library 8 behind [PlayBilling]. Only lockin_pro, only subscriptions. */
class GooglePlayBilling(context: Context) : PlayBilling {
    private val _updates = MutableSharedFlow<List<PlayPurchase>>(extraBufferCapacity = 8)
    override val updates: Flow<List<PlayPurchase>> = _updates

    private val client: BillingClient = BillingClient.newBuilder(context.applicationContext)
        .setListener { result, purchases ->
            if (result.responseCode == BillingClient.BillingResponseCode.OK && purchases != null) {
                _updates.tryEmit(purchases.map(::toPlayPurchase))
            }
        }
        // Required by the library; subscriptions themselves can't be pending, but their first payment can be.
        .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
        .enableAutoServiceReconnection()
        .build()

    @Volatile private var details: ProductDetails? = null

    override suspend fun connect(): Boolean {
        if (client.isReady) return true
        return suspendCancellableCoroutine { cont ->
            client.startConnection(object : BillingClientStateListener {
                override fun onBillingSetupFinished(result: BillingResult) {
                    if (cont.isActive) cont.resume(result.responseCode == BillingClient.BillingResponseCode.OK)
                }
                override fun onBillingServiceDisconnected() {
                    if (cont.isActive) cont.resume(false)
                }
            })
        }
    }

    override suspend fun offers(): List<Offer> {
        val params = QueryProductDetailsParams.newBuilder().setProductList(listOf(
            QueryProductDetailsParams.Product.newBuilder()
                .setProductId(BillingIds.PRODUCT).setProductType(BillingClient.ProductType.SUBS).build(),
        )).build()
        val r = client.queryProductDetails(params)
        if (r.billingResult.responseCode != BillingClient.BillingResponseCode.OK) return emptyList()
        val d = r.productDetailsList?.firstOrNull { it.productId == BillingIds.PRODUCT } ?: return emptyList()
        details = d
        return d.subscriptionOfferDetails.orEmpty().map { o ->
            val phases = o.pricingPhases.pricingPhaseList
            // The price it renews at is the recurring (paid) phase; a free first phase is the trial.
            val free = phases.firstOrNull { it.priceAmountMicros == 0L }
            Offer(
                o.basePlanId, o.offerId, o.offerToken,
                price = DisplayPrice.recurring(phases.map { PricingPhase(it.priceAmountMicros, it.priceCurrencyCode, it.formattedPrice) }),
                trialDays = free?.let { PlayPeriod.days(it.billingPeriod) } ?: 0,
            )
        }
    }

    override fun launch(host: BillingHost, offer: Offer, obfuscatedAccountId: String): Int {
        val d = details ?: return BillingClient.BillingResponseCode.ITEM_UNAVAILABLE
        val activity = (host as? ActivityHost)?.activity ?: return BillingClient.BillingResponseCode.DEVELOPER_ERROR
        val params = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(listOf(
                BillingFlowParams.ProductDetailsParams.newBuilder()
                    .setProductDetails(d).setOfferToken(offer.offerToken).build(),
            ))
            .setObfuscatedAccountId(obfuscatedAccountId)
            .build()
        return client.launchBillingFlow(activity, params).responseCode
    }

    override suspend fun purchases(): List<PlayPurchase> {
        val r = client.queryPurchasesAsync(
            QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.SUBS).build(),
        )
        if (r.billingResult.responseCode != BillingClient.BillingResponseCode.OK) return emptyList()
        return r.purchasesList.map(::toPlayPurchase)
    }

    private fun toPlayPurchase(p: Purchase) = PlayPurchase(
        token = p.purchaseToken,
        products = p.products,
        purchased = p.purchaseState == Purchase.PurchaseState.PURCHASED,
        obfuscatedAccountId = p.accountIdentifiers?.obfuscatedAccountId,
    )
}

/** /entitlements/$uid, read from the server. "Client is offline" becomes [EntitlementOffline]. */
object FirebaseEntitlementReader : EntitlementReader {
    override suspend fun read(uid: String): Entitlement? =
        Entitlement.from(offlineAware { Cloud.db.getReference("entitlements/$uid").get().await().value })
}

/** /config/paywall/enabled (public read, no client write): only a literal true is on. */
object FirebaseSwitchReader : SwitchReader {
    override suspend fun read(): Boolean =
        PaywallSwitch.parse(offlineAware { Cloud.db.getReference("config/paywall/enabled").get().await().value })
}

/** The database's own "offline" failure (get() with no connection and nothing cached) is no answer, not a refusal. */
private suspend fun <T> offlineAware(block: suspend () -> T): T = try {
    block()
} catch (e: com.google.firebase.database.DatabaseException) {
    if (e.message?.contains("offline", ignoreCase = true) == true) throw EntitlementOffline(e.message ?: "offline") else throw e
}

/** verifyPlayPurchase in asia-southeast1, the Functions' region. */
object CallableVerifier : PurchaseVerifier {
    /** The callable's data: displayPrice only when there is one. */
    fun payload(purchaseToken: String, productId: String, displayPrice: String?): Map<String, String> = buildMap {
        put("purchaseToken", purchaseToken)
        put("productId", productId)
        if (displayPrice != null) put("displayPrice", displayPrice)
    }

    override suspend fun verify(purchaseToken: String, productId: String, displayPrice: String?): VerifyOutcome = try {
        val data = FirebaseFunctions.getInstance("asia-southeast1")
            .getHttpsCallable("verifyPlayPurchase")
            .call(payload(purchaseToken, productId, displayPrice))
            .await().getData() as? Map<*, *>
        when {
            data == null -> VerifyOutcome.Failed("empty response")
            data["alreadyActive"] == true -> VerifyOutcome.AlreadyActive(data["source"] as? String)
            else -> VerifyOutcome.Verified(Entitlement.from(data["entitlement"]))
        }
    } catch (e: FirebaseFunctionsException) {
        VerifyOutcome.Failed(e.code.name)
    } catch (e: Exception) {
        VerifyOutcome.Failed(e.javaClass.simpleName)
    }
}

/** The app's repository: real Play, the real database and callable, the signed-in Firebase user. */
fun billingRepository(context: Context, scope: CoroutineScope) = BillingRepository(
    enabled = BuildConfig.BILLING_ENABLED,
    play = GooglePlayBilling(context),
    entitlements = FirebaseEntitlementReader,
    verifier = CallableVerifier,
    uid = { Cloud.user.value?.uid },
    scope = scope,
)
