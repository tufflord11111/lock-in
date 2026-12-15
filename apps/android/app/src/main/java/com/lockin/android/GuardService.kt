package com.lockin.android

import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.datastore.preferences.core.edit
import com.lockin.android.data.AppKeys
import com.lockin.android.data.GuardKeys
import com.lockin.android.data.GuardStore.advanceDay
import com.lockin.android.data.GuardStore.putLedger
import com.lockin.android.data.ledger
import com.lockin.android.data.limitBook
import com.lockin.android.data.pauseSettings
import com.lockin.android.domain.DayLedger
import com.lockin.android.domain.GuardPlan
import com.lockin.android.domain.LimitBook
import com.lockin.android.domain.LimitText
import com.lockin.android.domain.Ledgers
import com.lockin.android.domain.Limits
import com.lockin.android.domain.Notice
import com.lockin.android.domain.PauseRules
import com.lockin.android.domain.PauseSettings
import com.lockin.android.domain.PermissionGuard
import com.lockin.android.domain.Groups
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The limits watcher: a specialUse foreground service that runs outside sessions only while a daily limit or a pause
 * is set. Screen on, it checks the app in front once a second (like the session watcher), counts minutes in limited
 * apps on elapsedRealtime, and covers an app whose limit is used up, or pauses before a paused app opens. Screen off,
 * it makes no UsageStats queries. During a session it only counts minutes: the session decides what's covered.
 */
