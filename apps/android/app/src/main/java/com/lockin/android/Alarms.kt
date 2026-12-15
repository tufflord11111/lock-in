package com.lockin.android

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.text.format.DateFormat
import android.util.Log
import androidx.datastore.preferences.core.edit
import com.lockin.android.data.GuardKeys
import com.lockin.android.data.ledgers
import com.lockin.android.data.schedules
import com.lockin.android.data.accountLog
import com.lockin.android.data.sessionLog
import com.lockin.android.domain.Recap
import com.lockin.android.domain.ScheduleMath
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.TemporalAdjusters

/**
 * Scheduled sessions and the Monday recap. A schedule's start is an alarm-clock alarm when "alarms & reminders" is
 * allowed: that wakes the phone on time and is one of the few things Android 12+ lets start a foreground service from
 * the background. Without it, an inexact alarm posts "your 9:00 session is ready — tap to start" instead.
 */
object Alarms {
    const val FIRE = "com.lockin.android.SCHEDULE_FIRE"
    const val READY = "com.lockin.android.SCHEDULE_READY"
    const val RECAP = "com.lockin.android.RECAP"
    const val TRIAL = "com.lockin.android.TRIAL"
    private const val EXTRA_START = "start"
    private const val ENDING_MS = 4_000L

    fun canExact(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S || context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    /** Android 12+: "Alarms & reminders" is the user's to give. Before that, alarms are always exact and there's no page. */
    val asksExact: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    /** Lock-In's own "Alarms & reminders" page in Settings. */
    fun openExactSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) runCatching {
            context.startActivity(
                android.content.Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, android.net.Uri.parse("package:${context.packageName}")),
            )
        }
    }

    /** Registers the next scheduled start and the next recap. Called after every change, at boot and on clock changes. */
    suspend fun register(context: Context) {
        val p = context.store.data.first()
        val am = context.getSystemService(AlarmManager::class.java)
        val zone = ZoneId.systemDefault()
        val now = ZonedDateTime.now(zone)
        val next = ScheduleMath.next(p.schedules(), now)
        val fire = pending(context, FIRE, 20)
        val ready = pending(context, READY, 21)
        am.cancel(fire)
        am.cancel(ready)
        if (next != null) {
            if (canExact(context)) {
                val show = PendingIntent.getActivity(context, 22, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
                am.setAlarmClock(AlarmManager.AlarmClockInfo(next.startMs, show), pending(context, FIRE, 20, next.startMs))
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.startMs, pending(context, READY, 21, next.startMs))
            }
        }
        Log.i(TAG, "alarms: next session ${next?.start} exact=${canExact(context)}")
        // Monday 9:00, give or take half an hour: no exact alarm needed.
        val monday = now.toLocalDate().with(TemporalAdjusters.next(DayOfWeek.MONDAY)).atTime(LocalTime.of(9, 0)).atZone(zone)
        val thisMonday = now.toLocalDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).atTime(LocalTime.of(9, 0)).atZone(zone)
        val at = if (thisMonday.isAfter(now)) thisMonday else monday
        am.setWindow(AlarmManager.RTC_WAKEUP, at.toInstant().toEpochMilli(), 30 * 60_000L, pending(context, RECAP, 23))
    }

    /** The day-5 reminder at [at], or none ([at] null). Inexact: within the hour is fine for a reminder. */
    fun setTrialReminder(context: Context, at: Long?) {
        val am = context.getSystemService(AlarmManager::class.java)
        val p = pending(context, TRIAL, 24)
        if (at == null) am.cancel(p) else am.setWindow(AlarmManager.RTC_WAKEUP, at, 60 * 60_000L, p)
    }

    /**
     * The reminder alarm: asks the server again, and reminds only if the free week is still running and this week's
     * reminder hasn't been posted. The price is Play's, fresh when Play answers in time, else the last one it listed.
     */
    suspend fun trialReminder(context: Context) {
        val e = com.lockin.android.billing.Billing.refresh(context).getOrNull() ?: return
        val end = e.trialEndsAt ?: return
        if (!e.active || e.status != "trial" || System.currentTimeMillis() >= end) return
        val p = context.store.data.first()
        if (p[com.lockin.android.data.AppKeys.TRIAL_REMINDED] == end) return
        val live = runCatching {
            kotlinx.coroutines.withTimeoutOrNull(5_000) { com.lockin.android.billing.Billing.repo.value?.refreshOffers() }
        }.getOrNull()
        val fresh = live?.let { com.lockin.android.billing.PlanPrices.encode(it) }
        if (fresh != null) context.store.edit { it[com.lockin.android.data.AppKeys.PLAN_PRICES] = fresh }
        val price = com.lockin.android.billing.PlanPrices.of(fresh ?: p[com.lockin.android.data.AppKeys.PLAN_PRICES], e.plan)
        val r = com.lockin.android.billing.TrialReminder
        val minutes = com.lockin.android.domain.FinishA.totalMinutes(p.sessionLog())
        Notifications.trialReminder(context, r.text(r.endDate(end), e.plan, price, minutes))
        context.store.edit { it[com.lockin.android.data.AppKeys.TRIAL_REMINDED] = end }
    }

    private fun pending(context: Context, action: String, code: Int, start: Long? = null): PendingIntent {
        val intent = Intent(context, AlarmReceiver::class.java).setAction(action)
        if (start != null) intent.putExtra(EXTRA_START, start)
        return PendingIntent.getBroadcast(context, code, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    /**
     * The preferences once a session ending at this very moment is over: one schedule can start when another ends (the
     * morning lock at the wake-up time), and the watcher takes a second or two to finish. A session with longer left is
     * not waited for.
     */
    private suspend fun awaitEnding(context: Context): androidx.datastore.preferences.core.Preferences {
        val p = context.store.data.first()
        val deadline = p[Keys.DEADLINE] ?: return p
        val left = deadline - android.os.SystemClock.elapsedRealtime()
        if (p[Keys.BOOT_COUNT] != Session.bootCount(context) || left > ENDING_MS) return p
        val ended = kotlinx.coroutines.withTimeoutOrNull(left.coerceAtLeast(0) + 2_000) { context.store.data.first { it[Keys.DEADLINE] != deadline } } != null
        // The watcher was held up (a sleeping phone): the time is up all the same.
        if (!ended && p[Keys.FUSE_END] == null && android.os.SystemClock.elapsedRealtime() >= deadline) Session.complete(context)
        kotlinx.coroutines.delay(1_000) // the watcher's service stops before a new one starts
        return context.store.data.first()
    }

    /**
     * A schedule's start: run it now as a normal session if one isn't running, the permissions are there and at least
     * 5 min are left. Otherwise, or if Android won't let the service start, the "tap to start" notification.
     */
    suspend fun fire(context: Context, exact: Boolean) {
        val p = awaitEnding(context)
        val zone = ZoneId.systemDefault()
        val occ = ScheduleMath.current(p.schedules(), ZonedDateTime.now(zone))
        if (occ == null) {
            Log.i(TAG, "schedule fire: nothing current")
            return
        }
        val key = "${occ.scheduleId}|${occ.startMs}"
        if (p[GuardKeys.SCHEDULED_LAST] == key) return
        val run = ScheduleMath.runMs(occ, System.currentTimeMillis())
        if (run == null || p[Keys.DEADLINE] != null) {
            Log.i(TAG, "schedule fire: skipped (left=$run, session running=${p[Keys.DEADLINE] != null})")
            return
        }
        context.store.edit { it[GuardKeys.SCHEDULED_LAST] = key }
        val is24h = DateFormat.is24HourFormat(context)
        if (!exact || !Permissions.check(context).canBlock) {
            Notifications.scheduleReady(context, ScheduleMath.readyLine(occ, is24h))
            return
        }
        // Schedules are Pro. Confirmed not entitled: nothing (no nagging). Couldn't
        // check: the "tap to start" notification, whose tap asks again in the app.
        if (!com.lockin.android.billing.Billing.hasPro(context)) {
            val a = com.lockin.android.billing.Billing.access()
            Log.i(TAG, "schedule fire: no access ($a)")
            if (a == com.lockin.android.billing.Access.Unknown) Notifications.scheduleReady(context, ScheduleMath.readyLine(occ, is24h))
            return
        }
        val started = try {
            Session.start(context, run, kind = com.lockin.android.cloud.SharedSession.SCHEDULED, schedule = com.lockin.android.domain.ScheduleNames.code(occ.scheduleId))
        } catch (e: IllegalStateException) {
            // ForegroundServiceStartNotAllowedException: the session was stored but can't be enforced. Undo it.
            Log.w(TAG, "schedule fire: service start refused", e)
            Session.clear(context)
            false
        }
        Log.i(TAG, "schedule fire: started=$started runMs=$run")
        if (!started) Notifications.scheduleReady(context, ScheduleMath.readyLine(occ, is24h))
    }

    /** From the "tap to start" notification: the session for the schedule that's on now, if 5 min or more are left. */
    suspend fun startFromTap(context: Context): Boolean {
        val p = context.store.data.first()
        if (p[Keys.DEADLINE] != null) return false
        val occ = ScheduleMath.current(p.schedules(), ZonedDateTime.now(ZoneId.systemDefault())) ?: return false
        val run = ScheduleMath.runMs(occ, System.currentTimeMillis()) ?: return false
        if (!com.lockin.android.billing.Billing.hasPro(context)) return false
        Notifications.cancelScheduleReady(context)
        return Session.start(context, run, kind = com.lockin.android.cloud.SharedSession.SCHEDULED, schedule = com.lockin.android.domain.ScheduleNames.code(occ.scheduleId))
    }

    suspend fun recap(context: Context) {
        val p = context.store.data.first()
        val zone = ZoneId.systemDefault()
        val week = Recap.lastWeekStart(java.time.LocalDate.now(zone))
        if (p[GuardKeys.RECAP_WEEK] == week.toString()) return
        // The week is Pro.
        if (com.lockin.android.billing.Billing.knownFree(context)) return
        val r = Recap.week(p.accountLog(), p.ledgers(), week, zone)
        context.store.edit { it[GuardKeys.RECAP_WEEK] = week.toString() }
        if (!r.empty) Notifications.recap(context, Recap.notificationLine(r))
    }
}

/** Alarm fires, and the clock, time zone, boot and update broadcasts that move or clear alarms. */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                when (intent.action) {
                    Alarms.FIRE -> Alarms.fire(context, exact = true)
                    Alarms.READY -> Alarms.fire(context, exact = false)
                    Alarms.RECAP -> Alarms.recap(context)
                    Alarms.TRIAL -> Alarms.trialReminder(context)
                    Intent.ACTION_MY_PACKAGE_REPLACED -> {
                        // An update mid-session killed the service with the process: bring it back, then the limits.
                        BootReceiver.resumeSession(context, "update")
                        Guard.ensure(context, "update")
                        // The new process has no listener yet: a session another device started meanwhile. SessionSync.tick
                        // below skips while the account isn't loaded, so ask once here, as boot does.
                        runCatching { com.lockin.android.cloud.SessionSync.catchUp(context, "update", timeoutMs = 4_000) }
                            .onFailure { Log.w(TAG, "update catch-up failed", it) }
                    }
                }
                Alarms.register(context)
                // A schedule fired (or the clock moved): the widget's "Next" and its session state follow.
                QuickWidget.update(context)
                com.lockin.android.cloud.SessionSync.tick(context)
            } catch (e: Exception) {
                Log.w(TAG, "alarm receiver ${intent.action} failed", e)
            } finally {
                pending.finish()
            }
        }
    }
}
