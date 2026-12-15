package com.lockin.android.billing

import android.content.Context
import android.util.Log
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import com.lockin.android.Alarms
import com.lockin.android.BuildConfig
import com.lockin.android.cloud.Cloud
import com.lockin.android.data.AppKeys
import com.lockin.android.store
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** /config/paywall/enabled, read from the server. Throws when it can't be read. */
fun interface SwitchReader {
    suspend fun read(): Boolean
}

/**
 * The app's one view of billing: the server's switch, the last read of /entitlements/$uid, the [Access] they give,
 * Play's offers and the purchase in progress. Everything else (the gate, the paywall, the reminder) reads from here.
 *
 * - Billing is on only when the build allows it ([build], BuildConfig.BILLING_ENABLED) and /config/paywall/enabled
 *   is a literal true (PaywallSwitch). Off: [Access.Open], no entitlement read, never touches Play.
 * - The read is the server's; nothing here sets it to paid. The last answer the server gave is kept on the phone
 *   (switch and entitlement, CachedEntitlement), so a paying account offline stays unlocked. A read that fails for
 *   another reason, with nothing known, is [Access.Unknown], which gets the free version (FreeMode).
 * - Debug builds can swap Play and the server for [FakeBilling] (Settings → Developer → Fake billing).
 */
object Billing {
    private const val TAG = "LockIn"
    private const val READ_TIMEOUT_MS = 8_000L
    private const val START_WAIT_MS = 1_500L

    /** BuildConfig.BILLING_ENABLED: the build's own switch, under the server's. Tests set it. */
    @Volatile var build: Boolean = BuildConfig.BILLING_ENABLED
        private set

    /** This run's read of /config/paywall/enabled: null before the first, failure when it couldn't be read. */
    @Volatile private var switchLive: Result<Boolean>? = null
    /** What the server last said about the switch, on this phone (null: never heard). */
    @Volatile private var switchCached: Boolean? = null
    /** The last entitlement the server sent (any account; [cached] gives it only for the signed-in one). */
    @Volatile private var entitlementCache: CachedEntitlement? = null
    @Volatile private var seeded = false

    /** Billing on: the build allows it and the server's switch is a literal true (live, else last heard, else off). */
    val enabled: Boolean get() = PaywallSwitch.on(build, switchLive, switchCached)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _read = MutableStateFlow<Result<Entitlement?>?>(null)
    /** The last read of /entitlements/$uid: null before the first, failure when it couldn't be read. */
    val read: StateFlow<Result<Entitlement?>?> = _read

    /** What the screens need to redraw on: billing on or off, the access, and whether the free week is used. */
    data class State(val on: Boolean, val access: Access, val trialUsed: Boolean)

    private val _state = MutableStateFlow(State(false, Access.Open, true))
    val state: StateFlow<State> = _state

    private val _repo = MutableStateFlow<BillingRepository?>(null)
    /** The repository in use (real or fake); null until [configure]. */
    val repo: StateFlow<BillingRepository?> = _repo

    @Volatile private var switchReader: SwitchReader? = null

    /** The fake in use, if any (debug only). */
    @Volatile var fake: FakeBilling? = null
        private set

    private var configuredFor: String? = null

    /** The last entitlement the server sent for the signed-in account; null when none is kept for it. */
    fun cached(): CachedEntitlement? = CachedEntitlement.forAccount(entitlementCache, _repo.value?.account())

    fun access(): Access = Access.of(enabled, _read.value, cached())

    /** Whether the free week counts as used, for what the paywall promises (PaywallCopy.trialUsed). */
    fun trialUsed(): Boolean = PaywallCopy.trialUsed(_read.value, cached())

    private fun publish() {
        _state.value = State(enabled, access(), trialUsed())
    }

    /**
     * What this phone last heard, from the app's preferences, before any read: the switch and the entitlement. Cheap;
     * only the first call does anything. AppNav calls it with the preferences it already has, so the first screen
     * already knows whether billing is on.
     */
    fun seed(p: Preferences) {
        if (seeded) return
        seeded = true
        switchCached = p[AppKeys.BILLING_SWITCH]
        entitlementCache = CachedEntitlement.decode(p[AppKeys.ENTITLEMENT_CACHE])
        publish()
    }

    /** Picks real or fake billing from the debug prefs. Cheap to call again: only a change rebuilds it. */
    suspend fun configure(context: Context) {
        if (!build) return
        val p = context.store.data.first()
        seed(p)
        val fakeOn = BuildConfig.DEBUG && p[AppKeys.FAKE_BILLING] == true
        val scenario = p[AppKeys.FAKE_BILLING_SCENARIO]?.let { n -> FakeBilling.Scenario.entries.firstOrNull { it.name == n } }
            ?: FakeBilling.Scenario.New
        val key = if (fakeOn) "fake:${scenario.name}" else "real"
        var leftFake = false
        synchronized(this) {
            if (configuredFor == key && _repo.value != null) return
            configuredFor = key
            // What the fake said was kept like a server's answer; off again, it mustn't stand in for the real one.
            leftFake = fake != null && !fakeOn
            if (leftFake) {
                switchLive = null
                switchCached = null
                entitlementCache = null
            }
            val repo = if (fakeOn) {
                val f = FakeBilling(scenario)
                fake = f
                switchReader = f
                BillingRepository(true, f, f, f, { FakeBilling.UID }, scope)
            } else {
                fake = null
                switchReader = FirebaseSwitchReader
                billingRepository(context, scope)
            }
            _read.value = null
            _repo.value = repo
            repo.start()
        }
        if (leftFake) context.store.edit {
            it.remove(AppKeys.BILLING_SWITCH)
            it.remove(AppKeys.ENTITLEMENT_CACHE)
        }
        publish()
    }

