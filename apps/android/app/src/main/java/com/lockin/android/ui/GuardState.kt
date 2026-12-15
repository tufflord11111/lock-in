package com.lockin.android.ui

import android.app.usage.UsageStatsManager
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.datastore.preferences.core.Preferences
import com.lockin.android.LaunchableApps
import com.lockin.android.Permissions
import com.lockin.android.SystemApps
import com.lockin.android.data.dayState
import com.lockin.android.data.groupBook
import com.lockin.android.data.ledger
import com.lockin.android.data.ledgers
import com.lockin.android.data.limitBook
import com.lockin.android.data.pauseSettings
import com.lockin.android.data.schedules
import com.lockin.android.domain.AppFacts
import com.lockin.android.domain.BrowserTip
import com.lockin.android.domain.GroupKind
import com.lockin.android.domain.Groups
import com.lockin.android.domain.LimitBook
import com.lockin.android.domain.Limits
import com.lockin.android.domain.Progress
import com.lockin.android.domain.Recap
import com.lockin.android.domain.ScheduleMath
import com.lockin.android.domain.SessionEntry
import com.lockin.android.domain.TodayModel
import com.lockin.android.domain.TodayView
import com.lockin.android.main.LimitItem
import com.lockin.android.main.groupItems
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/** Everything the limits, schedules, Today and recap screens read, from the store and the installed apps. */
class GuardUi(
    private val p: Preferences,
    private val wall: Long,
    private val zone: ZoneId,
    private val is24h: Boolean,
    private val labels: Map<String, String>,
    private val facts: List<AppFacts>,
    private val never: Set<String>,
    private val browser: String?,
    private val otherMinutes: Map<String, Long>,
) {
    val book: LimitBook? = p.limitBook()
    val pause = p.pauseSettings()
    val schedules = p.schedules().sortedBy { it.startMin }
    private val day = p.dayState()?.day ?: LocalDate.now(zone).toString()
    private val ledger = p.ledger(day)

    val groups: Map<GroupKind, Set<String>> = GroupKind.entries.associateWith { Groups.members(p.groupBook(), it, facts, never) }

    fun label(pkg: String): String = Groups.kindOf(pkg)?.label ?: labels[pkg] ?: pkg

    val nextLabel: String? = ScheduleMath.next(schedules, ZonedDateTime.now(zone))?.let { ScheduleMath.nextLabel(it, is24h) }

    fun groupItems(): List<LimitItem> = groupItems(groups, book?.today ?: emptyMap(), book?.tomorrow ?: emptyMap())

    fun appItems(): List<LimitItem> {
        val targets = ((book?.today?.keys ?: emptySet()) + (book?.tomorrow?.keys ?: emptySet()) + pause.apps.keys)
            .filter { Groups.kindOf(it) == null }
            .toSortedSet(compareBy { label(it).lowercase() })
        return targets.map { item(it) }
    }

    fun item(target: String) = LimitItem(target, label(target), book?.today?.get(target), book?.tomorrow?.get(target), pause.apps[target])

    fun membersOf(target: String): Set<String> = Groups.kindOf(target)?.let { groups[it] } ?: setOf(target)

    fun usedMin(target: String): Long = membersOf(target).sumOf { ledger.usageMs[it] ?: 0L } / 60_000

    /** "these sites still open in chrome. add chrome too if that's your loophole." */
    val browserTip: String? = run {
        val limited = (book?.let { Limits.tracked(it) } ?: emptySet()) + (book?.tomorrow?.values?.flatMap { it.members } ?: emptyList())
        BrowserTip.browserToName(limited, browser)?.let { BrowserTip.line(label(it)) }
    }

    fun today(log: List<SessionEntry>, blocklist: Set<String>): TodayModel {
        val start = Progress.dayStart(wall, zone)
        return TodayView.model(ledger, book, blocklist + pause.apps.keys, otherMinutes, log.filter { it.endedAt in start..wall })
    }

    fun lastWeek(log: List<SessionEntry>) = Recap.lastComplete(log, p.ledgers(), wall, zone)
}

@Composable
fun rememberGuardState(context: Context, p: Preferences, wall: Long, zone: ZoneId, is24h: Boolean): GuardUi {
    val labels by produceState(emptyMap<String, String>()) {
        value = withContext(Dispatchers.IO) { LaunchableApps.list(context).associate { it.packageName to it.label } }
    }
    val facts by produceState(emptyList<AppFacts>()) { value = withContext(Dispatchers.IO) { LaunchableApps.facts(context) } }
    val never = remember { SystemApps.unblockable(context) }
    val browser = remember { LaunchableApps.browser(context) }
    // Android's own minutes today, refreshed each minute, for watched apps without a limit.
    val minuteKey = wall / 60_000
    val other by produceState(emptyMap<String, Long>(), minuteKey) {
        value = withContext(Dispatchers.IO) { minutesToday(context, wall, zone) }
    }
    return GuardUi(p, wall, zone, is24h, labels, facts, never, browser, other)
}

private fun minutesToday(context: Context, wall: Long, zone: ZoneId): Map<String, Long> {
    if (!Permissions.hasUsageAccess(context)) return emptyMap()
    return runCatching {
        context.getSystemService(UsageStatsManager::class.java)
            .queryAndAggregateUsageStats(Progress.dayStart(wall, zone), wall)
            .mapValues { it.value.totalTimeInForeground / 60_000 }
    }.getOrDefault(emptyMap())
}
