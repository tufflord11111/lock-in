package com.lockin.android

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Restarts the session after a reboot. BOOT_COMPLETED may start a specialUse service: it is a listed background-start
 * exemption, and specialUse isn't among the types Android 15 bans from it. Battery "Restricted" still stops it from
 * running in the foreground. Blocking then can't come back, so the session is broken and a session-alerts notification says so.
 */
class BootReceiver : BroadcastReceiver() {

    companion object {
        /**
         * After a reboot or an app update (which kills the process): a session that's still on gets its service back.
         * Both broadcasts let an app start a foreground service from the background.
         */
        suspend fun resumeSession(context: Context, trigger: String, bootBroadcast: Boolean = false) {
            if (!Session.reconcile(context, trigger, bootBroadcast = bootBroadcast)) return
            // Under Restricted the start call still succeeds; Android then refuses startForeground() without
            // telling us, and the service can't last. Ask first.
            val restricted = Session.isRestricted(context)
            val started = !restricted && try {
                context.startForegroundService(Intent(context, BlockerService::class.java)) != null
            } catch (e: IllegalStateException) {
                Log.w(TAG, "$trigger start threw", e)
                false
            }
            Log.i(TAG, "$trigger start started=$started")
            if (!started) {
                // Records the break and posts the session-alerts notification.
                Session.breakAfterFailedStart(context, if (restricted) "battery restricted" else "start refused")
            }
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val pending = goAsync()
        com.lockin.android.cloud.Cloud.start(context)
        CoroutineScope(Dispatchers.Default).launch {
            try {
                resumeSession(context, "boot", bootBroadcast = true)
                // Limits and pause watch again after a restart, and alarms are gone after one: set them again.
                runCatching { Guard.ensure(context, "boot") }.onFailure { Log.w(TAG, "boot guard failed", it) }
                runCatching { Alarms.register(context) }.onFailure { Log.w(TAG, "boot alarms failed", it) }
                // A session another device started while this phone was off. Boot gives ~10 s in all.
                runCatching { com.lockin.android.cloud.SessionSync.catchUp(context, "boot", timeoutMs = 4_000) }
                    .onFailure { Log.w(TAG, "boot catch-up failed", it) }
            } finally {
                pending.finish()
            }
        }
    }
}
