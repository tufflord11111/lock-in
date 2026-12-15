package com.lockin.android

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.text.format.DateFormat
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.datastore.preferences.core.Preferences
import com.lockin.android.cloud.Cloud
import com.lockin.android.cloud.FollowBlocks
import com.lockin.android.cloud.ServerTime
import com.lockin.android.cloud.SessionSync
import com.lockin.android.cloud.SharedSession
import com.lockin.android.domain.AlertText
import com.lockin.android.domain.DemoMode
import com.lockin.android.data.sessionLog
import com.lockin.android.domain.FreeMode
import com.lockin.android.domain.Unblockable
import com.lockin.android.domain.LogMigration
import com.lockin.android.domain.SessionEntry
import com.lockin.android.domain.ShowCounts
import com.lockin.android.domain.Status
import com.lockin.android.domain.SessionText
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId

const val TAG = "LOCKIN"

val Context.store by preferencesDataStore("lockin")

object Keys {
    // elapsedRealtime in the boot given by BOOT_COUNT, so moving the clock can't touch the session.
    val DEADLINE = longPreferencesKey("session_deadline_elapsed")
    val SEGMENT_START = longPreferencesKey("session_segment_start_elapsed")
    val HEARTBEAT = longPreferencesKey("session_heartbeat_elapsed")
    // elapsedRealtime restarts at a reboot, so off-time can only be measured from this.
    val HEARTBEAT_WALL = longPreferencesKey("session_heartbeat_wall")
    val CREDITED_BEFORE = longPreferencesKey("session_credited_before_ms")
    val BOOT_COUNT = intPreferencesKey("session_boot_count")
    val UNCREDITED = longPreferencesKey("session_uncredited_ms")
    // elapsedRealtime when a reboot gap was resumed before BOOT_COMPLETED arrived.
    val BOOT_WAIT_SINCE = longPreferencesKey("session_boot_wait_since")
    val BLOCKLIST = stringSetPreferencesKey("blocklist")
    // A free session's apps (FreeMode): the up-to-3 it blocks. Absent: the whole list. Goes with the session.
    val FREE_APPS = stringSetPreferencesKey("session_free_apps")
    // Spike-era "detectedAt|gapMs|reason|detail" records: moved into LOG once, then removed.
    val BROKEN = stringSetPreferencesKey("broken_sessions")
    // "detectedAt|gapMs|reboot-resumed|detail", one per reboot a session carried on through.
    val GAPS = stringSetPreferencesKey("uncredited_gaps")
    // Spike-era "endedAt|creditedMs|uncreditedMs|reason" records: moved into LOG once, then removed.
    val ENDED = stringSetPreferencesKey("ended_sessions")
    // Ids of the exit records already looked at. Their stamps follow the clock, so they can't say what's new.
    val EXITS_SEEN = stringSetPreferencesKey("exits_seen")
    // How long the user chose, for the ring and "locked in · 25 min". Not used for any timing.
    val LENGTH_MS = longPreferencesKey("session_length_ms")
    // The lit bail-out fuse: when it runs out (elapsedRealtime, this session's boot) and how long it was.
    val FUSE_END = longPreferencesKey("session_fuse_end_elapsed")
    val FUSE_MS = longPreferencesKey("session_fuse_ms")
    // Wall time the session started, for History only.
    val STARTED_WALL = longPreferencesKey("session_started_wall")
    // "manual" or "scheduled": who started it, for the history record (SYNC_SPEC 1).
    val KIND = stringPreferencesKey("session_kind")
    // Which schedule started it (ScheduleNames.code).
    val SCHEDULE = stringPreferencesKey("session_schedule")
    // How often the block screen came up this session, per app (ShowCounts).
    val SHOWS = stringPreferencesKey("session_block_shows")
    // "Go home" taps on this session's block screen: the finish screen's "N reaches resisted". Local only.
    val GO_HOMES = androidx.datastore.preferences.core.intPreferencesKey("session_go_homes")
    // "Changed my mind, keep going" put a fuse out this session: the finish screen's "you came back ✓". Local only.
    val CAME_BACK = androidx.datastore.preferences.core.booleanPreferencesKey("session_came_back")

    // The last used bail-out: wall time, elapsedRealtime and boot count (Bailout.canUse). Outlive the session.
    val BAILOUT_WALL = longPreferencesKey("bailout_used_wall")
    val BAILOUT_ELAPSED = longPreferencesKey("bailout_used_elapsed")
    val BAILOUT_BOOT = intPreferencesKey("bailout_used_boot")
    // Phase 3's day-only record, read if nothing newer exists.
    val BAILOUT_DAY = stringPreferencesKey("bailout_used_day")

    // Every finished session, one SessionEntry.encode() each.
    val LOG = stringSetPreferencesKey("session_log")
    // The id of a finished session (any status) whose finish screen hasn't been seen yet.
    val DONE_PENDING = stringPreferencesKey("done_pending")
    // Demo mode (debug builds only): shown time per real millisecond for the session and the fuse. Absent = 1.
    val TIME_SCALE = androidx.datastore.preferences.core.doublePreferencesKey("session_time_scale")
    val FUSE_SCALE = androidx.datastore.preferences.core.doublePreferencesKey("session_fuse_scale")

    // Firebase's serverTimeOffset at the last heartbeat, when signed in and online (Phase 6 server-time check).
    val HEARTBEAT_OFFSET = longPreferencesKey("session_heartbeat_server_offset")
    // An "unconfirmed" reboot waiting for a server offset in this boot:
    // "entryId|heartbeatWall|heartbeatOffset|remainingMs|reconcileWall|reconcileElapsed|bootCount".
    val VERIFY = stringPreferencesKey("unconfirmed_verify")

