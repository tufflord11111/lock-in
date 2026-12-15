package com.lockin.android.billing

// The server's billing switch and the last entitlement it sent, as this phone remembers them. Pure: no Android here.
// Same rules as the desktop app (apps/web/src/billing/entitlement.ts: parsePaywallEnabled, startGate, trialUsedFor).

/** /config/paywall/enabled. */
object PaywallSwitch {
    /** Only a literal true turns the paywall on: a missing node, a string "true", 1, null are all off. */
    fun parse(value: Any?): Boolean = value == true

    /**
     * Is billing on? Only when this build allows it ([build], BuildConfig.BILLING_ENABLED) and the server says so.
     * [live] is this run's read of the switch (null: no answer yet, failure: couldn't read); without an answer, what
     * the server last said on this phone ([cached]); never heard at all: off.
     */
    fun on(build: Boolean, live: Result<Boolean>?, cached: Boolean?): Boolean =
        build && (live?.getOrNull() ?: cached ?: false)
}

/**
 * The entitlement read got no answer: no network, the database said it's offline, or it timed out. Unlike any other
 * failure (the server refused, the answer was unusable), the last entitlement the server sent may stand in for it.
 */
class EntitlementOffline(message: String = "no answer from the server") : Exception(message)

/** True when [read] failed for want of an answer (see [EntitlementOffline]). */
fun Result<*>.isOffline(): Boolean = exceptionOrNull() is EntitlementOffline

/**
 * The last entitlement the server sent for one account, as kept on the phone. [account] is the SHA-256 hex of the
 * uid (obfuscatedAccountId), so a cache never speaks for another account. [entitlement] null: the server said
 * there is none. Holds only what /entitlements/$uid holds: no token, no purchase, nothing secret.
 */
data class CachedEntitlement(val account: String, val entitlement: Entitlement?) {
    fun encode(): String {
        val e = entitlement ?: return "v1|$account|none"
        return listOf(
            "v1", account, "e",
            if (e.active) "1" else "0",
            e.source.orEmpty(), e.status.orEmpty(), e.plan.orEmpty(),
            if (e.trialUsed) "1" else "0",
            e.currentPeriodEnd?.toString().orEmpty(),
            e.trialEndsAt?.toString().orEmpty(),
        ).joinToString("|")
    }

    companion object {
        /** Null for anything this version didn't write. */
        fun decode(s: String?): CachedEntitlement? {
            val f = s?.split("|") ?: return null
            if (f.size < 3 || f[0] != "v1" || f[1].isEmpty()) return null
            if (f[2] == "none" && f.size == 3) return CachedEntitlement(f[1], null)
            if (f[2] != "e" || f.size != 10) return null
            if (f[3] != "0" && f[3] != "1") return null
            return CachedEntitlement(
                f[1],
                Entitlement(
                    active = f[3] == "1",
                    source = f[4].ifEmpty { null },
                    status = f[5].ifEmpty { null },
                    plan = f[6].ifEmpty { null },
                    trialUsed = f[7] == "1",
                    currentPeriodEnd = f[8].toLongOrNull(),
                    trialEndsAt = f[9].toLongOrNull(),
                ),
            )
        }

        /** The cache, if it is [account]'s (null when signed out or another account's). */
        fun forAccount(c: CachedEntitlement?, account: String?): CachedEntitlement? =
            c?.takeIf { account != null && it.account == account }
    }
}