    /**
     * Reads the switch and /entitlements/$uid again, from the server, keeps what it answered, and schedules (or
     * cancels) the day-5 reminder to match. Signed out reads as "no entitlement". Switch off: no entitlement read.
     * Never throws.
     */
    suspend fun refresh(context: Context): Result<Entitlement?> {
        if (!build) return Result.success(null)
        configure(context)
        val repo = _repo.value ?: return Result.failure(IllegalStateException("no billing"))
        val offline = fake == null && !Connectivity.online(context)
        if (fake == null && !offline) {
            Cloud.start(context)
            Cloud.awaitReady(3_000)
        }

        // The switch first: only a literal true turns billing on. No answer: the last one heard stands.
        val sw = if (offline) Result.failure(EntitlementOffline("no network"))
        else withTimeoutOrNull(READ_TIMEOUT_MS) { runCatching { switchReader!!.read() } }
            ?: Result.failure(EntitlementOffline("switch read timed out"))
        switchLive = sw
        sw.onSuccess { on ->
            switchCached = on
            runCatching { context.store.edit { it[AppKeys.BILLING_SWITCH] = on } }
        }
        sw.onFailure { Log.w(TAG, "paywall switch read failed: ${it.javaClass.simpleName}") }
        if (!enabled) {
            publish()
            return Result.success(null)
        }

        val r0 = if (offline) Result.failure(EntitlementOffline("no network"))
        else withTimeoutOrNull(READ_TIMEOUT_MS) { repo.refreshEntitlement() }
            ?: Result.failure(EntitlementOffline("entitlement read timed out"))
        // A failure with the network gone is no answer, whatever the database called it.
        val r = if (r0.isFailure && !r0.isOffline() && fake == null && !Connectivity.online(context)) {
            Result.failure(EntitlementOffline("no network"))
        } else r0
        _read.value = r
        r.onFailure { Log.w(TAG, "entitlement read failed: ${it.javaClass.simpleName}") }
        r.onSuccess { e ->
            keep(context, repo, e)
            // Only a successful read moves the reminder; a failed one leaves it as it was.
            remind(context, e)
        }
        publish()
        return r
    }

    /** Schedules (or cancels) the trial reminder to match [e]. */
    private suspend fun remind(context: Context, e: Entitlement?) {
        runCatching {
            val sent = context.store.data.first()[AppKeys.TRIAL_REMINDED]
            Alarms.setTrialReminder(context, TrialReminder.at(e, System.currentTimeMillis(), sent))
        }
    }

    /** Debug only: the fake account starts over as its scenario says, so a fake purchase isn't carried into a new first run. */
    suspend fun restartFake(context: Context) {
        if (fake == null) return
        synchronized(this) { configuredFor = null }
        refresh(context)
    }

    /** Keeps the server's answer for this account (signed out: nothing to keep). */
    private suspend fun keep(context: Context, repo: BillingRepository, e: Entitlement?) {
        val account = repo.account() ?: return
        val c = CachedEntitlement(account, e)
        entitlementCache = c
        runCatching { context.store.edit { it[AppKeys.ENTITLEMENT_CACHE] = c.encode() } }
    }

    /**
     * A purchase changed the server's entitlement: take it as the latest read, and keep it. The reminder is set before
     * the new access is published: that closes the offer, and with it whatever the offer was still doing.
     */
    suspend fun took(context: Context, e: Entitlement?) {
        remind(context, e)
        _read.value = Result.success(e)
        _repo.value?.let { keep(context, it, e) }
        publish()
    }

    /** Everything open? A fresh read when the last one isn't a yes. Running sessions never ask. */
    suspend fun hasPro(context: Context): Boolean {
        if (!build) return true
        if (_read.value == null) configure(context)
        if (AccessRules.pro(access())) return true
        refresh(context)
        return AccessRules.pro(access())
    }

    /**
     * Does a session starting now get the free version's limits? Never holds the start up: a known answer is taken as
     * it is, an unknown one waits [START_WAIT_MS] at most and then counts as free.
     */
    suspend fun free(context: Context): Boolean {
        if (!build) return false
        if (_read.value == null) configure(context)
        if (access() == Access.Unknown) withTimeoutOrNull(START_WAIT_MS) { refresh(context) }
        return !AccessRules.pro(access())
    }

    /** Known to be on the free version, from what's already here (the widget, the recap). Couldn't check: no. */
    suspend fun knownFree(context: Context): Boolean {
        if (!build) return false
        if (_read.value == null) configure(context)
        return access() == Access.NotEntitled
    }

    /**
     * Only tests: forget everything. [enabled] is the build flag with the server's switch reading true (billing on)
     * or the build flag off. [switch] overrides the server's answer; [cache] is what the phone kept.
     */
    fun resetForTest(
        enabled: Boolean,
        read: Result<Entitlement?>? = null,
        switch: Result<Boolean>? = if (enabled) Result.success(true) else null,
        switchCachedValue: Boolean? = null,
        cache: CachedEntitlement? = null,
    ) {
        build = enabled
        synchronized(this) { configuredFor = null; _repo.value = null; fake = null; switchReader = null }
        switchLive = switch
        switchCached = switchCachedValue
        entitlementCache = cache
        seeded = true
        _read.value = read
        publish()
    }
}

/** Whether the phone has a network that reaches the internet (not whether our server answers). */
internal object Connectivity {
    fun online(context: Context): Boolean = runCatching {
        val cm = context.getSystemService(android.net.ConnectivityManager::class.java) ?: return true
        val caps = cm.getNetworkCapabilities(cm.activeNetwork ?: return false) ?: return false
        caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }.getOrDefault(true)
}