    // Cross-device sessions (DESIGN a). This phone's id in users/$uid/devices: "android-" + UUID, made once, kept.
    val DEVICE_ID = stringPreferencesKey("device_id")
    // The running session's shared id (sessionState.id, or "legacy-<end>" for a 1.3.1 laptop's), and this phone's
    // part in it: ROLE_ORIGIN (started here) or ROLE_FOLLOWER (another device's). Absent: on this phone only.
    val SHARED_ID = stringPreferencesKey("shared_id")
    val SHARED_ROLE = stringPreferencesKey("shared_role")
    // Its end in server time, and whether a bail-out on it may go to the server (SharedSession.canShareFuse).
    val SHARED_END = longPreferencesKey("shared_end_server")
    val SHARED_V2 = androidx.datastore.preferences.core.booleanPreferencesKey("shared_v2")
    // Apps a followed session adds to the phone's own list (FollowBlocks). Never removes anything.
    val FOLLOW_EXTRA = stringSetPreferencesKey("follow_extra")
    // The lit fuse is on the server (no "keep going": the rules hold it), and whether this phone lit it.
    val FUSE_SHARED = androidx.datastore.preferences.core.booleanPreferencesKey("fuse_shared")
    val FUSE_BY_ME = androidx.datastore.preferences.core.booleanPreferencesKey("fuse_by_me")
    // Session ends this phone still has to write (SharedSession.PendingEnd, encoded), bail-out fuses still to send
    // (session keys), and shared sessions that ended here for good, so nothing follows them again. All three outlive
    // the session, an app kill and a reboot, and go out at the next chance (connect, app open, boot, tick, push).
    val PENDING_ENDS = stringSetPreferencesKey("shared_pending_ends")
    val PENDING_FUSES = stringSetPreferencesKey("shared_pending_fuses")
    val SHARED_DONE = stringSetPreferencesKey("shared_done")
    // The session started here joined the account's running one: "pc" or "phone", for "Joined your session…".
    val JOINED_FROM = stringPreferencesKey("shared_joined_from")
    // A followed session's source, "pc" or "phone" (SharedSession.source), for "Locked in from your PC".
    val SHARED_FROM = stringPreferencesKey("shared_from")
    // Another device switched the session off on the account before its end (desktop disarm recovery): this phone
    // keeps blocking to its own end and says the PC isn't locked any more.
    val SHARED_STOPPED = androidx.datastore.preferences.core.booleanPreferencesKey("shared_stopped_elsewhere")
    // Honest minutes: the shared session the watcher is enforcing and how long it has really enforced it
    // (SessionDevices.encode), so a restarted watcher goes on counting it. Local; reported as sessionDevices.
    val LOCKED_TRACK = stringPreferencesKey("locked_track")
}

const val ROLE_ORIGIN = "origin"
const val ROLE_FOLLOWER = "follower"
private const val DONE_KEEP = 16
private const val PENDING_KEEP = 8

/** This phone's device id, made the first time it's asked for. */
fun MutablePreferences.deviceId(): String =
    this[Keys.DEVICE_ID] ?: com.lockin.android.cloud.SharedSession.newId().also { this[Keys.DEVICE_ID] = it }

const val SESSION_MS = 25 * 60_000L
const val HEARTBEAT_MS = 30_000L
private const val UNKNOWN_BOOT_COUNT = -1

object Session {

    /** Persist the deadline first, then start the service while our UI is visible (memo §2, Android 15 rule). */
    /** [shownMs]: what the screens call it. Differs from [durationMs] only in demo mode (debug builds). */
    /**
     * [kind]: "manual" or "scheduled", for the shared session. Signed in, the session also goes to the account
     * (SessionSync.startShared): it starts here at once, and joins another device's instead if one is running.
     */
    suspend fun start(context: Context, durationMs: Long, shownMs: Long = durationMs, kind: String = SharedSession.MANUAL, schedule: String? = null): Boolean {
        // Never start what can't be enforced: the caller sends the user to the permission screen.
        if (!Permissions.check(context).canBlock) {
            Log.w(TAG, "session start refused: usage access or overlay missing")
            return false
        }
        val never = SystemApps.refresh(context)
        val now = SystemClock.elapsedRealtime()
        val wall = System.currentTimeMillis()
        val exits = exitRecords(context)
        val boot = bootCount(context)
        // The free version: 25 min, 3 apps, this phone only, once a day. Checked here, so every way in gets the same.
        val free = com.lockin.android.billing.Billing.free(context)
        val before = context.store.data.first()
        if (free && before[Keys.DEADLINE] == null && FreeMode.usedToday(before.sessionLog(), null, wall, ZoneId.systemDefault())) {
            Log.i(TAG, "session start refused: today's free session is used")
            return false
        }
        val length = if (free) FreeMode.cap(durationMs, shownMs) else FreeMode.Length(durationMs, shownMs)
        val freeApps = if (free) freeApps(context, Unblockable.clean(before[Keys.BLOCKLIST] ?: emptySet(), never)) else null
        val signedIn = Cloud.user.value != null && !free
        val startedAt = Cloud.serverNow()
        var proposed: Map<String, Any>? = null
        context.store.edit {
            it.armNew(never, exits, now, wall, boot, length.durationMs, length.shownMs)
            it[Keys.KIND] = kind
            if (schedule != null) it[Keys.SCHEDULE] = schedule
            if (freeApps != null) it[Keys.FREE_APPS] = freeApps
            if (signedIn) {
                val id = SharedSession.newId()
                val sites = FollowBlocks.sitesFor(it[Keys.BLOCKLIST] ?: emptySet())
                val p = SharedSession.startState(id, startedAt, length.durationMs, kind, "", sites, it.deviceId())
                it[Keys.SHARED_ID] = id
                it[Keys.SHARED_ROLE] = ROLE_ORIGIN
                it[Keys.SHARED_END] = p["endTime"] as Long
                it[Keys.SHARED_V2] = true
                proposed = p
            }
        }
        Log.i(TAG, "session start durationMs=${length.durationMs} deadline=${now + length.durationMs} shared=${proposed != null} free=$free")
        startService(context)
        QuickStart.refresh(context)
        proposed?.let { SessionSync.startShared(context, it) }
        return true
    }

