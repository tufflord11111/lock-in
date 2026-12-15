package com.lockin.android

import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.text.format.DateFormat
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import com.lockin.android.data.AppKeys
import com.lockin.android.data.whyAnswer
import com.lockin.android.domain.DemoMode
import com.lockin.android.domain.SessionText
import com.lockin.android.domain.Unblockable
import com.lockin.android.domain.PermissionGuard
import java.time.ZoneId

/**
 * The session watcher (memo §2): a specialUse foreground service that polls UsageStatsManager
 * once a second and covers blocked apps with [BlockOverlay]. Started only from visible UI.
 * With the screen off it stops asking UsageStats ([PollPlan]); session time is elapsedRealtime either way.
 */
class BlockerService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var poller: Job? = null
    private lateinit var overlay: BlockOverlay
    private var blocked: Set<String> = emptySet()
        set(value) {
            field = value
            blocking = value
        }
    private var bootWaitSince: Long? = null
    private var lengthMs: Long = SESSION_MS
    private var fuseEnd: Long? = null
    // The store says no session (reconcile ended it, e.g. a fuse that ran out): stop blocking.
    private var cleared = false
    // The deadline the poller is enforcing, for finish().
    private var enforcing: Long? = null
    private var showParrot = true
    // The why, and how often the block screen has come up this session: the first time says "study's waiting."
    private var why = com.lockin.android.domain.WhyAnswer()
    private var showsSoFar = 0
    // Demo mode (debug builds): shown time per real millisecond, and when the session started.
    private var timeScale = 1.0
    private var fuseScale = 1.0
    private var fuseShownMs = FUSE_MS
    private var startedWall: Long? = null
    // Another device's session, followed here: its line on the notification.
    private var followed = false
    private var from: String? = null
    // The deadline as stored: a start that joined another device's session moves it.
    private var storedDeadline: Long? = null
    // Honest minutes: the account session this phone enforces now (own or followed; null: this phone only), and
    // how long this watcher has really enforced it (SessionDevices).
    private var sharedId: String? = null
    private var tracked: com.lockin.android.cloud.SessionDevices.Tracked? = null
    private val rowWriting = java.util.concurrent.atomic.AtomicBoolean(false)
    private lateinit var screen: ScreenGate
    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    screen.screenOff()
                    Log.i(TAG, "screen off: usage checks paused")
                }
                Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> {
                    val wasOff = !screen.on
                    screen.screenOn()
                    if (wasOff) Log.i(TAG, "screen ${if (intent.action == Intent.ACTION_USER_PRESENT) "unlocked" else "on"}: checking now")
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        overlay = BlockOverlay(this) { scope.launch { Session.countGoHome(this@BlockerService) } }
        screen = ScreenGate(getSystemService(PowerManager::class.java).isInteractive)
        ContextCompat.registerReceiver(
            this,
            screenReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        // Server offsets for heartbeats and uploads of sessions that end while the app is closed.
        com.lockin.android.cloud.Cloud.start(this)
        scope.launch {
            store.data.collect {
                // Guard as well as migration: an unblockable app is never covered, whatever the stored list says.
                blocked = blockedNow(it, SystemApps.unblockable(this@BlockerService))
                followed = it[Keys.SHARED_ROLE] == ROLE_FOLLOWER
                from = it[Keys.SHARED_FROM]
                storedDeadline = it[Keys.DEADLINE]
                sharedId = it[Keys.SHARED_ID]
                bootWaitSince = it[Keys.BOOT_WAIT_SINCE]
                lengthMs = it[Keys.LENGTH_MS] ?: lengthMs
                fuseEnd = it[Keys.FUSE_END]
                cleared = it[Keys.DEADLINE] == null
                showParrot = it[AppKeys.SHOW_PARROT] ?: true
                why = it.whyAnswer()
                showsSoFar = com.lockin.android.domain.ShowCounts.decode(it[Keys.SHOWS]).values.sum()
                timeScale = it[Keys.TIME_SCALE] ?: 1.0
                fuseScale = it[Keys.FUSE_SCALE] ?: 1.0
                fuseShownMs = it[Keys.FUSE_MS] ?: FUSE_MS
                startedWall = it[Keys.STARTED_WALL]
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Foreground at once, inside Android's 5 s window, with a plain notification. Never block the main thread
        // here: the app writes the same store from the main thread as a session starts, and a blocking read in
        // this method deadlocked against it (Lock-In isn't responding, 12 Nov).
        startInForeground(Notifications.session(this, "Locked in", "", lengthMs, lengthMs))
        val restart = intent == null
        scope.launch {
            Session.reconcile(this@BlockerService, "service start")
            val p = store.data.first()
            blocked = blockedNow(p, withContext(Dispatchers.IO) { SystemApps.refresh(this@BlockerService) })
            val deadline = p[Keys.DEADLINE] ?: 0L
            lengthMs = p[Keys.LENGTH_MS] ?: SESSION_MS
            val nowElapsed = SystemClock.elapsedRealtime()
            Log.i(TAG, "service onStartCommand restart=$restart deadline=$deadline")
            if (deadline <= nowElapsed) {
                finish("no active session", deadline)
                return@launch
            }
            getSystemService(NotificationManager::class.java)
                .notify(Notifications.SESSION_ID, sessionNotification(deadline, nowElapsed, System.currentTimeMillis()).second)
            if (poller?.isActive != true) {
                polling = true
                poller = scope.launch { poll(deadline) }
            }
        }
        return START_STICKY
    }

    /** The phone's own list (a free session: its 3 apps); during a followed session plus the apps that session adds (never fewer). */
    private fun blockedNow(p: androidx.datastore.preferences.core.Preferences, never: Set<String>): Set<String> =
        com.lockin.android.cloud.FollowBlocks.blocked(Unblockable.clean(p[Keys.FREE_APPS] ?: p[Keys.BLOCKLIST] ?: emptySet(), never), p[Keys.FOLLOW_EXTRA] ?: emptySet(), never)

    private suspend fun poll(startDeadline: Long) {
        var deadline = startDeadline
        enforcing = deadline
        val usm = getSystemService(UsageStatsManager::class.java)
        val event = UsageEvents.Event()
        var foreground: String? = null
        var lastPollUptime = SystemClock.uptimeMillis()
        var lastPollElapsed = SystemClock.elapsedRealtime()
        var lastPollWall = System.currentTimeMillis()
        var lastHeartbeat = 0L
        var lastSavedHeartbeat = 0L
        var shownText: String? = null
        var lastQueryWall: Long? = null
        var lastWait = PollPlan.TICK_MS
        PollStats.reset()
        // Honest minutes: the same session's count goes on after a restart; the time the watcher was gone doesn't.
        run {
            val p = store.data.first()
            tracked = com.lockin.android.cloud.SessionDevices.decode(p[Keys.LOCKED_TRACK])?.takeIf { it.sessionId == p[Keys.SHARED_ID] }
        }
        var lastRowWrite = Long.MIN_VALUE / 2
        com.lockin.android.cloud.DeviceReport.touch(this, "session start")

        while (scope.isActive) {
            // Session time is elapsedRealtime so moving the clock can't end a session early. Wall time is only for
            // UsageStats, whose events are stamped with it, and for measuring off-time across a reboot.
            val now = SystemClock.elapsedRealtime()
            val wall = System.currentTimeMillis()
            val uptime = SystemClock.uptimeMillis()
            // Elapsed time moves while the CPU is suspended, uptime doesn't: the difference shows deep sleep.
            val elapsedGap = now - lastPollElapsed
            val uptimeGap = uptime - lastPollUptime
            // A screen-off wait is meant to be long; only more than that means the phone slept.
            if (elapsedGap > lastWait + 2_000) {
                Log.w(TAG, "poll gap elapsedMs=$elapsedGap uptimeMs=$uptimeGap")
            }
            // Off-time across a reboot is measured from the heartbeat's wall time, so a moved clock must reach the
            // heartbeat now, not up to 30 s later, or a quick reboot would count the jump as time off.
            val jumpMs = clockJumpMs(lastPollElapsed, lastPollWall, now, wall)
            val clockJumped = isClockJump(jumpMs)
            if (clockJumped) Log.w(TAG, "clock jump $jumpMs")
            lastPollElapsed = now
            lastPollUptime = uptime
            lastPollWall = wall

            // Not ticking while the phone was awake means this process was frozen. Check before the
            // heartbeat below hides the gap. A gap in elapsed time alone is sleep, and nothing was missed.
            if (uptimeGap > MAX_HEARTBEAT_GAP_MS && !Session.reconcile(this, "thaw", checkGap = true)) {
                finish("session ended during freeze")
                return
            }
            // Resumed by opening the app after a reboot, and BOOT_COMPLETED never confirmed it.
            val waitSince = bootWaitSince
            if (waitSince != null && now - waitSince > BOOT_WAIT_MS && !Session.reconcile(this, "boot wait", checkGap = true)) {
                finish("no BOOT_COMPLETED after reboot")
                return
            }

            if (cleared) {
                finish("session ended elsewhere")
                return
            }
            // Joined another device's session: its end is this session's end now.
            storedDeadline?.let { d ->
                if (d != deadline) {
                    Log.i(TAG, "deadline moved by ${(d - deadline) / 1000} s (joined a shared session)")
                    deadline = d
                    enforcing = d
                }
            }
            // A permission turned off mid-session means blocking has stopped: that's a break, never "done".
            val lost = PermissionGuard.lost(Permissions.hasUsageAccess(this), android.provider.Settings.canDrawOverlays(this))
            if (lost != null) {
                overlay.hide()
                Session.breakForPermission(this, lost)
                finish("permission removed: $lost")
                return
            }
            // Honest minutes: the time since the last tick counts only now that blocking is known to hold, and
            // only if this process wasn't frozen in between (SessionDevices.enforcedMs).
            val (nextTracked, leftBehind) = com.lockin.android.cloud.SessionDevices.step(
                tracked, sharedId, com.lockin.android.cloud.SessionDevices.enforcedMs(elapsedGap, uptimeGap),
                if (com.lockin.android.cloud.Cloud.offsetKnown()) com.lockin.android.cloud.Cloud.serverNow() else null,
            )
            val newSession = nextTracked != null && nextTracked.sessionId != tracked?.sessionId
            tracked = nextTracked
            // Joined another device's session: the one this phone was enforcing gets its last word.
            if (leftBehind != null) report(leftBehind, "left for another session")
            if (nextTracked != null && (newSession || now - lastRowWrite >= ROW_EVERY_MS)) {
                lastRowWrite = now
                report(nextTracked, "live")
            }
            // The fuse first, so a fuse that runs out before the deadline isn't credited as complete. A deadline that
            // comes first completes the session and leaves the bail-out unused.
            val fuse = fuseEnd
            if (fuse != null && fuse < deadline && now >= fuse) {
                Session.bailOut(this)
                finish("bailed out")
                return
            }
            if (now >= deadline) {
                Session.complete(this)
                finish("session complete")
                return
            }
            if (clockJumped || now - lastSavedHeartbeat >= HEARTBEAT_MS) {
                Session.heartbeat(this, now, wall)
                lastSavedHeartbeat = now
                // A fuse lit on another device, if its push didn't get through.
                com.lockin.android.cloud.SessionSync.tick(this)
            }
            // Recomputed every tick from the clock as it reads now, so "until 3:40 pm" follows a clock change.
            val endsAt = clock(endsAtWall(deadline, now, wall))
            val (text, notification) = sessionNotification(deadline, now, wall)
            if (screen.on && text != shownText) {
                getSystemService(NotificationManager::class.java).notify(Notifications.SESSION_ID, notification)
                shownText = text
            }
            if (now - lastHeartbeat >= 60_000) {
                Log.i(TAG, "heartbeat remainingS=${(deadline - now) / 1000} fg=$foreground overlay=${overlay.isShowing}")
                lastHeartbeat = now
            }

            // Screen off: nothing to cover and nobody to see it, so no UsageStats query. The tick still ran the
            // end, fuse, permission and heartbeat checks above.
            if (PollPlan.queryUsage(screen.on)) {
                PollStats.checks++
                // Latest ACTIVITY_RESUMED (== MOVE_TO_FOREGROUND on API 26-28) in the window. Not compared with earlier
                // polls: moving the clock back makes new events look old, and seeing an event twice changes nothing.
                var newestPkg: String? = null
                var newestTs = 0L
                val events = usm.queryEvents(PollPlan.queryFrom(lastQueryWall, wall), wall)
                lastQueryWall = wall
                while (events.hasNextEvent()) {
                    events.getNextEvent(event)
                    if (event.eventType == RESUMED && event.timeStamp >= newestTs) {
                        newestPkg = event.packageName
                        newestTs = event.timeStamp
                    }
                }

                if (newestPkg != null) {
                    val isBlocked = newestPkg in blocked
                    if (newestPkg != foreground || isBlocked != overlay.isShowing) {
                        Log.i(TAG, "detect pkg=$newestPkg blocked=$isBlocked eventTs=$newestTs pollTs=$wall latencyMs=${wall - newestTs}")
                    }
                    foreground = newestPkg
                    Companion.foreground = newestPkg
                    if (isBlocked) {
                        if (showBlock(newestPkg, endsAt, deadline, now)) {
                            Log.i(TAG, "overlay shown pkg=$newestPkg totalMs=${System.currentTimeMillis() - newestTs}")
                        }
                    } else if (overlay.isShowing) {
                        overlay.hide()
                        Log.i(TAG, "overlay hidden pkg=$newestPkg")
                    }
                } else if (foreground in blocked) {
                    // No new event: still in the blocked app. Refreshes the times on the block screen (a clock change
                    // moves "until"), and retries an add that failed earlier, which counts like any other cover.
                    if (showBlock(foreground!!, endsAt, deadline, now)) Log.i(TAG, "overlay shown on retry pkg=$foreground")
                }
            }

            val wait = PollPlan.waitMs(screen.on, SystemClock.elapsedRealtime() - now, now, deadline, fuseEnd, lastSavedHeartbeat)
            lastWait = wait
            if (screen.on) {
                delay(wait)
            } else {
                // Until the heartbeat, the fuse or the end, or until the screen comes back: then check at once, so a
                // blocked app opened right after unlocking is covered straight away.
                screen.wake.tryReceive()
                if (!screen.on) {
                    PollStats.screenOffWaits++
                    val t0 = SystemClock.elapsedRealtime()
                    withTimeoutOrNull(wait) { screen.wake.receive() }
                    PollStats.screenOffMs += SystemClock.elapsedRealtime() - t0
                }
            }
        }
    }

    /**
     * Shows or refreshes the block screen over [pkg]. Every time it goes from hidden to shown counts once, whichever
     * path showed it, for "{App} tried you N times" on the done screen. True when it was newly shown.
     */
    private suspend fun showBlock(pkg: String, endsAt: String, deadline: Long, now: Long): Boolean {
        val wasShowing = overlay.isShowing
        overlay.show(LaunchableApps.label(this, pkg), SessionText.overlayUntil(endsAt), SessionText.minutesLeft(DemoMode.shownCapped(deadline - now, timeScale, lengthMs)), fuseLine(deadline, now), showParrot,
            firstLine = if (wasShowing) null else com.lockin.android.domain.WhyCopy.blockLine(why, showsSoFar))
        val newlyShown = PollPlan.newlyShown(wasShowing, overlay.isShowing)
        if (newlyShown) Session.countShow(this, pkg)
        return newlyShown
    }

    /**
     * Stop enforcing. The stored session is cleared off the main thread, and only if it is still the one this
     * service enforced ([deadline]), so a session started a moment later is never wiped.
     */
    /** Saves [t] for a restarted watcher and writes its row, one write at a time, never waited for here. */
    private fun report(t: com.lockin.android.cloud.SessionDevices.Tracked, why: String) {
        // device_report off (release, until the live rules allow it): no count kept, nothing written.
        if (!com.lockin.android.cloud.DeviceReport.on) return
        val app = applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            app.store.edit { it[Keys.LOCKED_TRACK] = com.lockin.android.cloud.SessionDevices.encode(t) }
            if (!rowWriting.compareAndSet(false, true)) return@launch
            try {
                com.lockin.android.cloud.DeviceReport.writeRow(app, t, why)
            } finally {
                rowWriting.set(false)
            }
        }
    }

    private fun finish(reason: String, deadline: Long? = enforcing) {
        Log.i(TAG, "service finish: $reason (${PollStats.line()})")
        // Honest minutes: the row's last word, then the heartbeat that says the session is over here.
        val last = tracked
        tracked = null
        val appCtx = applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            if (last != null) {
                com.lockin.android.cloud.DeviceReport.writeRow(appCtx, last, "end")
                appCtx.store.edit {
                    if (com.lockin.android.cloud.SessionDevices.decode(it[Keys.LOCKED_TRACK])?.sessionId == last.sessionId) it.remove(Keys.LOCKED_TRACK)
                }
            }
            com.lockin.android.cloud.DeviceReport.touch(appCtx, "session end")
        }
        overlay.hide()
        val app = applicationContext
        val stats = PollStats.line()
        CoroutineScope(Dispatchers.IO).launch {
            Session.clearIf(app, deadline)
            QuickStart.refresh(app)
            if (BuildConfig.DEBUG) com.lockin.android.data.AppPrefs.setDebugPolls(app, stats)
        }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        Log.i(TAG, "service onDestroy")
        polling = false
        runCatching { unregisterReceiver(screenReceiver) }
        overlay.hide()
        scope.cancel()
        super.onDestroy()
    }

    /** The ongoing notification for this moment, with its visible text so callers can skip unchanged updates. */
    private fun sessionNotification(deadline: Long, now: Long, wall: Long): Pair<String, Notification> {
        val remaining = DemoMode.shownCapped(deadline - now, timeScale, lengthMs)
        val fuse = fuseEnd
        val title: String
        val text: String
        if (fuse != null) {
            title = SessionText.fuseTitle(shownFuse(fuse, deadline, now))
            text = SessionText.FUSE_TEXT
        } else {
            val source = from?.takeIf { followed }
            title = SessionText.until(clock(endsAtWall(deadline, now, wall)), source)
            text = SessionText.notificationText(remaining, blocked.size)
        }
        return "$title|$text" to Notifications.session(this, title, text, lengthMs, remaining)
    }

    private fun startInForeground(notification: Notification) {
        Notifications.createChannels(this)
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(this, Notifications.SESSION_ID, notification, type)
    }

    private fun fuseLine(deadline: Long, now: Long): String? = fuseEnd?.let { SessionText.overlayFuse(shownFuse(it, deadline, now)) }

    /** Time left on the fuse as shown (demo mode scales it). */
    private fun shownFuse(fuse: Long, deadline: Long, now: Long): Long =
        DemoMode.shownCapped(minOf(fuse, deadline) - now, if (fuse <= deadline) fuseScale else timeScale, fuseShownMs)

    /** The end the screens promise: in demo mode, the start plus the shown length. */
    private fun endsAtWall(deadline: Long, now: Long, wall: Long): Long {
        val started = startedWall
        return if (timeScale != 1.0 && started != null) started + lengthMs else SessionText.endsAtWall(deadline, now, wall)
    }

    private fun clock(wall: Long) = SessionText.clock(wall, ZoneId.systemDefault(), DateFormat.is24HourFormat(this))

    companion object {
        // A poller is running in this process, so a stale heartbeat isn't proof that enforcement stopped.
        @Volatile
        var polling = false

        // The app in front as this watcher last saw it, for the limits watcher to count minutes without asking twice.
        @Volatile
        var foreground: String? = null

        // What the running session blocks, for the limits watcher: a covered app's minutes don't count.
        @Volatile
        var blocking: Set<String> = emptySet()

        // UsageEvents.Event.ACTIVITY_RESUMED (API 29) has the same value as MOVE_TO_FOREGROUND.
        private const val RESUMED = 1
    }
}

/** How often the locked-minutes row is written while a session runs. */
private const val ROW_EVERY_MS = 60_000L
