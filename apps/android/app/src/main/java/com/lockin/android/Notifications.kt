package com.lockin.android

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import com.lockin.android.domain.Alert
import com.lockin.android.domain.PhoneMaker

/**
 * Screen 14. Two channels: "session" (LOW) for the running timer, so it sits quietly in the shade, and
 * "session-alerts" (DEFAULT) for a session that broke or couldn't be confirmed.
 */
object Notifications {

    const val SESSION_CHANNEL = "session"
    const val ALERTS_CHANNEL = "session-alerts"
    const val SESSION_ID = 1
    private const val ALERT_ID = 2
    const val GUARD_ID = 3
    private const val BROKEN_ID = 4
    private const val READY_ID = 5
    private const val RECAP_ID = 6
    private const val TRIAL_ID = 7
    // Heads-ups: one id per limit, from 100.
    private const val HEADS_UP_BASE = 100

    const val GUARD_CHANNEL = "limits"
    const val LIMIT_ALERTS_CHANNEL = "limit-alerts"
    const val SCHEDULE_CHANNEL = "schedules"
    const val RECAP_CHANNEL = "weekly-recap"
    const val TRIAL_CHANNEL = "trial"
    // The spike's boot-failure channel, replaced by session-alerts.
    private const val OLD_PROBLEMS_CHANNEL = "problems"

    /** What MainActivity should open, from a notification tap. */
    const val EXTRA_OPEN = "com.lockin.android.OPEN"
    const val OPEN_PHONE_SETTINGS = "phone-settings"
    const val OPEN_HISTORY = "history"
    const val OPEN_LIMITS = "limits"
    const val OPEN_RECAP = "recap"
    const val OPEN_START_SCHEDULED = "start-scheduled"
    /** The widget's Start: Focus, with the last length picked; the session starts only from the app. */
    const val OPEN_FOCUS = "focus"
    /** The widget during a session: the full session screen. */
    const val OPEN_SESSION = "session"

    fun createChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(SESSION_CHANNEL, "Running session", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(ALERTS_CHANNEL, "Session alerts", NotificationManager.IMPORTANCE_DEFAULT))
        nm.createNotificationChannel(NotificationChannel(GUARD_CHANNEL, "Watching your limits", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(LIMIT_ALERTS_CHANNEL, "Limit heads-ups", NotificationManager.IMPORTANCE_DEFAULT))
        nm.createNotificationChannel(NotificationChannel(SCHEDULE_CHANNEL, "Scheduled sessions", NotificationManager.IMPORTANCE_HIGH))
        nm.createNotificationChannel(NotificationChannel(RECAP_CHANNEL, "Weekly recap", NotificationManager.IMPORTANCE_DEFAULT))
        if (BuildConfig.BILLING_ENABLED) {
            nm.createNotificationChannel(NotificationChannel(TRIAL_CHANNEL, "Free trial reminder", NotificationManager.IMPORTANCE_DEFAULT))
        }
        nm.deleteNotificationChannel(OLD_PROBLEMS_CHANNEL)
    }

    /** The limits watcher's quiet ongoing notification, with "manage" to the limits screen. */
    fun guard(context: Context, line: String?): Notification {
        val manage = openApp(context, OPEN_LIMITS, 10)
        return NotificationCompat.Builder(context, GUARD_CHANNEL)
            .setSmallIcon(R.drawable.ic_lock)
            .setContentTitle(com.lockin.android.domain.GuardPlan.TITLE)
            .apply { if (line != null) setContentText(line) }
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(manage)
            .addAction(0, "Manage", manage)
            .build()
    }

    /** "half your youtube time is used: 15 of 30 min." and "5 min of youtube left today." */
    fun limitHeadsUp(context: Context, target: String, text: String) = post(
        context, HEADS_UP_BASE + (target.hashCode() and 0xFFF),
        NotificationCompat.Builder(context, LIMIT_ALERTS_CHANNEL)
            .setSmallIcon(R.drawable.ic_lock)
            .setContentTitle(text)
            .setContentIntent(openApp(context, OPEN_LIMITS, 11))
            .setAutoCancel(true),
    )

    fun limitBroken(context: Context, text: String) = post(
        context, BROKEN_ID,
        NotificationCompat.Builder(context, LIMIT_ALERTS_CHANNEL)
            .setSmallIcon(R.drawable.ic_lock)
            .setContentTitle("Limit broken")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(openApp(context, OPEN_HISTORY, 12))
            .setAutoCancel(true),
    )