class GuardService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var loop: Job? = null
    private lateinit var overlay: GuardOverlay
    private lateinit var screen: ScreenGate
    private var book: LimitBook? = null
    private var pause = PauseSettings()
    private var ledger: DayLedger? = null
    private var dayEnd = Long.MAX_VALUE
    private var showParrot = true
    private var blocklist: Set<String> = emptySet()
    private var never: Set<String> = emptySet()
    // "open anyway": elapsedRealtime per app, for the cooldown.
    private val openedAnyway = HashMap<String, Long>()
    private var focus: AudioFocusRequest? = null
    private var shownText: String? = null

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> screen.screenOff()
                Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> screen.screenOn()
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        overlay = GuardOverlay(this)
        screen = ScreenGate(getSystemService(PowerManager::class.java).isInteractive)
        ContextCompat.registerReceiver(
            this, screenReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Foreground at once, inside Android's 5 s window. Never block the main thread here.
        Notifications.createChannels(this)
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        ServiceCompat.startForeground(this, Notifications.GUARD_ID, Notifications.guard(this, null), type)
        running = true
        if (loop?.isActive != true) loop = scope.launch { run() }
        return START_STICKY
    }

    private suspend fun run() {
        // A restart after the process died (START_STICKY): an unwatched stretch is recorded before a new heartbeat hides it.
        Guard.checkGap(this, fromService = true)
        never = SystemApps.refresh(this)
        Guard.markLimits(this, true)
        val usm = getSystemService(UsageStatsManager::class.java)
        val event = UsageEvents.Event()
        var foreground: String? = null
        var lastQueryWall: Long? = null
        var lastTick = SystemClock.elapsedRealtime()
        var lastSave = 0L
        var lastHeartbeat = 0L
        var dirty = false
        // Paused but not stopped, since (event time): on screen in picture-in-picture or split screen.
        val pausedSince = HashMap<String, Long>()
        reload()
        Log.i(TAG, "guard start limits=${book?.today?.size ?: 0} pauses=${pause.apps.size}")

        while (scope.isActive) {
            val now = SystemClock.elapsedRealtime()
            val wall = System.currentTimeMillis()
            val delta = (now - lastTick).coerceIn(0, 5_000)
            lastTick = now

            // Midnight, a restart into a new day, or a moved clock.
            if (now >= dayEnd || lastHeartbeat == 0L) {
                saveLedger()
                reload()
            }
            if (!GuardPlan.shouldWatch(book, pause)) {
                stop("nothing set")
                return
            }
            val lost = PermissionGuard.lost(Permissions.hasUsageAccess(this), android.provider.Settings.canDrawOverlays(this))
            if (lost != null) {
                Guard.recordBreak(this, Ledgers.BREAK_PERMISSION, null)
                stop("permission removed: $lost")
                return
            }

            val inSession = BlockerService.polling
            val l = ledger ?: DayLedger(book?.day ?: "")
            var led = l
            val tracked = (book?.let { Limits.tracked(it) } ?: emptySet()) + pause.apps.keys + blocklist
            var opened: String? = null

            if (screen.on) {
                if (inSession) {
                    // The session watcher asks; reuse what it saw instead of asking twice.
                    val seen = BlockerService.foreground
                    if (seen != null && seen != foreground) {
                        foreground = seen
                        if (seen in tracked) led = Ledgers.open(led, seen)
                    }
                } else {
                    PollStats.guardChecks++
                    val events = usm.queryEvents(PollPlan.queryFrom(lastQueryWall, wall), wall)
                    lastQueryWall = wall
                    while (events.hasNextEvent()) {
                        events.getNextEvent(event)
                        val pkg = event.packageName ?: continue
                        when (event.eventType) {
                            RESUMED -> {
                                pausedSince.remove(pkg)
                                if (pkg != foreground) {
                                    foreground = pkg
                                    if (pkg in tracked) led = Ledgers.open(led, pkg)
                                    opened = pkg
                                }
                            }
                            PAUSED -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) pausedSince[pkg] = event.timeStamp
                            STOPPED, DESTROYED -> pausedSince.remove(pkg)
                        }
                    }
                }

                // Minutes: the app in front, unless something of ours covers it.
                val fg = foreground
                val covered = overlay.isShowing || (inSession && fg in BlockerService.blocking)
                if (fg != null && !covered && delta > 0) led = count(led, fg, delta)
                // On screen without being in front (picture-in-picture): counts too, after 2 s, so a normal switch doesn't.
                for ((pkg, since) in pausedSince) {
                    if (pkg != fg && wall - since > 2_000 && delta > 0) led = count(led, pkg, delta)
                }
            }
            if (led != l) {
                ledger = led
                dirty = true
            }

            if (!inSession && screen.on) cover(foreground, opened, wall, pausedSince)
            else if (overlay.isShowing) overlay.hide()

            if (dirty && now - lastSave >= 15_000) {
                saveLedger()
                lastSave = now
                dirty = false
            }
            if (now - lastHeartbeat >= HEARTBEAT_MS) {
                Guard.heartbeat(this, now, wall)
                lastHeartbeat = now
                // Another device's session, if a push didn't get through.
                com.lockin.android.cloud.SessionSync.tick(this)
            }
            updateNotification()

            if (screen.on) {
                delay(PollPlan.TICK_MS - (SystemClock.elapsedRealtime() - now).coerceIn(0, PollPlan.TICK_MS))
            } else {
                screen.wake.tryReceive()
                if (!screen.on) withTimeoutOrNull((dayEnd - now).coerceIn(PollPlan.TICK_MS, HEARTBEAT_MS)) { screen.wake.receive() }
                // Back on: count from now, not across the dark stretch.
                lastTick = SystemClock.elapsedRealtime()
            }
        }
    }

    /** Adds [ms] to [pkg]'s minutes and posts the heads-ups it crosses. */
    private fun count(l: DayLedger, pkg: String, ms: Long): DayLedger {
        val b = book ?: return l
        if (pkg !in Limits.tracked(b)) return l
        val after = Ledgers.add(l.usageMs, pkg, ms)
        var out = l.copy(usageMs = after)
        for ((target, rule) in b.today) {
            if (pkg !in rule.members) continue
            for (n in Limits.notices(rule, Limits.usedMs(rule, l.usageMs), Limits.usedMs(rule, after))) {
                val key = "$target|$n"
                if (key in out.notified) continue
                out = out.copy(notified = out.notified + key)
                val name = name(target)
                Notifications.limitHeadsUp(
                    this, target,
                    if (n == Notice.Half) LimitText.half(name, Limits.usedMs(rule, after) / 60_000, rule.minutes) else LimitText.fiveLeft(name),
                )
            }
        }
        return out
    }

    /** What to put over the app in front: a used-up limit's screen, the pause, or nothing. */
    private fun cover(fg: String?, opened: String?, wall: Long, pausedSince: Map<String, Long>) {
        val b = book
        val usage = ledger?.usageMs ?: emptyMap()
        // Billing: an account the server says isn't entitled keeps its limits (the notebook is safe) but they don't
        // cover apps until it is again. Unknown (not read yet, offline) keeps covering: only a known "no" pauses them.
        val lapsed = com.lockin.android.billing.Billing.access() == com.lockin.android.billing.Access.NotEntitled
        val used = if (lapsed || fg == null || fg == packageName || fg in never) null else b?.let { Limits.exhaustedFor(fg, it, usage) }
        if (fg == null) {
            // Nothing new seen yet.
        } else if (fg == packageName || fg in never) {
            // Home, Lock-In itself, phone or settings: nothing covers them, and a pause left this way was won.
            if (overlay.isShowing) leftPause()
        } else if (used != null) {
            val (target, rule) = used
            overlay.showLimit(fg, LimitText.reached(rule.minutes, name(target)), showParrot)
        } else {
            val shown = overlay.shown
            if (shown != null && shown.pkg != fg) leftPause()
            if (opened == fg && PauseRules.shouldPause(fg, pause, openedAnyway[fg], SystemClock.elapsedRealtime())) {
                val label = LaunchableApps.label(this, fg)
                val n = ledger?.opens?.get(fg) ?: 1
                overlay.showPause(
                    fg, PauseRules.opensLine(label, n), pause.apps[fg] ?: 6, showParrot,
                    onNotNow = {
                        overlay.hide()
                        won()
                    },
                    onOpenAnyway = {
                        openedAnyway[fg] = SystemClock.elapsedRealtime()
                        overlay.hide()
                    },
                )
            }
        }
        // Picture-in-picture: a used-up app still playing on screen. It can't be closed from here; taking audio focus
        // makes well-behaved players pause.
        val pip = if (b == null) null else pausedSince.keys.firstOrNull { it != fg && wall - (pausedSince[it] ?: wall) > 2_000 && Limits.exhaustedFor(it, b, usage) != null }
        if (pip != null) holdFocus(pip) else releaseFocus()
    }

    /** The pause went away without "open anyway": that's a pause won. */
    private fun leftPause() {
        val s = overlay.shown
        overlay.hide()
        if (s is GuardOverlay.Shown.Pause) won()
    }

    private fun won() {
        ledger = ledger?.let { it.copy(pausesWon = it.pausesWon + 1) }
        scope.launch { saveLedger() }
    }

    private fun holdFocus(pkg: String) {
        val am = getSystemService(AudioManager::class.java)
        val req = focus ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setOnAudioFocusChangeListener { change -> if (change < 0) focus = null }
            .build()
        if (focus == null) {
            val r = am.requestAudioFocus(req)
            Log.i(TAG, "guard pip pkg=$pkg audio focus=$r")
            if (r == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) focus = req
        }
    }

    private fun releaseFocus() {
        focus?.let { getSystemService(AudioManager::class.java).abandonAudioFocusRequest(it) }
        focus = null
    }

    private fun name(target: String): String =
        Groups.kindOf(target)?.label ?: LaunchableApps.label(this, target)

    private suspend fun reload() {
        var endElapsed = Long.MAX_VALUE
        var day = ""
        store.edit { p ->
            val step = p.advanceDay(this)
            if (step.jumpMs != null || step.note != null) Log.w(TAG, "guard day ${step.state.day} jump=${step.jumpMs} ${step.note ?: ""}")
            endElapsed = step.state.endElapsed
            day = step.state.day
        }
        val p = store.data.first()
        book = p.limitBook()?.let { Limits.clean(it, never) }
        pause = PauseRules.clean(p.pauseSettings(), never)
        ledger = p.ledger(day)
        dayEnd = endElapsed
        showParrot = p[AppKeys.SHOW_PARROT] ?: true
        blocklist = p[Keys.BLOCKLIST] ?: emptySet()
    }

    /** Settings changed in the app: pick them up without waiting for midnight. */
    private suspend fun refresh() {
        val p = store.data.first()
        book = p.limitBook()?.let { Limits.clean(it, never) }
        pause = PauseRules.clean(p.pauseSettings(), never)
        showParrot = p[AppKeys.SHOW_PARROT] ?: true
        blocklist = p[Keys.BLOCKLIST] ?: emptySet()
    }

    private suspend fun saveLedger() {
        val l = ledger ?: return
        store.edit { p ->
            // Keep counts recorded elsewhere (a break noted by the app) and ours, whichever is larger.
            val stored = p.ledger(l.day)
            p.putLedger(
                l.copy(
                    broken = (stored.broken + l.broken).distinctBy { it.reason },
                    limits = maxOf(stored.limits, l.limits),
                    pausesWon = maxOf(stored.pausesWon, l.pausesWon),
                ),
            )
        }
    }

    private fun updateNotification() {
        val line = GuardPlan.endingLine(book, pause) { name(it) }
        if (line == shownText) return
        shownText = line
        getSystemService(android.app.NotificationManager::class.java).notify(Notifications.GUARD_ID, Notifications.guard(this, line))
    }

    private suspend fun stop(reason: String) {
        Log.i(TAG, "guard stop: $reason (checks ${PollStats.guardChecks})")
        overlay.hide()
        releaseFocus()
        saveLedger()
        Guard.clearHeartbeat(this)
        Guard.markLimits(this, GuardPlan.shouldWatch(book, pause))
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        running = false
        runCatching { unregisterReceiver(screenReceiver) }
        overlay.hide()
        releaseFocus()
        scope.cancel()
        super.onDestroy()
    }

    init {
        instance = this
    }

    companion object {
        @Volatile
        var running = false

        @Volatile
        private var instance: GuardService? = null

        private const val RESUMED = 1
        private const val PAUSED = 2
        // UsageEvents.Event.ACTIVITY_STOPPED and ACTIVITY_DESTROYED (API 29).
        private const val STOPPED = 23
        private const val DESTROYED = 24

        /** The app changed a limit or a pause: the running watcher reads it now. */
        fun settingsChanged() {
            val s = instance ?: return
            if (running) s.scope.launch { s.refresh() }
        }
    }
}
