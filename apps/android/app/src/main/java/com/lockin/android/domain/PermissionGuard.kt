package com.lockin.android.domain

/** Checked on every poll: which permission blocking needs has gone, if any. */
object PermissionGuard {
    const val USAGE = "usage"
    const val OVERLAY = "overlay"

    fun lost(usageAccess: Boolean, canDrawOverlays: Boolean): String? = when {
        !usageAccess -> USAGE
        !canDrawOverlays -> OVERLAY
        else -> null
    }

    fun name(which: String): String = if (which == USAGE) "usage access" else "display over other apps"
}
