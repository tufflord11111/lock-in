package com.lockin.android.cloud

import android.content.Context
import android.util.Log
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.ValueEventListener
import com.lockin.android.Keys
import com.lockin.android.TAG
import com.lockin.android.data.AppKeys
import com.lockin.android.domain.SessionEntry
import com.lockin.android.store
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The phone side of the connected system (0.6), behind [AppKeys.DEVICE_STATUS] (off by default; Settings → Developer
 * in debug builds). Off, nothing is read and [laptop] stays "not connected". On and signed in: listens to
 * `users/{uid}/devices` for the laptop's `lastSeen`, and reads `users/{uid}/sessionDevices/{sessionId}` once per
 * shared session for honest minutes. Read only: this phone writes neither path.
 */
object DeviceWatch {
    private val _laptop = MutableStateFlow<DeviceLinks.Laptop>(DeviceLinks.Laptop.NotConnected)
    val laptop: StateFlow<DeviceLinks.Laptop> = _laptop

    private var devices: Any? = null
    private var thisDevice: String? = null
    private var attached: Pair<String, ValueEventListener>? = null

    /** Off unless switched on. */
    fun on(p: androidx.datastore.preferences.core.Preferences): Boolean = p[AppKeys.DEVICE_STATUS] == true

    internal fun start(app: Context, scope: CoroutineScope) {
        scope.launch {
            combine(app.store.data, Cloud.user) { p, u ->
                thisDevice = p[Keys.DEVICE_ID]
                if (on(p)) u?.uid else null
            }.distinctUntilChanged().collect { uid -> attach(uid) }
        }
        // "Online" is about time passing too: look again every 30 s.
        scope.launch {
            while (true) {
                delay(30_000)
                recompute()
            }
        }
    }

    @Synchronized
    private fun attach(uid: String?) {
        attached?.let { (path, l) -> Cloud.db.getReference(path).removeEventListener(l) }
        attached = null
        devices = null
        recompute()
        if (uid == null) return
        val path = "users/$uid/devices"
        val l = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                devices = snapshot.value
                recompute()
            }
            override fun onCancelled(error: DatabaseError) {
                Log.w(TAG, "devices listener cancelled: ${error.message}")
            }
        }
        Cloud.db.getReference(path).addValueEventListener(l)
        attached = path to l
    }

    private fun recompute() {
        _laptop.value = DeviceLinks.laptop(devices, thisDevice, Cloud.serverNow())
    }

    /**
     * How many devices were locked in [entry]'s session ([HonestMinutes.devices]). Flag off: null (say nothing);
     * signed out, never shared, offline or no answer within [timeoutMs]: 1, the phone only.
     */
    suspend fun devicesIn(context: Context, entry: SessionEntry, timeoutMs: Long = 5_000): Int? {
        val p = context.store.data.first()
        if (!on(p)) return null
        val uid = Cloud.user.value?.uid ?: return 1
        val id = entry.sharedId?.takeIf { SharedSession.validId(it) } ?: return 1
        val node = withTimeoutOrNull(timeoutMs) {
            runCatching { Cloud.db.getReference("users/$uid/sessionDevices/$id").get().await().value }.getOrNull()
        }
        return HonestMinutes.devices(node, p[Keys.DEVICE_ID])
    }

    /**
     * Honest and phone-only minutes over [entries]. Flag off, signed out, offline or no answer within [timeoutMs]:
     * everything counts as phone only, never as honest.
     */
    suspend fun split(context: Context, entries: List<SessionEntry>, timeoutMs: Long = 5_000): HonestMinutes.Split {
        val p = context.store.data.first()
        val sessions = entries.map { it.countedMs / 60_000 to it.sharedId }
        val uid = Cloud.user.value?.uid
        if (!on(p) || uid == null) return HonestMinutes.week(sessions.map { it.first to null }, emptyMap(), null)
        val others = mutableMapOf<String, Any?>()
        for (id in sessions.mapNotNull { it.second }.distinct()) {
            if (!SharedSession.validId(id)) continue
            others[id] = withTimeoutOrNull(timeoutMs) {
                runCatching { Cloud.db.getReference("users/$uid/sessionDevices/$id").get().await().value }.getOrNull()
            }
        }
        return HonestMinutes.week(sessions, others, p[Keys.DEVICE_ID])
    }
}
