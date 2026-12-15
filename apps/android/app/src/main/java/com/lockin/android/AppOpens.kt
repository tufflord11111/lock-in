package com.lockin.android

import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** When the app counts as opened: the first time it shows, then each return after [AWAY_MS] or more away. */
class OpenRule {
    private var shown = false
    private var leftAt: Long? = null

    /** The app came to the front at [now] (elapsedRealtime): is that an opening? */
    fun start(now: Long): Boolean {
        val opened = !shown || leftAt.let { it != null && now - it >= AWAY_MS }
        shown = true
        leftAt = null
        return opened
    }

    fun stop(now: Long) {
        leftAt = now
    }

    companion object {
        const val AWAY_MS = 5 * 60_000L
    }
}

/** This process's openings, from MainActivity. Home's parrot says one line for each, once ([take]). */
object AppOpens {
    private val rule = OpenRule()
    private val _count = MutableStateFlow(0)
    val count: StateFlow<Int> = _count
    private var taken = 0

    fun onStart() {
        if (rule.start(SystemClock.elapsedRealtime())) _count.value++
    }

    fun onStop() = rule.stop(SystemClock.elapsedRealtime())

    /** True once per opening. */
    fun take(): Boolean {
        if (taken == _count.value) return false
        taken = _count.value
        return true
    }
}
