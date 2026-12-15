package com.lockin.android

import kotlinx.coroutines.channels.Channel

/**
 * How the session watcher paces itself. Screen on: a check every second (a blocked app is covered within about a
 * second). Screen off: no UsageStats checks at all; the watcher only wakes for what can't wait for the screen (the
 * heartbeat, the fuse running out, the end), and the screen coming back wakes it at once.
 */
object PollPlan {
    const val TICK_MS = 1_000L

    /** The shortest look-back, and the longest (after a long screen-off wait only the newest event matters). */
    const val MIN_LOOKBACK_MS = 2_000L
    const val MAX_LOOKBACK_MS = 10 * 60_000L

    /**
     * Where to start the UsageStats query at [wall]: back to the previous query (less half a second of overlap), so a
     * tick that runs late can't miss an app opened in between; at least [MIN_LOOKBACK_MS], at most [MAX_LOOKBACK_MS].
     * A clock moved back (previous query in the future) falls back to the minimum.
     */
    fun queryFrom(lastQueryWall: Long?, wall: Long): Long {
        if (lastQueryWall == null || lastQueryWall > wall) return wall - MIN_LOOKBACK_MS
        return (lastQueryWall - 500).coerceIn(wall - MAX_LOOKBACK_MS, wall - MIN_LOOKBACK_MS)
    }

    /** The block screen counts once each time it goes from hidden to shown. */
    fun newlyShown(wasShowing: Boolean, isShowing: Boolean): Boolean = !wasShowing && isShowing

    /** Ask UsageStats which app is in front only while someone can see the screen. */
    fun queryUsage(screenOn: Boolean): Boolean = screenOn

    /**
     * How long to wait after a tick that started at [now] (elapsedRealtime) and took [tickTookMs]. With the screen
     * off: until the next heartbeat, the fuse or the end, whichever is first, between 1 s and one heartbeat.
     */
    fun waitMs(screenOn: Boolean, tickTookMs: Long, now: Long, deadline: Long, fuseEnd: Long?, lastHeartbeat: Long): Long {
        if (screenOn) return TICK_MS - tickTookMs.coerceIn(0, TICK_MS)
        val untilHeartbeat = HEARTBEAT_MS - (now - lastHeartbeat)
        val untilFuse = fuseEnd?.let { it - now } ?: Long.MAX_VALUE
        return minOf(untilHeartbeat, deadline - now, untilFuse).coerceIn(TICK_MS, HEARTBEAT_MS)
    }
}

/**
 * Screen on or off, from ACTION_SCREEN_OFF / ACTION_SCREEN_ON / ACTION_USER_PRESENT. [wake] fires when the screen
 * comes back, so a paused watcher checks at once instead of finishing its wait.
 */
class ScreenGate(initiallyOn: Boolean) {
    @Volatile
    var on: Boolean = initiallyOn
        private set
    val wake = Channel<Unit>(Channel.CONFLATED)

    fun screenOff() {
        on = false
    }

    /** Screen on or unlocked. */
    fun screenOn() {
        on = true
        wake.trySend(Unit)
    }
}

/** Debug builds: what the watcher did this session, for the real-phone battery test. */
object PollStats {
    @Volatile var checks = 0
    @Volatile var screenOffWaits = 0
    @Volatile var screenOffMs = 0L
    // The limits watcher's own checks since it started (not reset by sessions).
    @Volatile var guardChecks = 0

    fun reset() {
        checks = 0
        screenOffWaits = 0
        screenOffMs = 0
    }

    fun line(): String = "usage checks this session: $checks · screen-off waits: $screenOffWaits (${screenOffMs / 1000} s)"
}
