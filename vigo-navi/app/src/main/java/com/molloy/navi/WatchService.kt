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
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

/**
 * Wächter: läuft im Vordergrund und prüft alle 15 s, ob die Brücke lebt.
 * Ist sie weg (Absturz, Update), wird sie neu verbunden und gestartet.
 * Ruhemodus: Ist das Auto aus (Brücke meldet „RADIO 0“), werden Handy-GPS und Luftdruck abgemeldet
 * und die Benachrichtigung zeigt „Ruhe“. Meldet sich das Radio wieder, wacht alles von selbst auf.
 */
class WatchService : Service() {
    private val h = Handler(Looper.getMainLooper())
    /** null = noch unbekannt, true = Auto an, false = Ruhe */
    @Volatile private var carOn: Boolean? = null
    private val tick = object : Runnable {
        override fun run() {
            Bridge.ensure(this@WatchService)
            Thread { checkCar() }.start()
            h.postDelayed(this, 15_000)
        }
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("wache", "Brücke zum Autoradio", NotificationManager.IMPORTANCE_MIN))
        val n = note(carOn)
        // Typ „location“: sonst drosselt Android das Handy-GPS im Hintergrund auf wenige Ortungen pro Stunde
        if (Build.VERSION.SDK_INT >= 34) try {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } catch (_: Exception) { startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) }
        else if (Build.VERSION.SDK_INT >= 29) try { startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION) } catch (_: Exception) { startForeground(1, n) }
        else startForeground(1, n)
        h.removeCallbacks(tick); h.post(tick)
        return START_STICKY
    }

    private fun note(on: Boolean?): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val (t, x) = when (on) {
            false -> "Vigo-Connector ruht" to "Auto aus – wartet aufs Radio"
            true -> "Vigo-Connector verbunden" to "Auto an – GPS und Brücke aktiv"
            null -> "Vigo-Connector bereit" to "Brücke zum Autoradio wird bewacht"
        }
        return Notification.Builder(this, "wache")
            .setSmallIcon(R.drawable.ic_vigo).setLargeIcon(android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_vigo_farbig)).setColor(0xFFC8141A.toInt())
            .setContentTitle(t).setContentText(x)
            .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true).build()
    }

    /** Fragt die Brücke (gleiches Handy, UDP 27185), ob das Auto an ist. Keine Antwort = nichts ändern. */
    private fun checkCar() {
        val on = try {
            DatagramSocket().use { s ->
                s.soTimeout = 1500
                val q = "VIGONAVI-RADIO?".toByteArray()
                s.send(DatagramPacket(q, q.size, InetAddress.getLoopbackAddress(), 27185))
                val buf = ByteArray(64); val p = DatagramPacket(buf, buf.size); s.receive(p)
                val r = String(p.data, 0, p.length).trim()
                if (r.startsWith("RADIO ")) r.endsWith("1") else null
            }
        } catch (_: Exception) { null } ?: return
        // Im Ruhezustand jedes Mal abmelden (falls eine Anfrage GPS zwischendurch geweckt hat)
        if (!on) NavListener.inst?.sleepGps()
        if (on == carOn) return
        carOn = on
        if (on) NavListener.inst?.wakeGps()
        try { getSystemService(NotificationManager::class.java).notify(1, note(on)) } catch (_: Exception) { }
    }

    override fun onDestroy() { h.removeCallbacks(tick); super.onDestroy() }

    companion object {
        fun start(ctx: Context) {
            try { ctx.startForegroundService(Intent(ctx, WatchService::class.java)) } catch (_: Exception) { }
        }
    }
}
