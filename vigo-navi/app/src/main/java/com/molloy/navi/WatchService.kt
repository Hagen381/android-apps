package com.molloy.navi

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper

/**
 * Wächter: läuft im Vordergrund und prüft alle 15 s, ob die Brücke lebt.
 * Ist sie weg (Absturz, Update), wird sie neu verbunden und gestartet.
 */
class WatchService : Service() {
    private val h = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() { Bridge.ensure(this@WatchService); h.postDelayed(this, 15_000) }
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("wache", "Brücke zum Autoradio", NotificationManager.IMPORTANCE_MIN))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, "wache")
            .setSmallIcon(R.drawable.ic_navi)
            .setContentTitle("Vigo-Connector bereit")
            .setContentText("Brücke zum Autoradio wird bewacht")
            .setContentIntent(open).setOngoing(true).build()
        // Typ „location“: sonst drosselt Android das Handy-GPS im Hintergrund auf wenige Ortungen pro Stunde
        if (Build.VERSION.SDK_INT >= 34) try {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } catch (_: Exception) { startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) }
        else if (Build.VERSION.SDK_INT >= 29) try { startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION) } catch (_: Exception) { startForeground(1, n) }
        else startForeground(1, n)
        h.removeCallbacks(tick); h.post(tick)
        return START_STICKY
    }

    override fun onDestroy() { h.removeCallbacks(tick); super.onDestroy() }

    companion object {
        fun start(ctx: Context) {
            try { ctx.startForegroundService(Intent(ctx, WatchService::class.java)) } catch (_: Exception) { }
        }
    }
}
