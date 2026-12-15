package com.lockin.android

import android.app.Notification
import android.content.Context
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.lockin.android.cloud.SessionSync
import com.lockin.android.cloud.WakeWork

/**
 * The reconcile a push couldn't finish (its sessionState read was too slow): reads it again once there's a network,
 * and follows, lights the fuse or stands down like any catch-up. See [WakeWork] for how it's queued.
 */
class SessionWakeWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val answered = SessionSync.catchUp(applicationContext, "wake job", READ_TIMEOUT_MS)
        Log.i(TAG, "wake job: answered=$answered attempt=$runAttemptCount")
        return when (WakeWork.outcome(answered, runAttemptCount)) {
            WakeWork.Outcome.DONE -> Result.success()
            WakeWork.Outcome.RETRY -> Result.retry()
        }
    }

    /** Before Android 12 an expedited job runs as a foreground service and needs a notification: a quiet one. */
    override suspend fun getForegroundInfo(): ForegroundInfo = ForegroundInfo(WAKE_ID, notification(applicationContext))

    companion object {
        private const val READ_TIMEOUT_MS = 20_000L
        private const val WAKE_ID = 7

        fun enqueue(context: Context) {
            val spec = WakeWork.SPEC
            val request = OneTimeWorkRequestBuilder<SessionWakeWorker>()
                .apply { if (spec.needsNetwork) setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()) }
                .apply {
                    if (spec.expedited) {
                        setExpedited(if (spec.plainWhenQuotaOut) OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST else OutOfQuotaPolicy.DROP_WORK_REQUEST)
                    }
                }
                .build()
            val policy = if (spec.keepExisting) ExistingWorkPolicy.KEEP else ExistingWorkPolicy.REPLACE
            WorkManager.getInstance(context).enqueueUniqueWork(spec.uniqueName, policy, request)
            Log.i(TAG, "wake job queued")
        }

        private fun notification(context: Context): Notification {
            Notifications.createChannels(context)
            return NotificationCompat.Builder(context, Notifications.SESSION_CHANNEL)
                .setSmallIcon(R.drawable.ic_lock)
                .setContentTitle("checking your session")
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .build()
        }
    }
}
