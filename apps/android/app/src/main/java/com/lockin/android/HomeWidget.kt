package com.lockin.android

import com.lockin.android.data.weeklyGoal
import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.text.format.DateFormat
import android.util.Log
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import com.lockin.android.data.OnboardingKeys
import com.lockin.android.data.liveSession
import com.lockin.android.data.schedules
import com.lockin.android.data.accountLog
import com.lockin.android.domain.AppOrder
import com.lockin.android.domain.PickableApp
import com.lockin.android.domain.ScheduleMath
import com.lockin.android.domain.WeekBars
import com.lockin.android.domain.WidgetModel
import com.lockin.android.domain.WidgetSize
import com.lockin.android.domain.WidgetView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * The home-screen widget. It never starts a session: each part opens the app where it belongs (the numbers on
 * Progress, the next schedule on Plan, Start on Focus with the last length picked), so starting always takes one
 * deliberate tap in the app. During a session it shows the time left, counting down on its own.
 *
 * Redrawn when a session starts, ends or its fuse is lit, when a schedule fires, when the app is opened or left, and
 * once after midnight. No periodic updates.
 */
class QuickWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = refreshAsync(context)

    // Before Android 12 the layout for the new size is picked here.
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = refreshAsync(context)

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == MIDNIGHT) refreshAsync(context)
    }

    override fun onDisabled(context: Context) {
        context.getSystemService(AlarmManager::class.java)?.cancel(midnightIntent(context))
    }

    private fun refreshAsync(context: Context) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                update(context)
            } catch (e: Exception) {
                Log.w(TAG, "widget update failed", e)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val MIDNIGHT = "com.lockin.android.widget.MIDNIGHT"

        /** Settings → "Add the home-screen widget": only where the launcher can pin one. */
        fun canPin(context: Context): Boolean = AppWidgetManager.getInstance(context).isRequestPinAppWidgetSupported

        /** Asks the launcher to place the widget; the launcher shows its own confirmation. */
        fun pin(context: Context) {
            runCatching { AppWidgetManager.getInstance(context).requestPinAppWidget(ComponentName(context, QuickWidget::class.java), null, null) }
        }

        suspend fun update(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, QuickWidget::class.java))
            if (ids.isEmpty()) return
            val p = context.store.data.first()
            val zone = ZoneId.systemDefault()
            val is24h = DateFormat.is24HourFormat(context)
            val labels = AppOrder.sort((p[Keys.FREE_APPS] ?: p[Keys.BLOCKLIST] ?: emptySet()).map { PickableApp(it, LaunchableApps.label(context, it)) }).map { it.label }
            val live = p.liveSession(Session.bootCount(context), SystemClock.elapsedRealtime())
            if (live != null) {
                manager.updateAppWidget(ids, sessionViews(context, live.deadline, live.fuseEnd, labels, live.from, live.fuseShared))
            } else {
                val now = System.currentTimeMillis()
                // The free version: today and the streak at any size. The week and the schedules are Pro.
                val free = com.lockin.android.billing.Billing.knownFree(context)
                fun fit(size: WidgetSize) = if (free) WidgetSize.Small else size
                val next = if (free) null else ScheduleMath.next(p.schedules(), ZonedDateTime.now(zone))?.let { ScheduleMath.nextLabel(it, is24h) }
                val goal = com.lockin.android.domain.GoalChange.due(p.weeklyGoal(), java.time.LocalDate.now(zone)).sessions
                val view = WidgetModel.of(p.accountLog(), now, zone, is24h, goal, next)
                for (id in ids) {
                    val o = manager.getAppWidgetOptions(id)
                    // Portrait: the narrow width and the tall height. The large week bars are drawn to fill that.
                    val w = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
                    val h = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)
                    val bars = Pair((w - 24).coerceAtLeast(WidgetModel.WIDE_DP - 24), WidgetModel.largeBarsDp(h))
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        // Android 12+: the launcher picks the biggest layout that fits, as the widget is resized.
                        val d = WidgetModel
                        manager.updateAppWidget(
                            id,
                            RemoteViews(
                                mapOf(
                                    SizeF(d.MIN_DP.toFloat(), d.MIN_DP.toFloat()) to views(context, view, WidgetSize.Small, bars),
                                    SizeF(d.WIDE_DP.toFloat(), d.MIN_DP.toFloat()) to views(context, view, fit(WidgetSize.Medium), bars),
                                    SizeF(d.WIDE_DP.toFloat(), d.TALL_DP.toFloat()) to views(context, view, fit(WidgetSize.Large), bars),
                                ),
                            ),
                        )
                    } else {
                        manager.updateAppWidget(id, views(context, view, fit(WidgetModel.sizeFor(w, h)), bars))
                    }
                }
            }
            scheduleMidnight(context, zone)
        }

        /** [largeBars] is the large layout's bars area in dp, width to height. */
        private fun views(context: Context, v: WidgetView, size: WidgetSize, largeBars: Pair<Int, Int>): RemoteViews {
            val layout = when (size) {
                WidgetSize.Small -> R.layout.widget_small
                WidgetSize.Medium -> R.layout.widget_medium
                WidgetSize.Large -> R.layout.widget_large
            }
            val r = RemoteViews(context.packageName, layout)
            r.setOnClickPendingIntent(R.id.widget_start, open(context, Notifications.OPEN_FOCUS, 42))
            val progress = open(context, Notifications.OPEN_HISTORY, 40)
            if (size == WidgetSize.Small) {
                r.setTextViewText(R.id.widget_streak, v.streak)
                r.setTextViewText(R.id.widget_today, v.today)
                r.setOnClickPendingIntent(R.id.widget_stats, progress)
                return r
            }
            // The panels medium and large flip between.
            r.setTextViewText(R.id.widget_p_today, v.today)
            r.setTextViewText(R.id.widget_p_today_sub, "Focused so far")
            r.setTextViewText(R.id.widget_p_streak, v.streak)
            r.setTextViewText(R.id.widget_p_best, v.best)
            r.setTextViewText(R.id.widget_p_focused, v.weekFocused)
            for (id in intArrayOf(R.id.widget_panel_0, R.id.widget_panel_1, R.id.widget_panel_2)) r.setOnClickPendingIntent(id, progress)
            r.setTextViewText(R.id.widget_week, v.week)
            r.setOnClickPendingIntent(R.id.widget_week, progress)
            if (v.next != null) {
                r.setViewVisibility(R.id.widget_next, View.VISIBLE)
                r.setTextViewText(R.id.widget_next, v.next)
                r.setOnClickPendingIntent(R.id.widget_next, open(context, Notifications.OPEN_LIMITS, 41))
            } else {
                r.setViewVisibility(R.id.widget_next, View.GONE)
            }
            if (WidgetModel.showsBars(size)) {
                // Large shows the bars below, always; its Week panel keeps to the words.
                r.setViewVisibility(R.id.widget_p_bars, View.GONE)
                r.setImageViewBitmap(R.id.widget_bars, bars(context, v.bars, largeBars.first, largeBars.second, letters = true))
                r.setImageViewBitmap(R.id.widget_bar_text, bars(context, v.bars, largeBars.first, largeBars.second, letters = true, writing = true))
                r.setTextViewText(R.id.widget_last, v.last ?: "No sessions yet")
                r.setOnClickPendingIntent(R.id.widget_week_block, progress)
            } else {
                r.setImageViewBitmap(R.id.widget_p_bars, bars(context, v.bars, 180, 28, letters = false))
            }
            return r
        }

        private fun sessionViews(context: Context, deadline: Long, fuseEnd: Long?, labels: List<String>, from: String?, fuseShared: Boolean): RemoteViews {
            val r = RemoteViews(context.packageName, R.layout.widget_session)
            val fuse = fuseEnd != null
            val s = WidgetModel.session(labels, QuickStart.endsAt(context, deadline), fuse, from, fuseShared)
            r.setTextViewText(R.id.widget_s_title, s.title)
            r.setTextViewText(R.id.widget_s_until, s.endsAt)
            r.setTextViewText(R.id.widget_s_blocked, "Blocking ${s.blocked}")
            // Counts down on elapsedRealtime, like the session itself: ticks with no updates from here.
            val end = if (fuseEnd != null) minOf(fuseEnd, deadline) else deadline
            r.setChronometer(R.id.widget_s_left, end, null, true)
            r.setChronometerCountDown(R.id.widget_s_left, true)
            // The whole card opens the session screen. No bail-out here.
            r.setOnClickPendingIntent(R.id.widget_root, open(context, Notifications.OPEN_SESSION, 43))
            return r
        }

        private fun open(context: Context, what: String, code: Int): PendingIntent {
            val intent = Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(Notifications.EXTRA_OPEN, what)
            return PendingIntent.getActivity(context, code, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }

        /**
         * Monday to Sunday as small bars: today in the accent, earlier days in blue, days to come as a thin line.
         * Drawn at no more than 1.5x so the three sized layouts stay well inside the widget's size limit.
         * [writing]: only the day letters and minutes, in white, for the layer the layout tints with widget_secondary.
         * The launcher resolves that colour itself, light or night, so the letters never keep a stale mode's grey.
         */
        private fun bars(context: Context, bars: List<WeekBars.Bar>, widthDp: Int, heightDp: Int, letters: Boolean, writing: Boolean = false): Bitmap {
            val scale = minOf(context.resources.displayMetrics.density, 1.5f)
            val w = (widthDp * scale).toInt()
            val h = (heightDp * scale).toInt()
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFFFFFFFF.toInt()
                textSize = 10 * scale
                textAlign = Paint.Align.CENTER
            }
            // The large chart puts the minutes over each day that has some, like the app's week card.
            val top = if (letters) 13 * scale else 0f
            val chartH = if (letters) h - 13 * scale else h.toFloat()
            val span = chartH - top
            val max = (bars.maxOfOrNull { it.minutes } ?: 0L).coerceAtLeast(1)
            val today = bars.indexOfLast { !it.future }
            val slot = w / 7f
            val bw = slot * 0.55f
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            val radius = 3 * scale
            bars.forEachIndexed { i, b ->
                val cx = slot * i + slot / 2
                val bh = if (b.future || b.minutes == 0L) 3 * scale else maxOf(4 * scale, span * b.minutes / max)
                paint.color = when {
                    b.future -> 0xFFB9CBE3.toInt()
                    i == today -> 0xFFF5C64A.toInt()
                    b.minutes == 0L -> 0xFFB9CBE3.toInt()
                    else -> 0xFF6A9BD8.toInt()
                }
                if (!writing) c.drawRoundRect(RectF(cx - bw / 2, chartH - bh, cx + bw / 2, chartH), radius, radius, paint)
                if (letters && writing) {
                    c.drawText("MTWTFSS"[i].toString(), cx, h - 2 * scale, text)
                    if (!b.future && b.minutes > 0) c.drawText("${b.minutes}", cx, chartH - bh - 3 * scale, text)
                }
            }
            return bmp
        }

        /** Once just after midnight, so the streak and today's minutes roll over. Inexact: it waits for the phone. */
        private fun scheduleMidnight(context: Context, zone: ZoneId) {
            val at = LocalDate.now(zone).plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() + 60_000
            runCatching { context.getSystemService(AlarmManager::class.java)?.set(AlarmManager.RTC, at, midnightIntent(context)) }
                .onFailure { Log.w(TAG, "widget midnight alarm not set", it) }
        }

        private fun midnightIntent(context: Context) = PendingIntent.getBroadcast(
            context, 44, Intent(context, QuickWidget::class.java).setAction(MIDNIGHT),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}
