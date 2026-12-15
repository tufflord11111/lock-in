package com.lockin.android.domain

import com.lockin.android.BuildConfig

/**
 * Apps Lock-In must never block: emergency calls and the user's way out always stay open. The phone supplies the
 * role holders it knows about (default dialer, SMS app, home, keyboard, Settings); these fixed packages are added
 * whatever the phone says, so a missing role lookup can never make the dialer blockable. Lock-In itself is in the set by
 * its real application id (BuildConfig.APPLICATION_ID), never a typed-out package name, so a package rename can't make
 * it block or cover itself.
 */
object Unblockable {
    val FIXED = setOf(
        "com.android.phone",
        "com.android.emergency",
        "com.android.server.telecom",
        "com.google.android.dialer",
        "com.android.dialer",
        "com.samsung.android.dialer",
        "com.android.settings",
        "com.android.systemui",
        "com.google.android.apps.messaging",
        "com.android.mms",
        "com.android.messaging",
        BuildConfig.APPLICATION_ID,
    )

    /** [fromPhone]: the default dialer, SMS app, launcher, keyboard and Settings packages, where known. */
    fun all(fromPhone: Collection<String?>): Set<String> = FIXED + fromPhone.filterNotNull().filter { it.isNotBlank() }

    fun isBlockable(pkg: String, unblockable: Set<String>): Boolean = pkg !in unblockable

    /** An old stored list, minus anything that may not be blocked. */
    fun clean(stored: Set<String>, unblockable: Set<String>): Set<String> = stored.filterTo(linkedSetOf()) { it !in unblockable }

    const val NOTE = "Phone, messages and settings can't be blocked. Emergency calls and your way out always stay open."
}
