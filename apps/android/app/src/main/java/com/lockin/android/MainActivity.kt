package com.lockin.android

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.lifecycleScope
import com.lockin.android.ui.AppNav
import com.lockin.android.ui.theme.NotebookTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    /** What a notification tap asked for; AppNav acts on it once and clears it. */
    private val request = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The paper is always light, so the system bars' icons are always dark, dark theme or not.
        enableEdgeToEdge(
            statusBarStyle = androidx.activity.SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = androidx.activity.SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )
        if (savedInstanceState == null) request.value = intent.getStringExtra(Notifications.EXTRA_OPEN)
        Notifications.createChannels(this)
        com.lockin.android.cloud.Cloud.start(this)
        // The parrot's first idle frame, decoded once and kept, so Home never shows an empty branch.
        Thread({ runCatching { com.lockin.android.parrot.ParrotAssets.get(applicationContext).pinIdle() } }, "parrot-pin").start()
        setContent {
            NotebookTheme {
                // Tablets and foldables: one centred column, at most 600dp wide.
                com.lockin.android.ui.AdaptiveRoot {
                    AppNav(request = request.value, onRequestHandled = { request.value = null })
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        request.value = intent.getStringExtra(Notifications.EXTRA_OPEN)
    }

    override fun onStart() {
        super.onStart()
        AppOpens.onStart()
    }

    // Leaving the app: the widget picks up anything changed here (schedules, goal, blocked apps).
    override fun onStop() {
        super.onStop()
        AppOpens.onStop()
        QuickStart.refresh(applicationContext)
    }

    // onResume, not onCreate: a process that survives the service (battery "Restricted") keeps this
    // Activity alive, so coming back from Recents wouldn't re-create it.
    override fun onResume() {
        super.onResume()
        lifecycleScope.launch {
            if (Session.reconcile(applicationContext, "app start")) Session.startService(applicationContext)
            // Limits and pause: start or stop their watcher, and note any time it wasn't watching.
            Guard.ensure(applicationContext, "app open")
            Alarms.register(applicationContext)
            QuickStart.refresh(applicationContext)
            // Another device's session that a push missed (Doze, no network, no Play services).
            com.lockin.android.cloud.SessionSync.onAppOpen(applicationContext)
        }
    }
}