    /** The apps a free session blocks: the first 3 of [blocklist] as the screens order it. */
    private suspend fun freeApps(context: Context, blocklist: Set<String>): Set<String> = withContext(Dispatchers.IO) {
        val ordered = com.lockin.android.domain.AppOrder.sort(blocklist.map { com.lockin.android.domain.PickableApp(it, LaunchableApps.label(context, it)) })
        FreeMode.active(ordered).map { it.packageName }.toSet()
    }

    /** A new session's local state, the same for a start here and a followed one. */
    private fun MutablePreferences.armNew(
        never: Set<String>, exits: List<ExitRecord>, now: Long, wall: Long, boot: Int, durationMs: Long, shownMs: Long,
    ) {
        clearSession()
        this[Keys.BLOCKLIST] = Unblockable.clean(this[Keys.BLOCKLIST] ?: emptySet(), never)
        // Anything already in the history happened before this session.
        this[Keys.EXITS_SEEN] = rememberExits(this[Keys.EXITS_SEEN] ?: emptySet(), exits)
        this[Keys.DEADLINE] = now + durationMs
        this[Keys.SEGMENT_START] = now
        this[Keys.HEARTBEAT] = now
        this[Keys.HEARTBEAT_WALL] = wall
        this[Keys.BOOT_COUNT] = boot
        this[Keys.LENGTH_MS] = shownMs
        if (shownMs != durationMs) this[Keys.TIME_SCALE] = DemoMode.scale(shownMs, durationMs)
        this[Keys.STARTED_WALL] = wall
    }

    /**
     * Follow another device's session ([step], from SessionSync's reconcile): block this phone's whole list plus
     * [extra] until the session's end, in this phone's time. Refused without the permissions, or when a session
     * already runs here. False if it didn't start (the service may not start from the background right now: the next
     * push, tick or app open tries again, since nothing was recorded).
     */
    suspend fun follow(context: Context, step: SharedSession.Step.Follow, extra: Set<String>, canShareFuse: Boolean): Boolean {
        if (!Permissions.check(context).canBlock) {
            Log.w(TAG, "follow refused: usage access or overlay missing")
            return false
        }
        val never = SystemApps.refresh(context)
        val now = SystemClock.elapsedRealtime()
        val wall = System.currentTimeMillis()
        val exits = exitRecords(context)
        val boot = bootCount(context)
        val deadline = now + step.remainingMs
        var armed = false
        context.store.edit {
            if (it[Keys.DEADLINE] != null) return@edit
            it.armNew(never, exits, now, wall, boot, step.remainingMs, step.remainingMs)
            it.becomeFollower(step.key, step.session.endTime!!, canShareFuse, extra, SharedSession.source(step.session.originDeviceId, it[Keys.DEVICE_ID]), step.session.kind)
            step.fuseLeftMs?.let { left -> it.lightSharedFuse(now + left) }
            armed = true
        }
        if (!armed) return false
        Log.i(TAG, "following ${step.key}: ${step.remainingMs / 1000} s left, fuse=${step.fuseLeftMs}, +${extra.size} apps")
        return try {
            startService(context)
            QuickStart.refresh(context)
            true
        } catch (e: IllegalStateException) {
            Log.w(TAG, "follow: service start refused", e)
            clearIf(context, deadline)
            false
        }
    }

    /**
     * The start transaction found another device's session running: the session started here ([ourId]) becomes a
     * follower of [live], to its end (desktop's join).
     */
    suspend fun join(context: Context, ourId: String, live: SharedSession.Node, canShareFuse: Boolean, serverNow: Long) = withContext(Dispatchers.IO) {
        val now = SystemClock.elapsedRealtime()
        val end = live.endTime ?: return@withContext
        context.store.edit { p ->
            if (p[Keys.SHARED_ID] != ourId || p[Keys.DEADLINE] == null) return@edit
            val remaining = end - serverNow
            p[Keys.DEADLINE] = now + remaining
            p[Keys.LENGTH_MS] = remaining
            p.remove(Keys.TIME_SCALE)
            val from = SharedSession.source(live.originDeviceId, p[Keys.DEVICE_ID])
            p.becomeFollower(SharedSession.followKey(live), end, canShareFuse, FollowBlocks.extraApps(live.blockedUrls), from, live.kind)
            if (from == null) p.remove(Keys.JOINED_FROM) else p[Keys.JOINED_FROM] = from
            val fuse = live.bailoutEnd
            if (fuse != null && fuse < end && p[Keys.FUSE_END] == null) p.lightSharedFuse(now + (fuse - serverNow))
            Log.i(TAG, "start joined ${p[Keys.SHARED_ID]}: ${remaining / 1000} s left")
        }
    }

    /** The start reached the account, or never will: [shared] false makes the session here this phone's only. */
    suspend fun settleStart(context: Context, ourId: String, shared: Boolean) = withContext(Dispatchers.IO) {
        if (shared) return@withContext
        context.store.edit { p ->
            if (p[Keys.SHARED_ID] != ourId) return@edit
            p.forgetShared()
            Log.i(TAG, "session $ourId stays on this phone only")
        }
    }

    /** [from]: the other device it came from, or null for a session this phone started itself and is rejoining. */
    internal fun MutablePreferences.becomeFollower(key: String, endServer: Long, canShareFuse: Boolean, extra: Set<String>, from: String?, kind: String?) {
        // The session is the one followed, whoever started this one here.
        this[Keys.KIND] = if (kind == SharedSession.SCHEDULED) kind else SharedSession.MANUAL
        remove(Keys.SCHEDULE)
        if (from == null) remove(Keys.SHARED_FROM) else this[Keys.SHARED_FROM] = from
        this[Keys.SHARED_ID] = key
        this[Keys.SHARED_ROLE] = ROLE_FOLLOWER
        this[Keys.SHARED_END] = endServer
        this[Keys.SHARED_V2] = canShareFuse
        this[Keys.FOLLOW_EXTRA] = extra
    }

