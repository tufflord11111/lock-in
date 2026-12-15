package com.lockin.android.cloud

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.datastore.preferences.core.edit
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.MutableData
import com.google.firebase.database.ServerValue
import com.google.firebase.database.Transaction
import com.google.firebase.database.ValueEventListener
import com.google.firebase.messaging.FirebaseMessaging
import com.lockin.android.Keys
import com.lockin.android.Session
import com.lockin.android.TAG
import com.lockin.android.deviceId
import com.lockin.android.store
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * One session across the account's devices, the Android side (DESIGN a). The decisions are [SharedSession]'s; this
 * reads and writes Firebase and hands the results to [Session].
 *
 * Laptop → phone: an RTDB listener on sessionState while this process lives (the app, the session watcher or the
 * limits watcher), and an FCM data message (LockInMessaging) when it doesn't. Either only says "look": the phone
 * reads sessionState and reconciles. A push that never came is caught up on the next app open, watcher tick, alarm
 * or boot. Phone → laptop: [startShared], [flushFuses] and the ends in [flushEnd]; nothing else is written.
 */
object SessionSync {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Mutex()
    private val watchLock = Mutex()

    private const val GET_TIMEOUT_MS = 8_000L
    /** A push's read: short, so the expedited job takes over while Android still allows it. */
    private const val PUSH_TIMEOUT_MS = 6_000L
    /** A watcher tick reads the server at most this often; the listener covers the time between. */
    private const val TICK_GET_MS = 5 * 60_000L
    private const val REGISTER_MIN_MS = 60_000L
    private const val END_WAIT_MAX_MS = 10 * 60_000L
    /** Store changes nudge [flushPending]; this keeps that from reading the server on every heartbeat. */
    private const val FLUSH_MIN_MS = 30_000L
    /** Bailed-out history from this far back is enough to answer "today" in any time zone. */
    private const val HISTORY_BACK_MS = 36 * 3_600_000L

    @Volatile private var app: Context? = null
    @Volatile private var node: Any? = null
    @Volatile private var nodeKnown = false
    @Volatile private var history: Any? = null
    @Volatile private var lastGet = 0L
    @Volatile private var token: String? = null
    @Volatile private var row: Any? = null
    @Volatile private var rowKnown = false
    @Volatile private var lastRegister = -REGISTER_MIN_MS
    private val registering = AtomicBoolean(false)
    private val ending = AtomicBoolean(false)
    private val fusing = AtomicBoolean(false)
    @Volatile private var lastFlush = -FLUSH_MIN_MS
    private val endWaiting = AtomicBoolean(false)
    private var watching: List<Pair<com.google.firebase.database.DatabaseReference, ValueEventListener>> = emptyList()

    // Writes the rules refused, per process start (UploadBackoff).
    private val PROCESS = System.nanoTime()
    @Volatile private var refused: Map<String, Long> = emptyMap()

    @Synchronized
    private fun failed(key: String, e: Throwable?) {
        val f = UploadBackoff.classify(e?.message)
        refused = UploadBackoff.after(key, f, refused, PROCESS)
        Log.w(TAG, "$key failed ($f): ${e?.message}")
    }

    private fun mayTry(key: String) = UploadBackoff.shouldTry(key, refused, PROCESS)

    suspend fun deviceId(context: Context): String {
        context.store.data.first()[Keys.DEVICE_ID]?.let { return it }
        var id = ""
        context.store.edit { id = it.deviceId() }
        return id
    }

    // ── Listening ─────────────────────────────────────────────────────────────

    /** The account changed (or the app started): listen to its sessionState and to this phone's devices row. */
    fun watch(context: Context, uid: String?) {
        val ctx = context.applicationContext
        app = ctx
        scope.launch {
            watchLock.withLock {
                for ((ref, l) in watching) ref.removeEventListener(l)
                watching = emptyList()
                node = null
                nodeKnown = false
                history = null
                row = null
                rowKnown = false
                if (uid == null) return@withLock
                val me = deviceId(ctx)
                val s = Cloud.db.getReference(SessionWrites.sessionState(uid))
                val sl = listener("sessionState") { snap ->
                    node = snap.value
                    nodeKnown = true
                    scope.launch { reconcile(ctx, snap.value, "listener") }
                }
                val d = Cloud.db.getReference(SessionWrites.device(uid, me))
                val dl = listener("device row") { snap ->
                    row = snap.value
                    rowKnown = true
                    // Gone (1.3.1's daily reset deletes every row) or stale: write it again.
                    scope.launch { registerIfNeeded(ctx, "row changed") }
                }
                s.addValueEventListener(sl)
                d.addValueEventListener(dl)
                watching = listOf(s to sl, d to dl)
            }
        }
    }

