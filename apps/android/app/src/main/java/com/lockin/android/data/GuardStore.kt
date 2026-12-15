package com.lockin.android.data

import android.content.Context
import android.os.SystemClock
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.lockin.android.Session
import com.lockin.android.SystemApps
import com.lockin.android.domain.DayClock
import com.lockin.android.domain.DayLedger
import com.lockin.android.domain.DayState
import com.lockin.android.domain.DayStep
import com.lockin.android.domain.GroupBook
import com.lockin.android.domain.Groups
import com.lockin.android.domain.GuardJson
import com.lockin.android.domain.LimitBook
import com.lockin.android.domain.LimitRule
import com.lockin.android.domain.Ledgers
import com.lockin.android.domain.Limits
import com.lockin.android.domain.PauseRules
import com.lockin.android.domain.PauseSettings
import com.lockin.android.domain.Schedule
import com.lockin.android.domain.ScheduleMath
import com.lockin.android.store
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import java.time.ZoneId

/** Limits, pause, schedules and what happened today outside sessions. Local only: none of it goes to Firebase. */
object GuardKeys {
    val BOOK = stringPreferencesKey("guard_limits")
    val PAUSE = stringPreferencesKey("guard_pause")
    val GROUPS = stringPreferencesKey("guard_groups")
    val DAY = stringPreferencesKey("guard_day")
    val LEDGERS = stringPreferencesKey("guard_ledgers")
    // "elapsed|wall|boot" while the watcher runs; removed when it stops on purpose.
    val HEARTBEAT = stringPreferencesKey("guard_heartbeat")
    val SCHEDULES = stringPreferencesKey("schedules")
    // Set on first run of this data; its absence after an install means the data is new or was cleared.
    val MARKER = booleanPreferencesKey("guard_marker")
    // The Monday (ISO date) of the last week the recap was posted for.
    val RECAP_WEEK = stringPreferencesKey("recap_week")
    val LAST_ALERT_DAY = stringPreferencesKey("guard_alert_day")
    val SCHEDULED_LAST = stringPreferencesKey("schedule_last_started")
}

fun Preferences.limitBook(): LimitBook? = Limits.decode(this[GuardKeys.BOOK])
fun Preferences.pauseSettings(): PauseSettings = PauseRules.decode(this[GuardKeys.PAUSE]) ?: PauseSettings()
fun Preferences.groupBook(): GroupBook = Groups.decode(this[GuardKeys.GROUPS])
fun Preferences.schedules(): List<Schedule> = ScheduleMath.decode(this[GuardKeys.SCHEDULES])
fun Preferences.ledgers(): List<DayLedger> = Ledgers.decode(this[GuardKeys.LEDGERS])
fun Preferences.dayState(): DayState? = this[GuardKeys.DAY]?.let { runCatching { GuardJson.decodeFromString<DayState>(it) }.getOrNull() }

/** Today's ledger as stored, or an empty one for [day]. */
fun Preferences.ledger(day: String): DayLedger = ledgers().firstOrNull { it.day == day } ?: DayLedger(day)

object GuardStore {

    /**
     * Moves the stored day on if midnight passed (or the phone restarted into a new day), rolling limits over.
     * Returns the step so callers can log jumps.
     */
    fun MutablePreferences.advanceDay(context: Context, elapsed: Long = SystemClock.elapsedRealtime(), wall: Long = System.currentTimeMillis()): DayStep {
        val step = DayClock.advance(dayState(), elapsed, wall, ZoneId.systemDefault(), Session.bootCount(context))
        this[GuardKeys.DAY] = GuardJson.encodeToString(step.state)
        val day = step.state.date
        val book = limitBook()
        if (book != null && book.day != day.toString()) {
            // Only forward: a book already on a later day (never expected) is left alone.
            if (java.time.LocalDate.parse(book.day).isBefore(day)) this[GuardKeys.BOOK] = Limits.encode(Limits.rollover(book, day))
        }
        // How many limits are on today, for the weekly recap.
        val today = limitBook()
        val ledger = ledger(day.toString())
        val count = today?.today?.size ?: 0
        if (ledger.limits != count && count > ledger.limits) putLedger(ledger.copy(limits = count))
        return step
    }

    fun MutablePreferences.putLedger(l: DayLedger) {
        this[GuardKeys.LEDGERS] = Ledgers.encode(Ledgers.upsert(ledgers(), l))
    }

    /** Set or remove (null) a limit. Tighter takes effect now, looser at midnight. */
    suspend fun setLimit(context: Context, target: String, rule: LimitRule?) = withContext(Dispatchers.IO) {
        val never = SystemApps.unblockable(context)
        context.store.edit { p ->
            val step = p.advanceDay(context)
            val book = p.limitBook() ?: Limits.empty(step.state.date)
            val cleaned = rule?.copy(members = rule.members - never)?.takeIf { it.members.isNotEmpty() }
            p[GuardKeys.BOOK] = Limits.encode(Limits.clean(Limits.set(book, target, cleaned), never))
            p.advanceDay(context)
        }
    }

    /** Pause changes take effect at once, on and off. */
    suspend fun setPause(context: Context, pkg: String, seconds: Int?) = withContext(Dispatchers.IO) {
        val never = SystemApps.unblockable(context)
        context.store.edit { p ->
            val s = p.pauseSettings()
            val apps = if (seconds == null || pkg in never) s.apps - pkg else s.apps + (pkg to seconds)
            p[GuardKeys.PAUSE] = PauseRules.encode(s.copy(apps = apps))
        }
    }

    suspend fun setCooldown(context: Context, minutes: Int) = withContext(Dispatchers.IO) {
        context.store.edit { p -> p[GuardKeys.PAUSE] = PauseRules.encode(p.pauseSettings().copy(cooldownMin = minutes)) }
    }

    suspend fun setGroupMembers(context: Context, group: String, members: Set<String>) = withContext(Dispatchers.IO) {
        context.store.edit { p ->
            val b = p.groupBook()
            p[GuardKeys.GROUPS] = Groups.encode(b.copy(members = b.members + (group to members)))
        }
    }

    suspend fun setSchedules(context: Context, list: List<Schedule>) = withContext(Dispatchers.IO) {
        context.store.edit { p -> p[GuardKeys.SCHEDULES] = ScheduleMath.encode(list) }
    }
}