    private fun MutablePreferences.forgetShared() {
        remove(Keys.SHARED_ID)
        remove(Keys.SHARED_ROLE)
        remove(Keys.SHARED_END)
        remove(Keys.SHARED_V2)
        remove(Keys.FOLLOW_EXTRA)
        remove(Keys.FUSE_SHARED)
        remove(Keys.FUSE_BY_ME)
        remove(Keys.JOINED_FROM)
        remove(Keys.SHARED_FROM)
        remove(Keys.SHARED_STOPPED)
    }

    /** A fuse another device lit (or that was lit on the server before this phone joined), ending at [fuseEnd]. */
    private fun MutablePreferences.lightSharedFuse(fuseEnd: Long) {
        this[Keys.FUSE_END] = fuseEnd
        this[Keys.FUSE_MS] = SharedSession.FUSE_MS
        remove(Keys.FUSE_SCALE)
        this[Keys.FUSE_SHARED] = true
        this[Keys.FUSE_BY_ME] = false
    }

    /** What runs here, for SessionSync's reconcile. */
    suspend fun here(context: Context): SharedSession.Here = withContext(Dispatchers.IO) {
        val p = context.store.data.first()
        if (p[Keys.DEADLINE] == null) SharedSession.Here.Idle
        else SharedSession.Here.Running(p[Keys.SHARED_ID], p[Keys.SHARED_END], p[Keys.FUSE_END] != null, p[Keys.SHARED_STOPPED] == true)
    }

    suspend fun sharedDone(context: Context): Set<String> = context.store.data.first()[Keys.SHARED_DONE] ?: emptySet()

    /** Another device lit the fuse on the session running here ([key]): it burns here too, [leftMs] to go. */
    suspend fun lightRemoteFuse(context: Context, key: String, leftMs: Long) = withContext(Dispatchers.IO) {
        val now = SystemClock.elapsedRealtime()
        context.store.edit { p ->
            if (p[Keys.SHARED_ID] != key) return@edit
            val session = p.armedSession() ?: return@edit
            if (session.fuseEnd != null) return@edit
            p.lightSharedFuse(now + leftMs)
            Log.i(TAG, "fuse lit by another device on $key: ${leftMs / 1000} s")
        }
    }

    /** Another device switched [key] off on the account early (SharedSession.Step.StoppedElsewhere). Blocking goes on. */
    suspend fun markStoppedElsewhere(context: Context, key: String) = withContext(Dispatchers.IO) {
        context.store.edit { p ->
            if (p[Keys.SHARED_ID] != key || p[Keys.DEADLINE] == null) return@edit
            p[Keys.SHARED_STOPPED] = true
        }
        QuickStart.refresh(context)
    }

    /** The fuse on the session running here ([key]) burned down elsewhere: it ends here, bailed out. */
    suspend fun remoteBailOut(context: Context, key: String) = withContext(Dispatchers.IO) {
        val now = SystemClock.elapsedRealtime()
        val wall = System.currentTimeMillis()
        val boot = bootCount(context)
        context.store.edit { p ->
            if (p[Keys.SHARED_ID] != key) return@edit
            val session = p.armedSession() ?: return@edit
            p.recordEnded(wall, Bailout.bailedOut(session))
            p.useBailout(wall, now, boot)
            p.clearSession()
        }
    }

    /** What became of this phone's fuse write: on the server and lit by this phone ([byMe]), or not shared at all. */
    suspend fun settleFuse(context: Context, key: String, shared: Boolean, byMe: Boolean) = withContext(Dispatchers.IO) {
        context.store.edit { p ->
            if (p[Keys.SHARED_ID] != key || p[Keys.FUSE_END] == null) return@edit
            p[Keys.FUSE_SHARED] = shared
            p[Keys.FUSE_BY_ME] = byMe
        }
    }

    /**
     * The account turned down this phone's fuse on [key] because it would have burned down at or after the session's
     * end (the clocks disagreed by a moment at the 5-minute mark). It goes out here too, so it can't spend today's
     * bail-out while the other devices carry on. The session runs to its end.
     */
    suspend fun putOutFuse(context: Context, key: String) = withContext(Dispatchers.IO) {
        context.store.edit { p ->
            if (p[Keys.SHARED_ID] != key || p[Keys.FUSE_END] == null) return@edit
            p.armedSession()?.let { p.writeSession(Bailout.keepGoing(it)) }
            p.remove(Keys.FUSE_SHARED)
            p.remove(Keys.FUSE_BY_ME)
            p.remove(Keys.FUSE_MS)
            p.remove(Keys.FUSE_SCALE)
            Log.i(TAG, "shared fuse on $key put out: too late for the account")
        }
        QuickStart.refresh(context)
    }

    /** The pending end was written, or isn't this phone's to write. */
    suspend fun clearPendingEnd(context: Context, encoded: String) = withContext(Dispatchers.IO) {
        context.store.edit { it[Keys.PENDING_ENDS] = (it[Keys.PENDING_ENDS] ?: emptySet()) - encoded }
    }

    /** The fuse for [key] reached the server, or never will (that session is over or isn't there). */
    suspend fun clearPendingFuse(context: Context, key: String) = withContext(Dispatchers.IO) {
        context.store.edit { it[Keys.PENDING_FUSES] = (it[Keys.PENDING_FUSES] ?: emptySet()) - key }
    }

    /**
     * A permission blocking needs was turned off mid-session ([which]: "usage" or "overlay"). Blocking has stopped, so
     * the session breaks here like any other break: credit up to this moment, then the session-alerts notification.
     */
    suspend fun breakForPermission(context: Context, which: String) = withContext(Dispatchers.IO) {
        val now = SystemClock.elapsedRealtime()
        val wall = System.currentTimeMillis()
        var broke: ArmedSession? = null
        context.store.edit { p ->
            val armed = p.armedSession() ?: return@edit
            val session = armed.copy(heartbeat = now, heartbeatWall = wall)
            p.recordBroken(wall, session, GapOutcome.Broken(0, REASON_PERMISSION_REMOVED, "permission $which"), "poll")
            p.clearSession()
            broke = session
        }
        val session = broke ?: return@withContext
        val at = SessionText.clock(wall, ZoneId.systemDefault(), DateFormat.is24HourFormat(context))
        Notifications.alert(context, AlertText.forPermission(which, creditedToHeartbeat(session), at))
    }