    private fun listener(what: String, on: (DataSnapshot) -> Unit) = object : ValueEventListener {
        override fun onDataChange(snapshot: DataSnapshot) = on(snapshot)
        override fun onCancelled(error: DatabaseError) {
            Log.w(TAG, "$what listener cancelled: ${error.message}")
        }
    }

    /**
     * An FCM "look at sessionState" (LockInMessaging). If the one-shot read doesn't answer in time (a slow network
     * just out of Doze), the reconcile goes to a WorkManager job that waits for the network (SessionWakeWork).
     */
    fun onPush(context: Context) {
        val ctx = context.applicationContext
        scope.launch {
            val answered = catchUp(ctx, "push", PUSH_TIMEOUT_MS)
            if (WakeWork.afterPush(answered)) com.lockin.android.SessionWakeWorker.enqueue(ctx)
        }
    }

    /** A new FCM token: into this phone's devices row. */
    fun onToken(context: Context, newToken: String) {
        scope.launch { registerIfNeeded(context.applicationContext, "new token", newToken) }
    }

    /** The app came to the front: catch up on anything a push missed. */
    fun onAppOpen(context: Context) {
        scope.launch { catchUp(context.applicationContext, "app open") }
    }

    /**
     * A watcher heartbeat or an alarm. Cheap: reconciles with what the listener last heard, and reads the server
     * only every [TICK_GET_MS].
     */
    fun tick(context: Context) {
        if (Cloud.user.value == null) return
        val ctx = context.applicationContext
        scope.launch {
            if (SystemClock.elapsedRealtime() - lastGet >= TICK_GET_MS) {
                catchUp(ctx, "tick")
            } else {
                if (nodeKnown) reconcile(ctx, node, "tick")
                flushPending(ctx)
            }
        }
    }

    /**
     * Read sessionState from the server (with a timeout) and reconcile; refresh "bailed out today", the devices
     * row and any end still to write. [timeoutMs] is shorter where Android gives little time (boot).
     */
    suspend fun catchUp(context: Context, trigger: String, timeoutMs: Long = GET_TIMEOUT_MS): Boolean {
        val ctx = context.applicationContext
        app = ctx
        Cloud.start(ctx)
        // Signed out, or no answer about the account yet: nothing to catch up on, which counts as answered.
        if (!Cloud.awaitReady(3_000)) return false
        val uid = Cloud.user.value?.uid ?: return true
        lastGet = SystemClock.elapsedRealtime()
        val snap = withTimeoutOrNull(timeoutMs) {
            runCatching { Cloud.db.getReference(SessionWrites.sessionState(uid)).get().await() }
                .onFailure { Log.i(TAG, "$trigger: sessionState read failed: ${it.message}") }
                .getOrNull()
        }
        if (snap != null) {
            node = snap.value
            nodeKnown = true
            reconcile(ctx, snap.value, trigger)
        } else if (nodeKnown) {
            reconcile(ctx, node, "$trigger (last heard)")
        }
        refreshHistory(uid, timeoutMs)
        registerIfNeeded(ctx, trigger)
        flushPending(ctx, force = true)
        return snap != null
    }

