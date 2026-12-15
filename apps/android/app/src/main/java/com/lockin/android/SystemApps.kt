package com.lockin.android

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.provider.Telephony
import android.telecom.TelecomManager
import com.lockin.android.domain.Unblockable

/** This phone's own emergency and system apps, by role, for [Unblockable]. */
object SystemApps {

    @Volatile private var cached: Set<String>? = null

    fun unblockable(context: Context): Set<String> = cached ?: compute(context).also { cached = it }

    /** Roles can change (a new default SMS app), so the service refreshes this at each session start. */
    fun refresh(context: Context): Set<String> = compute(context).also { cached = it }

    private fun compute(context: Context): Set<String> {
        val pm = context.packageManager
        fun resolve(intent: Intent): String? = runCatching {
            pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
        }.getOrNull()?.takeIf { it != "android" }
        val dialer = runCatching { context.getSystemService(TelecomManager::class.java)?.defaultDialerPackage }.getOrNull()
        val sms = runCatching { Telephony.Sms.getDefaultSmsPackage(context) }.getOrNull()
        val home = resolve(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME))
        val settings = resolve(Intent(Settings.ACTION_SETTINGS))
        val dial = resolve(Intent(Intent.ACTION_DIAL, Uri.parse("tel:112")))
        val ime = runCatching {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)?.substringBefore('/')
        }.getOrNull()
        return Unblockable.all(listOf(dialer, sms, home, settings, dial, ime, context.packageName))
    }
}