    fun startService(context: Context) {
        ContextCompat.startForegroundService(context, android.content.Intent(context, BlockerService::class.java))
    }

    suspend fun heartbeat(context: Context, now: Long, wall: Long) = withContext(Dispatchers.IO) {
        val offset = Cloud.currentOffset()
        context.store.edit {
            if (it[Keys.DEADLINE] != null) {
                it[Keys.HEARTBEAT] = now
                it[Keys.HEARTBEAT_WALL] = wall
                if (offset != null) it[Keys.HEARTBEAT_OFFSET] = offset else it.remove(Keys.HEARTBEAT_OFFSET)
            }
        }
    }

    /**
     * A server offset measured in this boot settles an "unconfirmed" reboot: if the phone really was off past the
     * session's end, the entry becomes reboot-ended (ended early, same minutes); otherwise it stays unconfirmed.
     */
    suspend fun verifyUnconfirmed(context: Context, offset: Long, wall: Long, elapsed: Long) = withContext(Dispatchers.IO) {
        val boot = bootCount(context)
        context.store.edit { p ->
            val v = p[Keys.VERIFY]?.split('|') ?: return@edit
            p.remove(Keys.VERIFY)
            if (v.size < 7 || v[6].toIntOrNull() != boot) return@edit
            val id = v[0]
            val hbWall = v[1]
            val hbOffset = v[2]
            val remaining = v[3]
            val recWall = v[4]
            val recElapsed = v[5]
            val recOffset = ServerTime.offsetAt(recWall.toLong(), recElapsed.toLong(), wall, elapsed, offset)
            val off = ServerTime.trueOffMs(hbWall.toLong(), hbOffset.toLong(), recWall.toLong(), recOffset)
            val verdict = ServerTime.verdict(off, remaining.toLong())
            Log.i(TAG, "server-time check $id: true off ${off}ms, remaining ${remaining}ms -> $verdict")
            if (verdict != REASON_REBOOT_ENDED) return@edit
            val log = p[Keys.LOG] ?: return@edit
            p[Keys.LOG] = log.map { text ->
                val e = SessionEntry.decode(text)
                if (e != null && e.id == id) e.copy(reason = REASON_REBOOT_ENDED).encode() else text
            }.toSet()
        }
    }

    suspend fun clear(context: Context) {
        context.store.edit { it.clearSession() }
    }

    /** Clear the stored session only if it is still the one with [deadline] (any session when null). */
    suspend fun clearIf(context: Context, deadline: Long?) = withContext(Dispatchers.IO) {
        context.store.edit { if (deadline == null || it[Keys.DEADLINE] == deadline) it.clearSession() }
    }

    /** The poller reached the deadline. */
    suspend fun complete(context: Context) = withContext(Dispatchers.IO) {
        val wall = System.currentTimeMillis()
        context.store.edit { p ->
            val session = p.armedSession() ?: return@edit
            p.recordEnded(wall, GapOutcome.Ended(creditedToDeadline(session), session.uncreditedMs, REASON_COMPLETE))
            p.clearSession()
        }
    }

    fun autoTime(context: Context) = Settings.Global.getInt(context.contentResolver, Settings.Global.AUTO_TIME, 1) == 1

    /**
     * Whether today's bail-out is still there: by [Bailout.canUse] on this phone, and not used today on another of
     * the account's devices, as far as the server last said (one per account per day, DESIGN decided 4).
     */
    fun canBailOut(context: Context, p: Preferences, nowWall: Long, nowElapsed: Long): Boolean =
        Bailout.canUse(p.usedBailout(), nowWall, nowElapsed, bootCount(context), autoTime(context), ZoneId.systemDefault()) &&
            !SessionSync.serverUsedToday(ZoneId.systemDefault())

    /** Count one block-screen appearance for [pkg] in the running session. */
    suspend fun countShow(context: Context, pkg: String) = withContext(Dispatchers.IO) {
        context.store.edit { if (it[Keys.DEADLINE] != null) it[Keys.SHOWS] = ShowCounts.add(it[Keys.SHOWS], pkg) }
    }

    /** One "go home" on the running session's block screen. */
    suspend fun countGoHome(context: Context) = withContext(Dispatchers.IO) {
        context.store.edit { if (it[Keys.DEADLINE] != null) it[Keys.GO_HOMES] = com.lockin.android.domain.Reaches.add(it[Keys.GO_HOMES]) }
    }

    /** The finish screen was seen. */
    suspend fun dismissDone(context: Context) {
        context.store.edit { it.remove(Keys.DONE_PENDING) }
    }