    /** Follow, light the fuse or stand down, as [SharedSession.decide] says. One at a time. */
    suspend fun reconcile(context: Context, value: Any?, trigger: String) = lock.withLock {
        if (Cloud.user.value == null) return@withLock
        // Without the server's clock, "is it still running" would be this phone's guess.
        if (!Cloud.offsetKnown()) return@withLock
        val me = deviceId(context)
        val serverNow = Cloud.serverNow()
        val here = Session.here(context)
        when (val step = SharedSession.decide(value, serverNow, me, here, Session.sharedDone(context))) {
            SharedSession.Step.Stay -> Unit
            is SharedSession.Step.Follow -> {
                // Only on what the server just said, never on a cached copy from before a disconnect.
                if (!Cloud.isConnected()) {
                    Log.i(TAG, "$trigger: ${step.key} not followed while offline")
                    return@withLock
                }
                // Laptop sync is Pro: the free version runs its own sessions only.
                if (com.lockin.android.billing.Billing.free(context)) {
                    Log.i(TAG, "$trigger: ${step.key} not followed on the free version")
                    return@withLock
                }
                val extra = FollowBlocks.extraApps(step.session.blockedUrls)
                val ok = Session.follow(context, step, extra, SharedSession.canShareFuse(value))
                Log.i(TAG, "$trigger: follow ${step.key} started=$ok")
            }
            is SharedSession.Step.LightFuse -> Session.lightRemoteFuse(context, (here as SharedSession.Here.Running).key!!, step.leftMs)
            SharedSession.Step.StoppedElsewhere -> {
                Log.i(TAG, "$trigger: switched off on the account by another device; blocking here to the end")
                Session.markStoppedElsewhere(context, (here as SharedSession.Here.Running).key!!)
            }
            SharedSession.Step.StandDown -> {
                Log.i(TAG, "$trigger: the fuse burned down elsewhere, standing down")
                Session.remoteBailOut(context, (here as SharedSession.Here.Running).key!!)
            }
        }
    }

    // ── Bailed out today, anywhere ────────────────────────────────────────────

    /** Recent history records of the account's devices (desktop "session-<ms>", phones "android-<ms>"). */
    private suspend fun refreshHistory(uid: String, timeoutMs: Long) {
        val since = System.currentTimeMillis() - HISTORY_BACK_MS
        val ref = Cloud.db.getReference("users/$uid/${SharedHistory.SESSIONS}")
        val merged = mutableMapOf<String, Any?>()
        for (prefix in listOf("session-", "android-")) {
            val snap = withTimeoutOrNull(timeoutMs) {
                runCatching { ref.orderByKey().startAt("$prefix$since").endAt("$prefix~").get().await() }.getOrNull()
            } ?: return
            (snap.value as? Map<*, *>)?.forEach { (k, v) -> merged[k.toString()] = v }
        }
        history = merged
    }

    /** Has the account bailed out today on another device, as far as the server last said? */
    fun serverUsedToday(zone: ZoneId): Boolean {
        if (Cloud.user.value == null) return false
        val today = LocalDate.now(zone).toString()
        return SharedSession.bailedOutToday(node, history, today) { SharedSession.dayOf(it, zone) }
    }

    // ── Writing ───────────────────────────────────────────────────────────────

    private sealed interface Tx {
        data class Write(val value: Map<String, Any?>) : Tx
        data object Abort : Tx
        /** Commit the value as it is: Firebase compares with the server and calls again with the real one. */
        data object AsIs : Tx
    }

    private suspend fun transact(path: String, update: (Any?) -> Tx): Pair<Boolean, Any?> = suspendCancellableCoroutine { cont ->
        Cloud.db.getReference(path).runTransaction(object : Transaction.Handler {
            override fun doTransaction(currentData: MutableData): Transaction.Result =
                when (val t = runCatching { update(currentData.value) }.getOrElse { Tx.Abort }) {
                    is Tx.Write -> {
                        currentData.value = t.value
                        Transaction.success(currentData)
                    }
                    Tx.AsIs -> Transaction.success(currentData)
                    Tx.Abort -> Transaction.abort()
                }

            override fun onComplete(error: DatabaseError?, committed: Boolean, currentData: DataSnapshot?) {
                if (!cont.isActive) return
                if (error != null) cont.resumeWithException(error.toException()) else cont.resume(committed to currentData?.value)
            }
        })
    }

