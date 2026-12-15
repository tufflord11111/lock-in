package com.lockin.android

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.datastore.preferences.core.edit
import com.lockin.android.data.GuardKeys
import com.lockin.android.data.GuardStore.advanceDay
import com.lockin.android.data.GuardStore.putLedger
import com.lockin.android.data.dayState
import com.lockin.android.data.ledger
import com.lockin.android.data.limitBook
import com.lockin.android.data.pauseSettings
import com.lockin.android.domain.GuardPlan
import com.lockin.android.domain.LimitBreak
import com.lockin.android.domain.Ledgers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * Starts and stops the limits watcher ([GuardService]) and notices when watching broke: a permission turned off,
 * Lock-In stopped or force-stopped, or its data cleared while limits were set. None of this claims limits can't be
 * got round; it records honestly when they weren't watched.
 */
object Guard {

    /**
     * The watcher runs only while a limit or a pause is set (a limit removed today counts until midnight). Called when
     * the app opens, after every change, at boot and after an update.
     */
    suspend fun ensure(context: Context, why: String) = withContext(Dispatchers.IO) {
        checkCleared(context)
        context.store.edit { it.advanceDay(context) }
        val p = context.store.data.first()
        val should = GuardPlan.shouldWatch(p.limitBook(), p.pauseSettings())
        if (!should) {
            if (GuardService.running) {
                Log.i(TAG, "guard ensure ($why): nothing set, stopping")
                context.stopService(Intent(context, GuardService::class.java))
            }
            clearHeartbeat(context)
            markLimits(context, false)
            return@withContext
        }
        markLimits(context, true)
        if (!Permissions.check(context).canBlock) {
            // Only a break if it was watching (a heartbeat was left); never granted, the limits screen asks for them.
            if (p[GuardKeys.HEARTBEAT] != null) recordBreak(context, Ledgers.BREAK_PERMISSION, null)
            return@withContext
        }
        if (GuardService.running) {
            GuardService.settingsChanged()
            return@withContext
        }
        checkGap(context, fromService = false)
        try {
            ContextCompat.startForegroundService(context, Intent(context, GuardService::class.java))
            Log.i(TAG, "guard ensure ($why): started")
        } catch (e: IllegalStateException) {
            // Not allowed from the background right now; the next app open, boot or update starts it.
            Log.w(TAG, "guard ensure ($why): start refused", e)
        }
    }

    suspend fun heartbeat(context: Context, elapsed: Long, wall: Long) = withContext(Dispatchers.IO) {
        context.store.edit { it[GuardKeys.HEARTBEAT] = "$elapsed|$wall|${Session.bootCount(context)}" }
    }

    suspend fun clearHeartbeat(context: Context) = withContext(Dispatchers.IO) {
        context.store.edit { it.remove(GuardKeys.HEARTBEAT) }
    }

    /**
     * The watcher should have been running (a heartbeat was left) but stopped for more than two minutes in this boot:
     * force-stopped (Android 11+ can tell) or stopped by the phone. A restart in between isn't counted: the phone was off.
     */
    suspend fun checkGap(context: Context, fromService: Boolean) = withContext(Dispatchers.IO) {
        val p = context.store.data.first()
        val hb = p[GuardKeys.HEARTBEAT]?.split('|') ?: return@withContext
        val elapsed = hb.getOrNull(0)?.toLongOrNull() ?: return@withContext
        val wall = hb.getOrNull(1)?.toLongOrNull() ?: return@withContext
        val boot = hb.getOrNull(2)?.toIntOrNull()
        if (boot != Session.bootCount(context)) return@withContext
        val gap = SystemClock.elapsedRealtime() - elapsed
        if (gap < MAX_HEARTBEAT_GAP_MS) return@withContext
        val reason = if (forceStoppedSince(context, wall)) Ledgers.BREAK_FORCE_STOPPED else Ledgers.BREAK_STOPPED
        Log.w(TAG, "guard gap ${gap}ms fromService=$fromService: $reason")
        recordBreak(context, reason, gap / 60_000)
    }

    /** Notes a break in today's ledger (once per reason a day) and notifies once a day. */
    suspend fun recordBreak(context: Context, reason: String, minutes: Long?) = withContext(Dispatchers.IO) {
        var notify = false
        var day = ""
        context.store.edit { p ->
            val step = p.advanceDay(context)
            day = step.state.day
            val l = p.ledger(day)
            val next = Ledgers.broke(l, LimitBreak(reason, System.currentTimeMillis(), minutes))
            if (next != l) p.putLedger(next)
            if (p[GuardKeys.LAST_ALERT_DAY] != day) {
                p[GuardKeys.LAST_ALERT_DAY] = day
                notify = true
            }
        }
        Log.w(TAG, "guard break $day: $reason minutes=$minutes")
        if (notify) Notifications.limitBroken(context, breakText(reason, minutes))
    }

    fun breakText(reason: String, minutes: Long?): String = when {
        reason == Ledgers.BREAK_PERMISSION -> "${breakWho(reason)}, so your limits aren't being watched. Turn it back on to keep them."
        minutes != null -> "${breakWho(reason)}, so your limits weren't watched for $minutes min."
        else -> "${breakWho(reason)}, so today's limits weren't watched."
    }

    /** The reason as the notification's first words: the stored reasons stay as they are, the text says "Lock-In". */
    private fun breakWho(reason: String): String = when (reason) {
        Ledgers.BREAK_PERMISSION -> "A permission Lock-In needs was turned off"
        Ledgers.BREAK_STOPPED -> "Lock-In was stopped"
        Ledgers.BREAK_FORCE_STOPPED -> "Lock-In was force-stopped"
        Ledgers.BREAK_CLEARED -> "Lock-In's data was cleared"
        else -> reason.replaceFirstChar { it.uppercaseChar() }
    }

    /** Android 11+: the system keeps this with the record of how the process ended, even after its data is cleared. */
    fun markLimits(context: Context, on: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        runCatching { context.getSystemService(ActivityManager::class.java).setProcessStateSummary(if (on) LIMITS_ON else LIMITS_OFF) }
    }

    /**
     * First run on this data. If the last process ended at the user's request with limits on, in the past day, the data
     * was cleared to get round them (Android 11+ only; on 10 this can't be told apart from a fresh install).
     */
    private suspend fun checkCleared(context: Context) {
        val p = context.store.data.first()
        if (p[GuardKeys.MARKER] == true) return
        context.store.edit { it[GuardKeys.MARKER] = true }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val exits = runCatching {
            context.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(context.packageName, 0, 16)
        }.getOrDefault(emptyList())
        val now = System.currentTimeMillis()
        val hit = exits.firstOrNull {
            it.reason == ApplicationExitInfo.REASON_USER_REQUESTED && now - it.timestamp < DAY_MS &&
                it.processStateSummary?.contentEquals(LIMITS_ON) == true
        }
        Log.i(TAG, "guard first run: exits=${exits.size} cleared-with-limits=${hit != null} ${hit?.description ?: ""}")
        if (hit != null && p.dayState() == null) recordBreak(context, Ledgers.BREAK_CLEARED, null)
    }

    private fun forceStoppedSince(context: Context, wall: Long): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        return runCatching {
            context.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(context.packageName, 0, 8)
                .any { it.reason == ApplicationExitInfo.REASON_USER_REQUESTED && it.timestamp >= wall - 60_000 }
        }.getOrDefault(false)
    }

    private val LIMITS_ON = byteArrayOf('L'.code.toByte())
    private val LIMITS_OFF = byteArrayOf('-'.code.toByte())
    private const val DAY_MS = 24 * 60 * 60_000L
}
