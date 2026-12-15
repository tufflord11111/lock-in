package com.lockin.android.cloud

import android.content.Context
import android.util.Log
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.MutableData
import com.google.firebase.database.ServerValue
import com.google.firebase.database.Transaction
import com.lockin.android.BuildConfig
import com.lockin.android.TAG
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * The phone reporting in ([SessionDevices] has the contract): the heartbeat on this phone's devices row, and the
 * locked-minutes row of each shared session this phone enforces. Online only: offline, nothing is written or queued,
 * so a phone offline throughout has no row and the other devices say "phone only", which is true. Never throws.
 *
 * Behind its own flag, device_report ([on], BuildConfig.DEVICE_REPORT): on in debug and, from 0.6.0 (8), in release,
 * as the live rules (rules-2026-12-15) allow lastSeen, kind and sessionDevices. Off, nothing at all is written, and the
 * watcher keeps no count.
 */
object DeviceReport {
    const val HEARTBEAT_EVERY_MS = 60_000L
    /** Longest a row write is waited for: a connection lost mid-write must not hold anything up. */
    const val WRITE_WAIT_MS = 10_000L

    /** Tests only: forces the flag either way. */
    @Volatile var override: Boolean? = null
    val on: Boolean get() = override ?: BuildConfig.DEVICE_REPORT

    /** Where the writes go. Firebase in the app; a recording fake in tests. */
    interface Backend {
        fun uid(): String?
        fun online(): Boolean
        fun serverNow(): Long?
        suspend fun deviceId(context: Context): String
        fun heartbeat(path: String, fields: Map<String, Any>, onFailure: (String?) -> Unit)
        /** Runs [step] as a transaction on [path] (not applied locally first); true when the server took it. */
        suspend fun transact(path: String, step: (Any?) -> Map<String, Any>): Boolean
    }

    object Firebase : Backend {
        override fun uid() = Cloud.user.value?.uid
        override fun online() = Cloud.online()
        override fun serverNow() = if (Cloud.offsetKnown()) Cloud.serverNow() else null
        override suspend fun deviceId(context: Context) = SessionSync.deviceId(context)
        override fun heartbeat(path: String, fields: Map<String, Any>, onFailure: (String?) -> Unit) {
            Cloud.db.getReference(path).updateChildren(fields).addOnFailureListener { onFailure(it.message) }
        }
        override suspend fun transact(path: String, step: (Any?) -> Map<String, Any>): Boolean =
            suspendCancellableCoroutine { cont ->
                Cloud.db.getReference(path).runTransaction(object : Transaction.Handler {
                    override fun doTransaction(current: MutableData): Transaction.Result {
                        current.value = step(current.value)
                        return Transaction.success(current)
                    }

                    override fun onComplete(error: DatabaseError?, committed: Boolean, snapshot: DataSnapshot?) {
                        if (error != null) Log.w(TAG, "sessionDevices transaction: ${error.message}")
                        if (cont.isActive) cont.resume(committed && error == null)
                    }
                }, false)
            }
    }

    @Volatile var backend: Backend = Firebase

    /** Every 60 s while this process lives and someone is signed in. Started once, with the cloud. */
    internal fun start(app: Context, scope: CoroutineScope) {
        if (!on) return
        scope.launch {
            while (true) {
                touchNow(app, "tick")
                delay(HEARTBEAT_EVERY_MS)
            }
        }
    }

    /** One heartbeat, in the background. */
    fun touch(context: Context, why: String) {
        if (!on) return
        Cloud.scope.launch { touchNow(context, why) }
    }

    /**
     * One heartbeat now: lastSeen (the server's time) and kind "android". Flag off, signed out or offline: nothing.
     * Not awaited: a heartbeat that doesn't land is simply the next one's job. True when one was sent.
     */
    suspend fun touchNow(context: Context, why: String): Boolean {
        if (!on) return false
        val b = backend
        val uid = b.uid() ?: return false
        if (!b.online()) return false
        return runCatching {
            val me = b.deviceId(context)
            val path = SessionDevices.devicePath(uid, me)
            val fields = SessionDevices.heartbeat(ServerValue.TIMESTAMP)
            SessionDevices.guardHeartbeat(uid, me, path, fields)
            b.heartbeat(path, fields) { Log.w(TAG, "heartbeat ($why) not written: $it") }
            true
        }.getOrElse {
            Log.w(TAG, "heartbeat ($why) skipped: ${it.message}")
            false
        }
    }

    /**
     * Writes [t]'s row as a transaction (create once, then grow only: [SessionDevices.merge]). Flag off, signed out,
     * offline, no server clock yet or no known start: false, nothing written. Gives up waiting after
     * [WRITE_WAIT_MS]. True when the server took it.
     */
    suspend fun writeRow(context: Context, t: SessionDevices.Tracked, why: String): Boolean {
        if (!on) return false
        val b = backend
        val uid = b.uid() ?: return false
        if (!b.online()) return false
        val row = SessionDevices.rowFor(t, b.serverNow() ?: return false) ?: return false
        return runCatching {
            val me = b.deviceId(context)
            val path = SessionDevices.rowPath(uid, t.sessionId, me)
            SessionDevices.guardRow(uid, t.sessionId, me, path, row)
            val committed = withTimeoutOrNull(WRITE_WAIT_MS) {
                b.transact(path) { cur ->
                    SessionDevices.merge(cur, row).also { SessionDevices.guardRow(uid, t.sessionId, me, path, it) }.toMap()
                }
            } ?: false
            if (committed) Log.i(TAG, "sessionDevices row ($why): ${row.lockedMinutes} min") else Log.w(TAG, "sessionDevices row ($why) not written")
            committed
        }.getOrElse {
            Log.w(TAG, "sessionDevices row ($why) skipped: ${it.message}")
            false
        }
    }
}