    /**
     * Phone → laptop: a start here goes to the account as a transaction (desktop startTransactionUpdate). Another
     * device's session already running: this phone joins it instead. Only after the commit, config/focusActive = true.
     * Offline, the transaction waits for the connection while the session runs here; a commit that would arrive
     * after its end is never written.
     */
    fun startShared(context: Context, proposed: Map<String, Any>) {
        val ctx = context.applicationContext
        val id = proposed["id"] as String
        val end = proposed["endTime"] as Long
        scope.launch {
            val uid = Cloud.user.value?.uid
            if (uid == null || !mayTry("start|$uid")) {
                Session.settleStart(ctx, id, shared = false)
                return@launch
            }
            val path = SessionWrites.sessionState(uid)
            SessionWrites.guardStart(uid, path, proposed)
            try {
                var outcome: SharedSession.StartOutcome = SharedSession.StartOutcome.Retry
                var value: Any? = null
                for (attempt in 0..1) {
                    val (committed, v) = transact(path) { cur ->
                        SharedSession.startUpdate(cur, proposed, Cloud.serverNow())?.let { Tx.Write(it) } ?: Tx.Abort
                    }
                    value = v
                    outcome = SharedSession.startOutcome(committed, v, Cloud.serverNow(), end)
                    if (outcome != SharedSession.StartOutcome.Retry) break
                }
                Log.i(TAG, "shared start $id: $outcome")
                when (val o = outcome) {
                    SharedSession.StartOutcome.Started -> {
                        if (end > Cloud.serverNow()) {
                            val focus = SessionWrites.focusActive(uid)
                            SessionWrites.guardFocus(uid, focus, true)
                            runCatching { Cloud.db.getReference(focus).setValue(true).await() }
                                .onFailure { failed("focus|$uid", it) }
                        }
                    }
                    is SharedSession.StartOutcome.Join ->
                        Session.join(ctx, id, o.session, SharedSession.canShareFuse(value), Cloud.serverNow())
                    else -> Session.settleStart(ctx, id, shared = false)
                }
            } catch (e: Exception) {
                failed("start|$uid", e)
                // Refused: it stays on this phone. A network failure leaves it as it is.
                if (UploadBackoff.classify(e.message) == UploadBackoff.Failure.REFUSED) Session.settleStart(ctx, id, shared = false)
            }
        }
    }

