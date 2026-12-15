package com.lockin.android

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import com.lockin.android.domain.AppOrder
import com.lockin.android.domain.PickableApp

data class LaunchableApp(val packageName: String, val label: String)

object LaunchableApps {

    /** Visible to us only through the MAIN/LAUNCHER <queries> entry; no QUERY_ALL_PACKAGES. */
    fun list(context: Context): List<LaunchableApp> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val infos = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, 0)
        }
        return infos
            .map { LaunchableApp(it.activityInfo.packageName, it.loadLabel(pm).toString()) }
            .filter { it.packageName != context.packageName }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }
    }

    /** The picker's list: common picks first, then by name. */
    fun pickable(context: Context): List<PickableApp> {
        val never = SystemApps.unblockable(context)
        return AppOrder.sort(list(context).filter { it.packageName !in never }.map { PickableApp(it.packageName, it.label) })
    }

    /** The launcher icon, or null if the app has gone. */
    fun icon(context: Context, packageName: String): ImageBitmap? = runCatching {
        context.packageManager.getApplicationIcon(packageName).toBitmap(96, 96).asImageBitmap()
    }.getOrNull()

    /** Category and game flag of each launchable app, for the ready-made groups. */
    fun facts(context: Context): List<com.lockin.android.domain.AppFacts> {
        val pm = context.packageManager
        return list(context).mapNotNull { a ->
            runCatching {
                val info = pm.getApplicationInfo(a.packageName, 0)
                @Suppress("DEPRECATION")
                val game = info.flags and android.content.pm.ApplicationInfo.FLAG_IS_GAME != 0
                com.lockin.android.domain.AppFacts(a.packageName, info.category, game, system = info.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0)
            }.getOrNull()
        }
    }

    /** The phone's default browser, or the first one installed. */
    fun browser(context: Context): String? {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://example.com")).addCategory(Intent.CATEGORY_BROWSABLE)
        val default = runCatching { pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName }.getOrNull()
        if (default != null && default != "android") return default
        @Suppress("DEPRECATION")
        return runCatching { pm.queryIntentActivities(intent, 0).firstOrNull()?.activityInfo?.packageName }.getOrNull()
    }

    /** Every installed browser (the BROWSABLE https <queries> entry), for the picker's "Suggested". */
    fun browsers(context: Context): Set<String> {
        val intent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://example.com")).addCategory(Intent.CATEGORY_BROWSABLE)
        @Suppress("DEPRECATION")
        return runCatching { context.packageManager.queryIntentActivities(intent, PackageManager.MATCH_ALL).mapTo(hashSetOf()) { it.activityInfo.packageName } }
            .getOrDefault(emptySet()) - "android"
    }

    fun label(context: Context, packageName: String): String = runCatching {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
    }.getOrDefault(packageName)
}