    /** Light the fuse ("hold to bail out", or the accessibility action's confirm). */
    suspend fun armFuse(context: Context, fuseMs: Long, shownFuseMs: Long = fuseMs): ArmResult = withContext(Dispatchers.IO) {
        val now = SystemClock.elapsedRealtime()
        val wall = System.currentTimeMillis()
        var result: ArmResult = ArmResult.Ignored
        var shareKey: String? = null
        context.store.edit { p ->
            // A shared session's fuse goes to the server too: always 1.3.1's 5 minutes, which the rules require.
            // A 1.3.1 laptop's session (SHARED_V2 false) keeps the bail-out on this phone.
            // Switched off on the account already (SHARED_STOPPED): nothing there to put a fuse on.
            val share = p[Keys.SHARED_ID] != null && p[Keys.SHARED_V2] == true && p[Keys.SHARED_STOPPED] != true && Cloud.user.value != null
            val ms = if (share) SharedSession.FUSE_MS else fuseMs
            val shown = if (share) SharedSession.FUSE_MS else shownFuseMs
            // The ride-it-out stretch is 5 shown minutes: in real time, divided by demo mode's pace.
            val rideOutMs = (RIDE_OUT_MS / (p[Keys.TIME_SCALE] ?: 1.0)).toLong()
            result = Bailout.arm(p.armedSession(), now, ms, canBailOut(context, p, wall, now), rideOutMs)
            val armed = result as? ArmResult.Armed ?: return@edit
            p.writeSession(armed.session)
            p[Keys.FUSE_MS] = shown
            if (shown != ms) p[Keys.FUSE_SCALE] = DemoMode.scale(shown, ms)
            if (share) {
                p[Keys.FUSE_SHARED] = true
                p[Keys.FUSE_BY_ME] = true
                val key = p[Keys.SHARED_ID]!!
                // On disk first: offline, it goes out at the next chance, even after a kill or a reboot.
                p[Keys.PENDING_FUSES] = SharedSession.capped(p[Keys.PENDING_FUSES] ?: emptySet(), key, PENDING_KEEP)
                shareKey = key
            }
        }
        Log.i(TAG, "bail-out arm: $result shared=${shareKey != null}")
        if (shareKey != null) SessionSync.flushFuses(context)
        if (result is ArmResult.Armed) QuickStart.refresh(context)
        result
    }

    /** "changed my mind, keep going". */
    suspend fun keepGoing(context: Context) = withContext(Dispatchers.IO) {
        context.store.edit { p ->
            // A fuse on the server can't be put out: the rules hold bailoutEnd, and the other device stands down at it.
            if (p[Keys.FUSE_SHARED] == true) {
                Log.i(TAG, "keep going refused: the fuse is shared")
                return@edit
            }
            p.armedSession()?.let {
                p.writeSession(Bailout.keepGoing(it))
                p[Keys.CAME_BACK] = true
            }
            Log.i(TAG, "bail-out cancelled: keep going")
        }
        QuickStart.refresh(context)
    }

    /** The poller saw the fuse run out. Re-checked here, so a "keep going" just before it wins. */
    suspend fun bailOut(context: Context) = withContext(Dispatchers.IO) {
        val now = SystemClock.elapsedRealtime()
        val wall = System.currentTimeMillis()
        val boot = bootCount(context)
        context.store.edit { p ->
            val session = p.armedSession() ?: return@edit
            if (!Bailout.ranOut(session, now)) return@edit
            p.recordEnded(wall, Bailout.bailedOut(session))
            p.useBailout(wall, now, boot)
            p.clearSession()
        }
    }

    /** BOOT_COMPLETED resumed the session but the service can't run, so blocking did not come back. */
    suspend fun breakAfterFailedStart(context: Context, detail: String) = withContext(Dispatchers.IO) {
        val wall = System.currentTimeMillis()
        var broke: Pair<ArmedSession, GapOutcome.Broken>? = null
        context.store.edit { p ->
            val session = p.armedSession() ?: return@edit
            val outcome = GapOutcome.Broken(session.uncreditedMs, REASON_REBOOT_NO_RESTART, detail)
            p.recordBroken(wall, session, outcome, "boot")
            p.clearSession()
            broke = session to outcome
        }
        broke?.let { (session, outcome) -> notifyBreak(context, session, outcome) }
    }

    /** Screen 14's alert for a session that just broke or couldn't be confirmed. */
    private fun notifyBreak(context: Context, session: ArmedSession, outcome: GapOutcome.Broken) {
        val at = SessionText.clock(session.heartbeatWall, ZoneId.systemDefault(), DateFormat.is24HourFormat(context))
        val alert = AlertText.forBreak(outcome.reason, brokenCreditMs(session, outcome), at, forceStop = outcome.detail.startsWith("exit ")) ?: return
        Notifications.alert(context, alert)
    }

