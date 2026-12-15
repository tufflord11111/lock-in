package com.lockin.android.domain

/**
 * Demo mode, for recording the app. DEBUG BUILDS ONLY: [active] is false whenever the build isn't debug, whatever the
 * switch says. The 25-minute session really lasts [REAL_SESSION_MS] and the fuse [REAL_FUSE_MS], while every
 * screen still shows 25 minutes and 5 minutes, counting down at the matching faster pace.
 */
object DemoMode {
    const val REAL_SESSION_MS = 2 * 60_000L
    const val REAL_FUSE_MS = 30_000L

    fun active(debugBuild: Boolean, switchOn: Boolean): Boolean = debugBuild && switchOn

    /** How long the session really runs. Only the 25-minute session is shortened. */
    fun realSessionMs(shownMs: Long, active: Boolean): Long =
        if (active && shownMs == SessionLength.Classic.ms) REAL_SESSION_MS else shownMs

    fun realFuseMs(shownMs: Long, active: Boolean): Long = if (active) REAL_FUSE_MS else shownMs

    /** Shown time per real millisecond (1 outside demo mode). */
    fun scale(shownMs: Long, realMs: Long): Double = if (realMs <= 0) 1.0 else shownMs.toDouble() / realMs

    /** A real duration as the screens show it. */
    fun shown(realMs: Long, scale: Double): Long = (realMs * scale).toLong()

    /**
     * What a countdown may show: never below 0 and never above [capMs], the session's (or fuse's) own length. The
     * screen's clock can lag a tick behind the start, and demo mode multiplies that lag, so without the cap a fresh
     * 25-minute session could read 25:05.
     */
    fun shownCapped(realMs: Long, scale: Double, capMs: Long): Long = shown(realMs.coerceAtLeast(0), scale).coerceIn(0, capMs)
}
