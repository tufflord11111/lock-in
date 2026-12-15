package com.lockin.android

import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import com.lockin.android.domain.AppSections
import com.lockin.android.domain.MeasuredWeek
import com.lockin.android.domain.UsageBucket
import com.lockin.android.domain.UsageMath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * "Show my real number" (first run): last week's phone time, added up once, on this phone, when asked. Only the total
 * and the three biggest apps are kept (OnboardingKeys.MEASURED). The You page adds up this week's the same way and
 * keeps nothing. Nothing is sent anywhere.
 */
object UsageWeek {
    /** Null without usage access, or when the phone doesn't have about a week of history. */
    suspend fun measure(context: Context, now: Long = System.currentTimeMillis()): MeasuredWeek? = withContext(Dispatchers.IO) {
        if (!Permissions.hasUsageAccess(context)) return@withContext null
        val usm = context.getSystemService(UsageStatsManager::class.java) ?: return@withContext null
        val (buckets, home, counted) = read(context, usm, now - UsageMath.WEEK_MS, now)
        UsageMath.week(buckets, now, counted, tools(context) + home)
    }

    /** The You page: phone time since Monday, minutes, added up each time it opens and not kept. Null: none to show. */
    suspend fun sinceMonday(context: Context, weekStart: Long, now: Long): Long? = withContext(Dispatchers.IO) {
        if (!Permissions.hasUsageAccess(context)) return@withContext null
        val usm = context.getSystemService(UsageStatsManager::class.java) ?: return@withContext null
        val (buckets, _, counted) = read(context, usm, weekStart, now)
        UsageMath.sinceMonday(buckets, weekStart, now, counted)
    }

    private data class Read(val buckets: List<UsageBucket>, val home: Set<String>, val counted: Set<String>)

    /** Android's daily totals, the home apps, and the apps that count: the ones with an icon, without the home screen. */
    private fun read(context: Context, usm: UsageStatsManager, from: Long, now: Long): Read {
        val stats = runCatching { usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, from, now) }.getOrNull().orEmpty()
        val home = homeApps(context)
        return Read(
            stats.map { UsageBucket(it.packageName, it.firstTimeStamp, it.lastTimeStamp, it.totalTimeInForeground) }, home,
            LaunchableApps.list(context).map { it.packageName }.filterTo(hashSetOf()) { it !in home },
        )
    }

    private fun tools(context: Context): Set<String> {
        val facts = LaunchableApps.facts(context)
        val never = SystemApps.unblockable(context)
        return UsageMath.tools(facts, AppSections.suggested(facts, LaunchableApps.browsers(context), never), never)
    }

    private fun homeApps(context: Context): Set<String> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        @Suppress("DEPRECATION")
        return runCatching { context.packageManager.queryIntentActivities(intent, 0).mapTo(hashSetOf()) { it.activityInfo.packageName } }.getOrDefault(emptySet())
    }
}
