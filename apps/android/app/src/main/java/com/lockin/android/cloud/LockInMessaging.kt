package com.lockin.android.cloud

import android.util.Log
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.lockin.android.TAG

/**
 * The Cloud Function's wake-up (functions/src/sessionWake.ts): a high-priority data message {t:"session", id,
 * active} when another device changes the account's session. Only a tickle: the phone reads sessionState itself, so
 * a late, lost or repeated message can't put it in a wrong state. A high-priority message is one of the moments
 * Android lets an app start a foreground service from the background, which a followed session needs.
 */
class LockInMessaging : FirebaseMessagingService() {

    override fun onMessageReceived(message: RemoteMessage) {
        if (message.data["t"] != "session") return
        Log.i(TAG, "push: session ${message.data["active"]}")
        Cloud.start(applicationContext)
        SessionSync.onPush(applicationContext)
    }

    override fun onNewToken(token: String) {
        Cloud.start(applicationContext)
        SessionSync.onToken(applicationContext, token)
    }
}