    /** Every shared-session write still owed: bail-out fuses first (a fuse's end depends on it), then ends. */
    suspend fun flushPending(context: Context, force: Boolean = false) {
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastFlush < FLUSH_MIN_MS) return
        lastFlush = now
        flushFuses(context)
        flushEnd(context)
    }

    /**
     * The phone's bail-outs on shared sessions (Keys.PENDING_FUSES, kept on disk from the moment of the hold):
     * {bailoutEnd: server now + 5 min, bailoutBy: this phone} on that session, nothing else. A transaction, so it
     * lands only on that session id, only while it still runs and only if no fuse is lit; otherwise it's dropped.
     * A network failure keeps it for the next chance.
     */
    suspend fun flushFuses(context: Context) {
        if (!fusing.compareAndSet(false, true)) return
        try {
            val keys = context.store.data.first()[Keys.PENDING_FUSES] ?: return
            val uid = Cloud.user.value?.uid ?: return
            if (!Cloud.offsetKnown()) return
            val me = deviceId(context)
            val path = SessionWrites.sessionState(uid)
            for (key in keys) {
                if (!mayTry("fuse|$key")) continue
                try {
                    val (committed, v) = transact(path) { cur ->
                        if (cur == null) return@transact Tx.AsIs
                        val next = SharedSession.fuseUpdate(cur, key, me, Cloud.serverNow()) ?: return@transact Tx.Abort
                        SessionWrites.guardFuse(uid, path, cur as Map<*, *>, next)
                        Tx.Write(next)
                    }
                    val r = SharedSession.fuseSettled(committed, v, key, me)
                    Log.i(TAG, "shared fuse on $key: committed=$committed $r")
                    if (!r.shared && SharedSession.fuseTooLate(v, key, Cloud.serverNow())) Session.putOutFuse(context, key)
                    else Session.settleFuse(context, key, shared = r.shared, byMe = r.byMe)
                    Session.clearPendingFuse(context, key)
                } catch (e: Exception) {
                    failed("fuse|$key", e)
                    if (UploadBackoff.classify(e.message) == UploadBackoff.Failure.REFUSED) {
                        Session.settleFuse(context, key, shared = false, byMe = false)
                        Session.clearPendingFuse(context, key)
                    }
                }
            }
        } finally {
            fusing.set(false)
        }
    }

    /**
     * The ends this phone owes (Keys.PENDING_ENDS), each written once [SharedSession.endDecision] allows it: at or
     * after endTime, or after its own fuse, and only while sessionState still holds that session. isActive false,
     * the reason and the time, and config/focusActive false, in one update. Never early.
     */
    suspend fun flushEnd(context: Context) {
        if (!ending.compareAndSet(false, true)) return
        try {
            val all = context.store.data.first()[Keys.PENDING_ENDS] ?: return
            if (all.isEmpty()) return
            val uid = Cloud.user.value?.uid ?: return
            if (!Cloud.isConnected() || !Cloud.offsetKnown()) return
            val me = deviceId(context)
            val snap = withTimeoutOrNull(GET_TIMEOUT_MS) {
                runCatching { Cloud.db.getReference(SessionWrites.sessionState(uid)).get().await() }.getOrNull()
            } ?: return
            val serverNow = Cloud.serverNow()
            for (encoded in all) {
                val pending = SharedSession.PendingEnd.decode(encoded)
                if (pending == null) {
                    Session.clearPendingEnd(context, encoded)
                    continue
                }
                if (!mayTry("end|${pending.key}")) continue
                when (val d = SharedSession.endDecision(snap.value, pending, me, serverNow)) {
                    SharedSession.EndDecision.Drop -> Session.clearPendingEnd(context, encoded)
                    is SharedSession.EndDecision.Wait -> if (endWaiting.compareAndSet(false, true)) {
                        scope.launch {
                            delay((d.ms + 2_000).coerceAtMost(END_WAIT_MAX_MS))
                            endWaiting.set(false)
                            flushEnd(context)
                        }
                    }
                    is SharedSession.EndDecision.Write -> {
                        val updates = SessionWrites.end(uid, d.reason, serverNow)
                        try {
                            Cloud.db.reference.updateChildren(updates).await()
                            Log.i(TAG, "shared end written for ${pending.key}: ${d.reason}")
                            Session.clearPendingEnd(context, encoded)
                        } catch (e: Exception) {
                            failed("end|${pending.key}", e)
                        }
                    }
                }
            }
        } finally {
            ending.set(false)
        }
    }

    /**
     * This phone's devices/{id} row, written when it's missing or stale ([Devices.needsRegister]): the Cloud Function
     * finds the phone's FCM token there. Desktop 1.3.1 deletes every row daily; the listener in [watch] brings it back.
     */
    suspend fun registerIfNeeded(context: Context, trigger: String, newToken: String? = null) {
        if (newToken != null) token = newToken
        if (!registering.compareAndSet(false, true)) return
        try {
            val uid = Cloud.user.value?.uid ?: return
            val me = deviceId(context)
            val tok = token ?: withTimeoutOrNull(5_000) {
                runCatching { FirebaseMessaging.getInstance().token.await() }.getOrNull()
            }?.also { token = it } ?: return
            val path = SessionWrites.device(uid, me)
            val current = if (rowKnown) row else withTimeoutOrNull(GET_TIMEOUT_MS) {
                runCatching { Cloud.db.getReference(path).get().await().value }.getOrNull()
            }
            if (!Devices.needsRegister(current, tok)) return
            val now = SystemClock.elapsedRealtime()
            if (newToken == null && now - lastRegister < REGISTER_MIN_MS) return
            if (!mayTry("device|$uid")) return
            lastRegister = now
            val record = Devices.record(Devices.name(Build.MODEL), tok, ServerValue.TIMESTAMP)
            SessionWrites.guardDevice(uid, me, path, record)
            // Not awaited: offline it waits in the queue, and this must not hold up the catch-up. An update, not a set:
            // the heartbeat's lastSeen and kind on the same row stay.
            Cloud.db.getReference(path).updateChildren(record)
                .addOnSuccessListener { Log.i(TAG, "device row written ($trigger)") }
                .addOnFailureListener { failed("device|$uid", it) }
        } finally {
            registering.set(false)
        }
    }
}