    /**
     * Run on every app start, service start and boot. Nothing of ours runs while enforcement is down, so the only
     * way to notice is afterwards: from the exit history (a user stop) or from a stale heartbeat. [decideGap] says
     * what that means for the session.
     *
     * [checkGap] is off while this process has a running poller. A stale heartbeat then only means the phone was
     * asleep, and the poller refreshes it on its next tick. The poller makes its own check for a real freeze.
     *
     * Returns true if the session is still armed and the service should run.
     */
    suspend fun reconcile(
        context: Context,
        trigger: String,
        checkGap: Boolean = !BlockerService.polling,
        bootBroadcast: Boolean = false,
    ): Boolean = withContext(Dispatchers.IO) {
        val before = context.store.data.first()
        val never = SystemApps.unblockable(context)
        val now = SystemClock.elapsedRealtime()
        val wall = System.currentTimeMillis()
        if (isRestricted(context)) Log.w(TAG, "battery use is Restricted: Android stops the service once we leave the foreground")
        val exits = exitRecords(context)
        val seen = before[Keys.EXITS_SEEN] ?: emptySet()
        for (exit in exits.filter { it.id !in seen }) Log.i(TAG, "exit ${exit.detail}")
        val facts = GapFacts(
            now = now,
            nowWall = wall,
            bootCount = bootCount(context),
            processStartedAt = Process.getStartElapsedRealtime(),
            restricted = isRestricted(context),
            bootBroadcast = bootBroadcast,
            userStop = findUserStop(exits, seen)?.let { "exit ${it.detail}" },
            checkGap = checkGap,
            autoTime = Settings.Global.getInt(context.contentResolver, Settings.Global.AUTO_TIME, 1) == 1,
        )
        var armed = false
        var broke: Pair<ArmedSession, GapOutcome.Broken>? = null
        context.store.edit { p ->
            p.migrateLog()
            // Lists saved before v0.1's QA fixes may hold the dialer or Settings: drop anything unblockable.
            p[Keys.BLOCKLIST]?.let { stored -> p[Keys.BLOCKLIST] = Unblockable.clean(stored, never) }
            p[Keys.EXITS_SEEN] = rememberExits(p[Keys.EXITS_SEEN] ?: emptySet(), exits)
            val session = p.armedSession() ?: return@edit
            val outcome = Bailout.apply(session, facts, decideGap(session, facts))
            nextSession(session, outcome, facts)?.let { p.writeSession(it) }
            when (outcome) {
                is GapOutcome.Running -> armed = session.deadline > now
                is GapOutcome.Resumed -> {
                    armed = true
                    // The saved offset belongs to the old heartbeat; the next heartbeat brings a fresh one.
                    p.remove(Keys.HEARTBEAT_OFFSET)
                    val record = "$wall|${outcome.offMs}|$REASON_REBOOT_RESUMED|heartbeat ${session.heartbeatWall}"
                    p[Keys.GAPS] = (p[Keys.GAPS] ?: emptySet()) + record
                    Log.w(TAG, "session RESUMED on $trigger: $record (${(outcome.deadline - now) / 1000} s left)")
                }
                is GapOutcome.Broken -> {
                    val hbOffset = p[Keys.HEARTBEAT_OFFSET]
                    if (outcome.reason == REASON_REBOOT_CLOCK_SUSPECT && hbOffset != null) {
                        val remaining = (session.deadline - session.heartbeat).coerceAtLeast(0)
                        p[Keys.VERIFY] = listOf(SessionEntry.idFor(wall), session.heartbeatWall, hbOffset, remaining, wall, now, facts.bootCount).joinToString("|")
                    }
                    p.recordBroken(wall, session, outcome, trigger)
                    p.clearSession()
                    broke = session to outcome
                }
                is GapOutcome.Ended -> {
                    p.recordEnded(wall, outcome)
                    if (outcome.reason == REASON_BAILED_OUT) p.useBailout(wall, now, facts.bootCount)
                    p.clearSession()
                }
            }
        }
        Log.i(TAG, "reconcile trigger=$trigger checkGap=$checkGap armed=$armed")
        broke?.let { (session, outcome) -> notifyBreak(context, session, outcome) }
        armed
    }