    /** "your 9:00 session is ready — tap to start": when it couldn't start by itself. */
    /**
     * The free-week reminder (billing/Paywall.kt TrialReminder): the end date, the price that starts and how to cancel.
     * Opens Focus, where the same card waits; its button opens Play's subscription page.
     */
    fun trialReminder(context: Context, text: String) = post(context, TRIAL_ID,
        NotificationCompat.Builder(context, TRIAL_CHANNEL).setSmallIcon(R.drawable.ic_lock).setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .addAction(0, com.lockin.android.billing.TrialReminder.MANAGE, PendingIntent.getActivity(
                context, 15,
                Intent(Intent.ACTION_VIEW, android.net.Uri.parse(com.lockin.android.billing.manageSubscriptionUrl(context.packageName)))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            ))
            .setContentIntent(openApp(context, OPEN_FOCUS, 14)).setAutoCancel(true))

    fun scheduleReady(context: Context, text: String) = post(
        context, READY_ID,
        NotificationCompat.Builder(context, SCHEDULE_CHANNEL)
            .setSmallIcon(R.drawable.ic_lock)
            .setContentTitle(text)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setContentIntent(openApp(context, OPEN_START_SCHEDULED, 13))
            .setAutoCancel(true),
    )

    fun cancelScheduleReady(context: Context) = context.getSystemService(NotificationManager::class.java).cancel(READY_ID)

    fun recap(context: Context, text: String) = post(
        context, RECAP_ID,
        NotificationCompat.Builder(context, RECAP_CHANNEL)
            .setSmallIcon(R.drawable.ic_lock)
            .setContentTitle("Your week")
            .setContentText(text)
            .setContentIntent(openApp(context, OPEN_RECAP, 14))
            .setAutoCancel(true),
    )

    private fun post(context: Context, id: Int, builder: NotificationCompat.Builder) {
        createChannels(context)
        try {
            context.getSystemService(NotificationManager::class.java).notify(id, builder.build())
        } catch (e: SecurityException) {
            Log.w(TAG, "notification $id not shown", e)
        }
    }

    /**
     * The ongoing timer. FOREGROUND_SERVICE_IMMEDIATE: without it Android may hold a foreground service's notification
     * back for up to 10 s, and a short check of the shade finds nothing.
     */
    fun session(context: Context, title: String, text: String, lengthMs: Long, remainingMs: Long): Notification {
        val total = (lengthMs / 1000).toInt().coerceAtLeast(1)
        val done = (total - (remainingMs / 1000).toInt()).coerceIn(0, total)
        return NotificationCompat.Builder(context, SESSION_CHANNEL)
            .setSmallIcon(R.drawable.ic_lock)
            .setContentTitle(title)
            .setContentText(text)
            .setProgress(total, done, false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openApp(context, null, 0))
            .build()
    }

    /** A break or an unconfirmed session. Silently skipped when notifications aren't allowed. */
    fun alert(context: Context, alert: Alert) {
        createChannels(context)
        val builder = NotificationCompat.Builder(context, ALERTS_CHANNEL)
            .setSmallIcon(R.drawable.ic_lock)
            .setContentTitle(alert.title)
            .setContentText(alert.text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(alert.text))
            .setContentIntent(openApp(context, OPEN_HISTORY, 1))
            .setAutoCancel(true)
        when (alert.fix) {
            Alert.Fix.PhoneSettings -> builder.addAction(0, alert.fix.label, fixPhoneSettings(context))
            Alert.Fix.UsageAccess -> builder.addAction(0, alert.fix.label, settingsPage(context, Permissions.usageAccessSettings(), 4))
            Alert.Fix.Overlay -> builder.addAction(0, alert.fix.label, settingsPage(context, Permissions.overlaySettings(context), 5))
            Alert.Fix.None -> Unit
        }
        builder.addAction(0, "See history", openApp(context, OPEN_HISTORY, 2))
        try {
            context.getSystemService(NotificationManager::class.java).notify(ALERT_ID, builder.build())
        } catch (e: SecurityException) {
            Log.w(TAG, "alert not shown", e)
        }
    }

    private fun openApp(context: Context, open: String?, requestCode: Int): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (open != null) intent.putExtra(EXTRA_OPEN, open)
        return PendingIntent.getActivity(context, requestCode, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    /** Screen 7 on phones that have it; elsewhere the battery setting lives on the app's own settings page. */
    private fun fixPhoneSettings(context: Context): PendingIntent =
        if (PhoneMaker.detect(Build.MANUFACTURER, Build.BRAND) != null) {
            openApp(context, OPEN_PHONE_SETTINGS, 3)
        } else {
            PendingIntent.getActivity(
                context, 3, appDetails(context).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        }

    private fun settingsPage(context: Context, intent: Intent, requestCode: Int): PendingIntent = PendingIntent.getActivity(
        context, requestCode, intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    fun appDetails(context: Context) =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
}
