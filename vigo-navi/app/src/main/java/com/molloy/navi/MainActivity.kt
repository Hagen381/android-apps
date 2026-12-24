package com.molloy.navi

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import rikka.shizuku.Shizuku
import java.net.NetworkInterface

/**
 * Vigo Navi: hält über Shizuku die Brücke bereit, die Apps auf einem unsichtbaren Bildschirm
 * des Handys laufen lässt und das Bild per WLAN an das Autoradio schickt (Mirror).
 * Ein Wächter-Dienst startet die Brücke von selbst neu, falls sie wegfällt.
 */
class MainActivity : Activity() {
    private val h = Handler(Looper.getMainLooper())
    private lateinit var state: TextView
    private lateinit var logView: TextView

    private val permListener = Shizuku.OnRequestPermissionResultListener { _, _ -> Bridge.ensure(this); refresh() }
    private val tick = object : Runnable { override fun run() { refresh(); h.postDelayed(this, 1500) } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        val d = resources.displayMetrics.density
        fun px(v: Int) = (v * d).toInt()
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(20), px(24), px(20), px(20))
        }
        col.addView(TextView(this).apply { text = "Vigo-Connector"; textSize = 26f; setTextColor(Color.WHITE) })
        state = TextView(this).apply { textSize = 17f; setTextColor(0xFFFFD7D0.toInt()); setPadding(0, px(12), 0, px(12)) }
        col.addView(state)
        fun btn(t: String, f: () -> Unit) = col.addView(Button(this).apply { text = t; setOnClickListener { f() } },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(6) })
        btn("1 · Shizuku-Berechtigung erteilen") {
            try { if (Shizuku.pingBinder()) Shizuku.requestPermission(1) } catch (_: Exception) { }
            refresh()
        }
        btn("2 · Brücke starten") {
            WatchService.start(this)
            Bridge.ensure(this)
            state.text = Bridge.start()
        }
        btn("Ziele fürs Auto (Gym, Zu Hause)") { startActivity(Intent(this, ZielActivity::class.java)) }
        btn("Brücke ganz beenden") {
            stopService(Intent(this, WatchService::class.java))
            Bridge.destroy()
            refresh()
        }
        logView = TextView(this).apply {
            textSize = 12f; setTextColor(0xFFBBBBBB.toInt()); typeface = android.graphics.Typeface.MONOSPACE
            setPadding(0, px(14), 0, 0)
        }
        col.addView(logView)
        setContentView(ScrollView(this).apply {
            setBackgroundColor(0xFF140505.toInt()); addView(col)
            // Android 15+ zeichnet bis unter die Statusleiste: Abstand dafür lassen
            setOnApplyWindowInsetsListener { v, ins -> v.setPadding(0, ins.systemWindowInsetTop, 0, ins.systemWindowInsetBottom); ins }
        })
        Shizuku.addRequestPermissionResultListener(permListener)
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != android.content.pm.PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 2)
        // Wächter läuft immer mit, sobald die App einmal geöffnet wurde
        WatchService.start(this)
        Bridge.ensure(this)
    }

    override fun onResume() { super.onResume(); h.post(tick) }
    override fun onPause() { super.onPause(); h.removeCallbacks(tick) }
    override fun onDestroy() {
        super.onDestroy()
        Shizuku.removeRequestPermissionResultListener(permListener)
    }

    private fun ips(): String = try {
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
            .flatMap { i -> i.inetAddresses.toList().filter { it is java.net.Inet4Address }.map { "${i.name} ${it.hostAddress}" } }
            .joinToString(", ")
    } catch (_: Exception) { "?" }

    private fun refresh() {
        val head = when {
            !Bridge.shizukuRunning() -> "Shizuku läuft nicht. Erst die App Shizuku öffnen und starten (kabelloses Debugging)."
            !Bridge.shizukuOk() -> "Shizuku läuft – bitte Schritt 1: Berechtigung erteilen."
            Bridge.svc == null -> "Shizuku bereit, Brücke wird verbunden …"
            else -> "Shizuku bereit, Wächter aktiv."
        }
        state.text = "$head\nHandy-Adressen: ${ips()}"
        logView.text = Bridge.status() ?: "(Protokoll erscheint, sobald die App mit der Brücke verbunden ist)"
        Bridge.ensure(this)
    }
}
