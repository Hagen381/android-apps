package com.molloy.temp

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.Icon
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import kotlin.math.roundToInt

/**
 * Dauerdienst: zeigt die Akkutemperatur als kleines Symbol in der Statusleiste.
 * Das Symbol ist eine selbst gezeichnete Zahl (z. B. „34°“) und frischt sich
 * bei jeder Akku-Meldung und zusätzlich alle 30 Sekunden auf.
 */
class TempService : Service() {

    companion object {
        const val CHANNEL = "temp"
        const val NOTIF_ID = 1
        @Volatile var running = false
    }

    private val handler = Handler(Looper.getMainLooper())
    private var lastTenths = Int.MIN_VALUE

    /** Akku-Meldungen enthalten die Temperatur in Zehntel-Grad. */
    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val t = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
            if (t != Int.MIN_VALUE) update(t)
        }
    }

    private val ticker = object : Runnable {
        override fun run() {
            readOnce()
            handler.postDelayed(this, 300_000) // seltener Rückfall-Check (5 Min.), spart Akku
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        running = true
        createChannel()
        // Sofort eine erste Anzeige, damit der Dienst im Vordergrund startet
        startForeground(NOTIF_ID, buildNotification(currentTenths() ?: 0, false))
        registerReceiver(batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        handler.removeCallbacks(ticker)
        handler.post(ticker)
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        handler.removeCallbacksAndMessages(null)
        try { unregisterReceiver(batteryReceiver) } catch (_: Exception) {}
        super.onDestroy()
    }

    private fun readOnce() {
        currentTenths()?.let { update(it) }
    }

    private fun currentTenths(): Int? {
        val i = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
        val t = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
        return if (t == Int.MIN_VALUE) null else t
    }

    private fun update(tenths: Int) {
        if (tenths == lastTenths) return
        lastTenths = tenths
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIF_ID, buildNotification(tenths, true))
    }

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            val ch = NotificationChannel(CHANNEL, "Temperaturanzeige", NotificationManager.IMPORTANCE_LOW)
            ch.setShowBadge(false)
            ch.description = "Zeigt die Akkutemperatur dauerhaft in der Statusleiste."
            nm.createNotificationChannel(ch)
        }
    }

    private fun buildNotification(tenths: Int, hasValue: Boolean): Notification {
        val grad = tenths / 10.0
        val text = if (hasValue) "${grad.roundToInt()}°C" else "–"
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(Icon.createWithBitmap(numberIcon(if (hasValue) grad.roundToInt().toString() else "?")))
            .setContentTitle("Akkutemperatur: $text")
            .setContentText(if (hasValue) tempHint(grad) else "Wird gemessen …")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setContentIntent(open)
            .build()
    }

    private fun tempHint(grad: Double): String = when {
        grad >= 45 -> "sehr heiß – Handy abkühlen lassen"
        grad >= 40 -> "warm"
        grad >= 15 -> "normal"
        else -> "kühl"
    }

    /** Zeichnet die Gradzahl als Statusleisten-Symbol (weiß, das System tönt es passend ein). */
    private fun numberIcon(number: String): Bitmap {
        val size = 96
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        // Schriftgröße so wählen, dass auch dreistellige Werte passen
        paint.textSize = if (number.length >= 3) size * 0.5f else size * 0.72f
        val y = size / 2f - (paint.descent() + paint.ascent()) / 2f
        canvas.drawText(number, size / 2f, y, paint)
        // kleines Gradzeichen oben rechts
        if (number.length < 3) {
            val deg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = size * 0.06f }
            canvas.drawCircle(size * 0.85f, size * 0.2f, size * 0.09f, deg)
        }
        return bmp
    }
}
