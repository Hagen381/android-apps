package com.molloy.vigo

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import android.view.WindowManager

/**
 * Läuft dauerhaft im Hintergrund und erkennt den Rückwärtsgang:
 *  - Systemwert runtime.backcarapp.status (Kamera-App des Radios) ungleich 0, oder
 *  - die Kamera-App liegt im Vordergrund (Nutzungszugriff).
 * Dann legt er die Hilfslinien (oder die Einmess-Ansicht) über das Kamerabild.
 */
class ReverseService : Service() {
    companion object {
        const val ACTION_TEST = "com.molloy.vigo.TEST"
        @Volatile var status = "noch nicht gestartet"
        @Volatile var reverseActive = false
        fun start(ctx: Context) {
            val i = Intent(ctx, ReverseService::class.java)
            try {
                if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
            } catch (_: Exception) { }
        }
        fun test(ctx: Context) {
            val i = Intent(ctx, ReverseService::class.java).setAction(ACTION_TEST)
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
        }
        fun prop(key: String): String = try {
            val c = Class.forName("android.os.SystemProperties")
            c.getMethod("get", String::class.java).invoke(null, key) as String
        } catch (_: Exception) { "" }
    }

    private enum class Mode { NONE, GUIDE, CALIB }

    private val h = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager
    private lateinit var cfg: GuideCfg
    private var overlay: View? = null
    private var mode = Mode.NONE
    private var testUntil = 0L
    private var lastQuery = 0L
    private var topPkg = ""

    private val loop = object : Runnable {
        override fun run() { check(); h.postDelayed(this, 300) }
    }
    // Lebenszeichen an die Brücke (alle 20 s): Radio ist an, und ob Bluetooth gerade von Hand gesteuert wird
    private val hb = object : Runnable {
        override fun run() { PhoneInfo.heartbeat(this@ReverseService); h.postDelayed(this, 20_000) }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        cfg = GuideCfg(this)
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel("rev", "Rückfahr-Hilfslinien", NotificationManager.IMPORTANCE_MIN))
        }
        val n = (if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, "rev") else Notification.Builder(this))
            .setSmallIcon(R.drawable.ic_nav)
            .setContentTitle("Vigo Start")
            .setContentText("Hilfslinien bereit")
            .setOngoing(true)
            .build()
        startForeground(1, n)
        lastQuery = System.currentTimeMillis() - 10_000
        h.post(loop); h.postDelayed(hb, 5000)
        HotspotPrefer.start(this)
        DayNight.start(this)
        WheelVolume.start(this)
        Saver.start(this)
        WheelMirror.start(this)
        KeysService.guard(this)
        Km.start(this)
        ObdLink.start(this)
        WarnGuard.start(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_TEST) testUntil = SystemClock.elapsedRealtime() + 10_000
        return START_STICKY
    }

    override fun onDestroy() {
        h.removeCallbacks(loop); h.removeCallbacks(hb)
        apply(Mode.NONE)
        super.onDestroy()
    }

    private fun updateTop() {
        try {
            val usm = getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
            val now = System.currentTimeMillis()
            val ev = usm.queryEvents(lastQuery, now)
            val e = UsageEvents.Event()
            while (ev.hasNextEvent()) {
                ev.getNextEvent(e)
                if (e.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND) topPkg = e.packageName
            }
            lastQuery = now - 500
        } catch (_: Exception) { }
    }

    private var firstCheck = true
    private var lastRebind = 0L

    /** Android 8 bindet den Musikzugriff nach Update/Beenden nicht immer neu – dann selbst anstoßen. */
    private fun keepListener() {
        val now = SystemClock.elapsedRealtime()
        if (MediaHub.listenerConnected || now - lastRebind < 10_000) return
        lastRebind = now
        try {
            android.service.notification.NotificationListenerService.requestRebind(
                android.content.ComponentName(this, MediaListener::class.java))
        } catch (_: Exception) { }
    }

    private fun check() {
        keepListener()
        updateTop()
        val st = prop("runtime.backcarapp.status")
        // Kamera-Status ist zuverlässig (1 bei R, 0 sonst). Vordergrund nur, wenn es den Wert nicht gibt.
        val reverse = if (st.isNotEmpty()) st != "0" else topPkg == PKG_BACKCAR
        if (reverse != reverseActive) rangier(reverse)
        else if (firstCheck && !reverse) rangier(false, wake = false)   // falls das Radio im Rückwärtsgang ausging: Weiß beenden
        if (reverse) Saver.reverse()
        firstCheck = false
        reverseActive = reverse
        status = "Kamera-Status=$st · Vordergrund=$topPkg · Rückwärts=${if (reverse) "ja" else "nein"}"
        val want = when {
            reverse && cfg.calibrateNext -> Mode.CALIB
            reverse && cfg.enabled -> Mode.GUIDE
            SystemClock.elapsedRealtime() < testUntil -> Mode.GUIDE
            else -> Mode.NONE
        }
        if (want != mode) apply(want)
    }

    /** Rangierlicht: bei R Unterboden weiß, danach zurück zur vorigen Einstellung (Vigo Licht 1.9+). */
    private fun rangier(on: Boolean, id: Long = SystemClock.elapsedRealtime(), n: Int = 1, wake: Boolean = true) {
        LightLink.send(this, "rangier ${if (on) "an" else "aus"} $id") { r ->
            if (r != null || n >= 20 || reverseActive != on) return@send
            // Vigo LED antwortet nicht: über die Brücke starten lassen, dann weiter versuchen
            if (wake && (n == 2 || n == 10)) LightLink.wake(this) { }
            h.postDelayed({ if (reverseActive == on) rangier(on, id, n + 1, wake) }, 700)
        }
    }

    private fun apply(m: Mode) {
        overlay?.let { try { wm.removeView(it) } catch (_: Exception) { } }
        overlay = null
        mode = m
        if (m == Mode.NONE) return
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) {
            status += " · Overlay-Recht fehlt"; return
        }
        val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                   else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_SYSTEM_ALERT
        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        if (m == Mode.GUIDE) flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            type, flags, PixelFormat.TRANSLUCENT)
        val v: View = if (m == Mode.GUIDE) GuideView(this, cfg)
                      else CalibView(this, cfg) { h.post { apply(Mode.NONE); check() } }
        try { wm.addView(v, lp); overlay = v } catch (e: Exception) { status += " · Overlay-Fehler: ${e.message}" }
    }
}
