package com.molloy.temp

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.SystemClock
import android.widget.RemoteViews

/**
 * Homescreen-Widget: zeigt die Akkutemperatur als schwarze Kachel mit Racing-Ziffern.
 * Keine Benachrichtigung. Aktualisiert sich alle 2 Minuten (stromsparend über einen
 * ungenauen Wecker) und bei Antippen sofort. Liest den Wert aus der System-Akkumeldung,
 * misst also nicht selbst.
 */
class TempWidget : AppWidgetProvider() {

    companion object {
        const val ACTION_TICK = "com.molloy.temp.TICK"
        private const val INTERVAL = 120_000L // 2 Minuten

        fun currentTenths(ctx: Context): Int? {
            val i = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
            val t = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
            return if (t == Int.MIN_VALUE) null else t
        }

        fun renderAll(ctx: Context) {
            val mgr = AppWidgetManager.getInstance(ctx)
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, TempWidget::class.java))
            if (ids.isEmpty()) return
            val tenths = currentTenths(ctx)
            val views = RemoteViews(ctx.packageName, R.layout.widget_temp)
            views.setImageViewBitmap(R.id.img, SevenSeg.render(tenths))
            val tap = PendingIntent.getBroadcast(
                ctx, 0, Intent(ctx, TempWidget::class.java).setAction(ACTION_TICK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            views.setOnClickPendingIntent(R.id.root, tap)
            mgr.updateAppWidget(ids, views)
        }

        private fun tickIntent(ctx: Context) = PendingIntent.getBroadcast(
            ctx, 1, Intent(ctx, TempWidget::class.java).setAction(ACTION_TICK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        fun schedule(ctx: Context) {
            val am = ctx.getSystemService(AlarmManager::class.java)
            am.setInexactRepeating(
                AlarmManager.ELAPSED_REALTIME,
                SystemClock.elapsedRealtime() + INTERVAL,
                INTERVAL,
                tickIntent(ctx)
            )
        }

        fun cancel(ctx: Context) {
            ctx.getSystemService(AlarmManager::class.java).cancel(tickIntent(ctx))
        }
    }

    override fun onEnabled(context: Context) {
        schedule(context)
        renderAll(context)
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        schedule(context)
        renderAll(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_TICK) {
            schedule(context) // nach Neustart/Doze erneut sicherstellen
            renderAll(context)
        }
    }

    override fun onDisabled(context: Context) {
        cancel(context)
    }
}
