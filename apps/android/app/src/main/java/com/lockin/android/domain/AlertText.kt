package com.lockin.android.domain

/** The "session-alerts" notification for a session that broke or couldn't be confirmed. */
data class Alert(val title: String, val text: String, val fix: Fix) {
    /** What the alert's button opens, if it has one. */
    enum class Fix(val label: String?) {
        PhoneSettings("Fix phone settings"),
        UsageAccess("Turn it back on"),
        Overlay("Turn it back on"),
        None(null),
    }
    val fixable: Boolean get() = fix != Fix.None
}

object AlertText {

    // Mirrors GapRules' reasons; kept as strings so this file stays free of the engine.
    private const val RESTRICTED = "restricted"
    private const val KILLED = "killed"
    private const val NO_RESTART = "reboot-no-restart"
    private const val CLOCK_SUSPECT = "reboot-clock-suspect"

    /**
     * [creditedMs] is what still counts. [at] is when Lock-In last knew it was running, already formatted.
     * [forceStop] is a stop the exit history pins on the user (Settings → Force stop), as opposed to the phone.
     * Null for reasons that aren't a break.
     */
    fun forBreak(reason: String, creditedMs: Long, at: String, forceStop: Boolean): Alert? {
        val minutes = wholeMinutes(creditedMs)
        return when (reason) {
            RESTRICTED -> broken("Your phone's battery settings stopped Lock-In at $at. ${counts(minutes, "before that")}")
            KILLED -> broken(
                if (forceStop) "Lock-In was force-stopped at $at. ${counts(minutes, "before that")}"
                else "Your phone stopped Lock-In at $at. ${counts(minutes, "before that")}",
            )
            NO_RESTART -> broken("Your phone restarted and Lock-In couldn't start again. ${counts(minutes, "before the restart")}")
            CLOCK_SUSPECT -> Alert(
                "We couldn't confirm your session",
                "Your phone restarted and its clock was set by hand, so we can't tell how long it was off. " +
                    when (minutes) {
                        0L -> "None of this session counts."
                        1L -> "The 1 minute before the restart counts; the rest doesn't."
                        else -> "The $minutes minutes before the restart count; the rest doesn't."
                    },
                fix = Alert.Fix.None,
            )
            else -> null
        }
    }

    private fun broken(text: String) = Alert("Your session broke", text, Alert.Fix.PhoneSettings)

    /** A permission was turned off mid-session ([which]: PermissionGuard.USAGE or OVERLAY). */
    fun forPermission(which: String, creditedMs: Long, at: String): Alert = Alert(
        "Your session broke",
        "${PermissionGuard.name(which).replaceFirstChar { it.uppercaseChar() }} was turned off at $at. ${counts(wholeMinutes(creditedMs), "before that")}",
        if (which == PermissionGuard.USAGE) Alert.Fix.UsageAccess else Alert.Fix.Overlay,
    )

    private fun counts(minutes: Long, before: String): String = when (minutes) {
        0L -> "It stopped before a full minute counted."
        1L -> "The 1 minute $before still counts."
        else -> "The $minutes minutes $before still count."
    }
}