    // All of them, not the newest few: Android sorts by stamp, so one made after moving the clock back sorts last.
    // Android 8-10 (API 26-29) has no exit records: empty, never a crash. Internal for SessionExitRecordsTest.
    internal fun exitRecords(context: Context): List<ExitRecord> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return emptyList()
        return context.getSystemService(ActivityManager::class.java)
            .getHistoricalProcessExitReasons(context.packageName, 0, 0)
            .map {
                ExitRecord(
                    id = exitId(it.pid, it.timestamp),
                    userStop = isUserStop(it.reason == ApplicationExitInfo.REASON_USER_REQUESTED, it.description),
                    detail = "${it.reason} at ${it.timestamp} sub=${it.subReasonOrNull()}: ${it.description ?: ""}",
                )
            }
    }

    // If a phone doesn't report this it stays equal, so a reboot breaks the session rather than excusing a gap.
    fun bootCount(context: Context) =
        Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, UNKNOWN_BOOT_COUNT)

    fun isRestricted(context: Context) = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
        context.getSystemService(ActivityManager::class.java).isBackgroundRestricted

    private fun MutablePreferences.armedSession(): ArmedSession? {
        return ArmedSession(
            deadline = this[Keys.DEADLINE] ?: return null,
            heartbeat = this[Keys.HEARTBEAT] ?: return null,
            heartbeatWall = this[Keys.HEARTBEAT_WALL] ?: return null,
            bootCount = this[Keys.BOOT_COUNT] ?: UNKNOWN_BOOT_COUNT,
            segmentStart = this[Keys.SEGMENT_START] ?: return null,
            creditedBeforeMs = this[Keys.CREDITED_BEFORE] ?: 0,
            uncreditedMs = this[Keys.UNCREDITED] ?: 0,
            bootWaitSince = this[Keys.BOOT_WAIT_SINCE],
            fuseEnd = this[Keys.FUSE_END],
        )
    }

    private fun MutablePreferences.clearSession() {
        remove(Keys.DEADLINE)
        remove(Keys.FREE_APPS)
        remove(Keys.SEGMENT_START)
        remove(Keys.HEARTBEAT)
        remove(Keys.HEARTBEAT_WALL)
        remove(Keys.CREDITED_BEFORE)
        remove(Keys.BOOT_COUNT)
        remove(Keys.UNCREDITED)
        remove(Keys.BOOT_WAIT_SINCE)
        remove(Keys.LENGTH_MS)
        remove(Keys.FUSE_END)
        remove(Keys.FUSE_MS)
        remove(Keys.STARTED_WALL)
        remove(Keys.KIND)
        remove(Keys.SCHEDULE)
        remove(Keys.SHOWS)
        remove(Keys.GO_HOMES)
        remove(Keys.CAME_BACK)
        remove(Keys.HEARTBEAT_OFFSET)
        remove(Keys.TIME_SCALE)
        remove(Keys.FUSE_SCALE)
        forgetShared()
    }

    private fun MutablePreferences.writeSession(session: ArmedSession) {
        this[Keys.DEADLINE] = session.deadline
        this[Keys.HEARTBEAT] = session.heartbeat
        this[Keys.HEARTBEAT_WALL] = session.heartbeatWall
        this[Keys.BOOT_COUNT] = session.bootCount
        this[Keys.SEGMENT_START] = session.segmentStart
        this[Keys.CREDITED_BEFORE] = session.creditedBeforeMs
        this[Keys.UNCREDITED] = session.uncreditedMs
        val since = session.bootWaitSince
        if (since != null) this[Keys.BOOT_WAIT_SINCE] = since else remove(Keys.BOOT_WAIT_SINCE)
        val fuse = session.fuseEnd
        if (fuse != null) {
            this[Keys.FUSE_END] = fuse
        } else {
            remove(Keys.FUSE_END)
            remove(Keys.FUSE_MS)
            remove(Keys.FUSE_SCALE)
            remove(Keys.FUSE_SHARED)
            remove(Keys.FUSE_BY_ME)
        }
    }

    /** The bail-out is used now: the fuse just ran out. */
    private fun MutablePreferences.useBailout(wall: Long, elapsed: Long, boot: Int) {
        this[Keys.BAILOUT_WALL] = wall
        this[Keys.BAILOUT_ELAPSED] = elapsed
        this[Keys.BAILOUT_BOOT] = boot
        remove(Keys.BAILOUT_DAY)
    }

    /** The running session as a finished log entry. Call before clearSession(). */
    private fun MutablePreferences.entry(endedAt: Long, reason: String, creditedMs: Long, userStop: Boolean): SessionEntry {
        val counts = ShowCounts.decode(this[Keys.SHOWS])
        val top = ShowCounts.top(counts)
        return SessionEntry(
            id = SessionEntry.idFor(endedAt),
            endedAt = endedAt,
            startedAt = this[Keys.STARTED_WALL],
            lengthMs = this[Keys.LENGTH_MS] ?: 0,
            // Demo mode records what the screens showed (25 minutes), not the 2 real ones.
            creditedMs = DemoMode.shown(creditedMs, this[Keys.TIME_SCALE] ?: 1.0),
            reason = reason,
            userStop = userStop,
            shows = counts.values.sum(),
            resisted = this[Keys.GO_HOMES] ?: 0,
            cameBack = this[Keys.CAME_BACK] == true,
            topApp = top?.first,
            topAppShows = top?.second ?: 0,
            blocked = (this[Keys.FREE_APPS] ?: this[Keys.BLOCKLIST])?.size ?: 0,
            follower = this[Keys.SHARED_ROLE] == ROLE_FOLLOWER,
            sharedId = this[Keys.SHARED_ID]?.takeIf { SharedSession.validId(it) },
            kind = this[Keys.KIND],
            schedule = this[Keys.SCHEDULE],
        )
    }

    /** A shared session ended here ([reason]): never followed again, and the end this phone owes, if any. */
    private fun MutablePreferences.sharedEnded(reason: String) {
        val key = this[Keys.SHARED_ID] ?: return
        // Only a real ending; after a break this phone rejoins the account's session if it still runs.
        if (SharedSession.endsForGood(reason)) this[Keys.SHARED_DONE] = SharedSession.capped(this[Keys.SHARED_DONE] ?: emptySet(), key, DONE_KEEP)
        val how = SharedSession.endOwed(reason == REASON_BAILED_OUT, this[Keys.SHARED_ROLE] == ROLE_ORIGIN, this[Keys.FUSE_BY_ME] == true)
        if (how != null && SharedSession.validId(key)) {
            this[Keys.PENDING_ENDS] = SharedSession.capped(this[Keys.PENDING_ENDS] ?: emptySet(), SharedSession.PendingEnd(key, how).encode(), PENDING_KEEP)
        }
    }

    private fun MutablePreferences.addEntry(e: SessionEntry) {
        this[Keys.LOG] = (this[Keys.LOG] ?: emptySet()) + e.encode()
    }

    /** Moves the spike's pipe records into the log, once. */
    private fun MutablePreferences.migrateLog() {
        val ended = this[Keys.ENDED]
        val broken = this[Keys.BROKEN]
        if (ended == null && broken == null) return
        val known = (this[Keys.LOG] ?: emptySet()).mapNotNull { SessionEntry.decode(it)?.id }.toSet()
        LogMigration.migrate(ended ?: emptySet(), broken ?: emptySet()).filter { it.id !in known }.forEach { addEntry(it) }
        remove(Keys.ENDED)
        remove(Keys.BROKEN)
        Log.i(TAG, "migrated ${(ended?.size ?: 0) + (broken?.size ?: 0)} old records into the session log")
    }

    private fun MutablePreferences.recordBroken(now: Long, session: ArmedSession, outcome: GapOutcome.Broken, trigger: String) {
        val e = entry(now, outcome.reason, brokenCreditMs(session, outcome), userStop = outcome.detail.startsWith("exit "))
        addEntry(e)
        sharedEnded(outcome.reason)
        // The finish screen, once: calm, never "done".
        this[Keys.DONE_PENDING] = e.id
        Log.w(TAG, "session BROKEN on $trigger: ${e.reason} credited=${e.creditedMs} (${outcome.detail})")
    }

    private fun MutablePreferences.recordEnded(now: Long, outcome: GapOutcome.Ended) {
        val e = entry(now, outcome.reason, outcome.creditedMs, userStop = false)
        addEntry(e)
        sharedEnded(outcome.reason)
        // The finish screen, once, for every ending (completed, bailed out).
        this[Keys.DONE_PENDING] = e.id
        Log.i(TAG, "session ENDED: ${e.reason} credited=${e.creditedMs} shows=${e.shows}")
    }

    // subReason is hidden API; read it reflectively for the record only, so the drill shows force-stop vs stop-app.
    // API 30+ only: exitRecords, the one caller, returns early below Build.VERSION_CODES.R, and lint holds any new
    // caller to the same check.
    @RequiresApi(Build.VERSION_CODES.R)
    private fun ApplicationExitInfo.subReasonOrNull(): Any? =
        runCatching { ApplicationExitInfo::class.java.getMethod("getSubReason").invoke(this) }.getOrNull()
}

/** The last used bail-out, or Phase 3's day-only record read as noon that day (date rule only). */
fun Preferences.usedBailout(): UsedBailout? {
    val wall = this[Keys.BAILOUT_WALL]
    if (wall != null) return UsedBailout(wall, this[Keys.BAILOUT_ELAPSED], this[Keys.BAILOUT_BOOT])
    val day = this[Keys.BAILOUT_DAY] ?: return null
    val noon = runCatching { LocalDate.parse(day).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() }.getOrNull()
    return noon?.let { UsedBailout(it, null, null) }
}
