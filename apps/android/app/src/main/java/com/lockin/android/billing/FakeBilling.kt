package com.lockin.android.billing

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow

/**
 * Debug only: Play and the server in memory, so every billing screen can be shown on an emulator with no Play
 * account (Settings → Developer → Fake billing). Prices are Play-shaped [Price]s, as ProductDetails would give them.
 * A purchase here verifies at once and starts the free week (either plan, trial unused) or the plan.
 */
class FakeBilling(val scenario: Scenario, private val now: () -> Long = System::currentTimeMillis) :
    PlayBilling, EntitlementReader, PurchaseVerifier, SwitchReader {

    enum class Scenario(val label: String) {
        New("new: trial available"),
        TrialUsed("trial used: no trial"),
        TrialDay5("in the free week, day 5"),
        Expired("trial ended"),
        Active("subscribed yearly"),
        ReadFails("server unreachable"),
        Offline("offline: no answer"),
        SwitchOff("server switch off"),
    }

    companion object {
        const val UID = "fake-uid"
        private const val DAY = 24 * 60 * 60_000L
        val YEARLY = Price(44_980_000, "SGD", "S$44.98")
        val MONTHLY = Price(7_980_000, "SGD", "S$7.98")
    }

    @Volatile var entitlement: Entitlement? = initial()
        private set

    private fun initial(): Entitlement? {
        val t = now()
        return when (scenario) {
            Scenario.New, Scenario.ReadFails, Scenario.Offline, Scenario.SwitchOff -> null
            Scenario.TrialUsed -> Entitlement(false, "play", "expired", "monthly", trialUsed = true, currentPeriodEnd = t - 30 * DAY)
            Scenario.TrialDay5 -> Entitlement(true, "play", "trial", "yearly", trialUsed = true, currentPeriodEnd = t + 2 * DAY, trialEndsAt = t + 2 * DAY)
            Scenario.Expired -> Entitlement(false, "play", "expired", "yearly", trialUsed = true, currentPeriodEnd = t - DAY)
            Scenario.Active -> Entitlement(true, "play", "active", "yearly", trialUsed = true, currentPeriodEnd = t + 200 * DAY)
        }
    }

    private val _updates = MutableSharedFlow<List<PlayPurchase>>(extraBufferCapacity = 4)
    override val updates: Flow<List<PlayPurchase>> = _updates
    private var bought: Offer? = null

    override suspend fun connect() = true

    override suspend fun offers() = listOf(
        Offer(BillingIds.YEARLY, null, "fake-yearly", YEARLY),
        Offer(BillingIds.YEARLY, BillingIds.TRIAL_OFFER, "fake-yearly-trial", YEARLY, trialDays = 7),
        Offer(BillingIds.MONTHLY, null, "fake-monthly", MONTHLY),
        Offer(BillingIds.MONTHLY, BillingIds.TRIAL_OFFER, "fake-monthly-trial", MONTHLY, trialDays = 7),
    )

    override fun launch(host: BillingHost, offer: Offer, obfuscatedAccountId: String): Int {
        bought = offer
        _updates.tryEmit(listOf(PlayPurchase("fake-token", listOf(BillingIds.PRODUCT), true, obfuscatedAccountId)))
        return 0
    }

    override suspend fun purchases(): List<PlayPurchase> =
        if (entitlement?.active == true) listOf(PlayPurchase("fake-token", listOf(BillingIds.PRODUCT), true, obfuscatedAccountId(UID))) else emptyList()

    override suspend fun read(uid: String): Entitlement? {
        if (scenario == Scenario.ReadFails) throw IllegalStateException("fake: unreachable")
        if (scenario == Scenario.Offline) throw EntitlementOffline("fake: offline")
        return entitlement
    }

    /** /config/paywall/enabled: on, except in [Scenario.SwitchOff]; offline, no answer. */
    override suspend fun read(): Boolean {
        if (scenario == Scenario.Offline) throw EntitlementOffline("fake: offline")
        return scenario != Scenario.SwitchOff
    }

    override suspend fun verify(purchaseToken: String, productId: String, displayPrice: String?): VerifyOutcome {
        val o = bought ?: return entitlement.let { if (it?.active == true) VerifyOutcome.AlreadyActive("play") else VerifyOutcome.Failed("nothing bought") }
        val t = now()
        val trial = o.offerId == BillingIds.TRIAL_OFFER
        val e = Entitlement(
            active = true, source = "play", status = if (trial) "trial" else "active", plan = o.basePlanId,
            trialUsed = trial || entitlement?.trialUsed == true,
            currentPeriodEnd = t + if (trial) 7 * DAY else if (o.basePlanId == BillingIds.YEARLY) 365 * DAY else 30 * DAY,
            trialEndsAt = if (trial) t + 7 * DAY else null,
        )
        entitlement = e
        return VerifyOutcome.Verified(e)
    }
}
