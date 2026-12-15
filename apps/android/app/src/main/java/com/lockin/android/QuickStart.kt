package com.lockin.android

import android.app.Activity
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.text.format.DateFormat
import android.util.Log
import android.widget.RemoteViews
import com.lockin.android.data.OnboardingKeys
import com.lockin.android.domain.SessionText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.ZoneId

/**
 * The Quick Settings tile starts a normal 25-minute session, with the same rules as the button on Focus, through
 * [QuickStartActivity]: an activity, so the session's service starts from something visible. Anything missing (first
 * run, permissions, apps to block) opens the app instead. The home-screen widget ([QuickWidget]) never starts one.
 */
object QuickStart {
    const val MINUTES = 25

    /** The running session's deadline (elapsedRealtime), or null. */
    suspend fun deadline(context: Context): Long? {
        val p = context.store.data.first()
        val d = p[Keys.DEADLINE] ?: return null
        val boot = p[Keys.BOOT_COUNT]
        return d.takeIf { boot == Session.bootCount(context) && it > SystemClock.elapsedRealtime() }
    }

    /** Redraws the widget and asks the tile to update: a session started, ended or lit its fuse, a schedule fired, the app was opened or left. */
    fun refresh(context: Context) {
        val app = context.applicationContext
        CoroutineScope(Dispatchers.Default).launch {
            runCatching { QuickWidget.update(app) }.onFailure { Log.w(TAG, "widget update failed", it) }
        }
        runCatching { TileService.requestListeningState(app, ComponentName(app, QuickTile::class.java)) }
    }

    fun startIntent(context: Context) = Intent(context, QuickStartActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)

    fun endsAt(context: Context, deadline: Long): String = SessionText.clock(
        SessionText.endsAtWall(deadline, SystemClock.elapsedRealtime(), System.currentTimeMillis()),
        ZoneId.systemDefault(), DateFormat.is24HourFormat(context),
    )
}

/** Invisible: starts the session and closes, or opens the app when a session can't start from here. */
class QuickStartActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        scope.launch {
            val p = store.data.first()
            val ready = p[OnboardingKeys.DONE] == true && !(p[Keys.BLOCKLIST] ?: emptySet()).isEmpty() &&
                QuickStart.deadline(this@QuickStartActivity) == null
            // The free version's one session a day is used: refused, and the app opens, where Lock in explains.
            val started = ready &&
                Session.start(this@QuickStartActivity, QuickStart.MINUTES * 60_000L)
            Log.i(TAG, "quick start ready=$ready started=$started")
            if (!started) startActivity(Intent(this@QuickStartActivity, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            finish()
        }
    }

    override fun onDestroy() {
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
        super.onDestroy()
    }
}

/** Quick Settings: "lock in" starts 25 min; during a session it's on and says when it ends. */
class QuickTile : TileService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onStartListening() {
        super.onStartListening()
        scope.launch {
            val tile = qsTile ?: return@launch
            val deadline = QuickStart.deadline(this@QuickTile)
            tile.label = "Lock in"
            tile.state = if (deadline != null) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                tile.subtitle = if (deadline != null) "Until ${QuickStart.endsAt(this@QuickTile, deadline)}" else "${QuickStart.MINUTES} min"
            }
            tile.updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        scope.launch {
            val intent = if (QuickStart.deadline(this@QuickTile) != null) {
                Intent(this@QuickTile, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            } else {
                QuickStart.startIntent(this@QuickTile)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startActivityAndCollapse(PendingIntent.getActivity(this@QuickTile, 32, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            } else {
                @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated")
                startActivityAndCollapse(intent)
            }
        }
    }

    override fun onDestroy() {
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
        super.onDestroy()
    }
}
