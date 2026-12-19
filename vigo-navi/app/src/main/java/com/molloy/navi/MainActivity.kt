package com.molloy.navi

import android.app.Activity
import android.content.ComponentName
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import rikka.shizuku.Shizuku
import java.net.NetworkInterface

/**
 * Vigo Navi (Test 1): startet über Shizuku die Brücke, die Maps auf einem unsichtbaren
 * Bildschirm des Handys laufen lässt und das Bild per WLAN an das Radio schickt.
 */
class MainActivity : Activity() {
    private val h = Handler(Looper.getMainLooper())
    private lateinit var state: TextView
    private lateinit var logView: TextView
    private var svc: INaviService? = null
    private var binding = false

    private val args by lazy {
        Shizuku.UserServiceArgs(ComponentName(packageName, NaviService::class.java.name))
            .daemon(true).processNameSuffix("bruecke").debuggable(true).version(BuildConfig.VERSION_CODE)
    }
    private val conn = object : ServiceConnection {
        override fun onServiceConnected(n: ComponentName?, b: IBinder?) {
            svc = if (b != null && b.pingBinder()) INaviService.Stub.asInterface(b) else null
            binding = false
            // Brücke gleich starten (auch nach einem WLAN-Update, wenn die App neu geöffnet wird)
            svc?.let { s -> try { if (s.status().startsWith("Brücke gestoppt")) s.start(applicationInfo.sourceDir) } catch (_: Exception) { } }
            refresh()
        }
        override fun onServiceDisconnected(n: ComponentName?) { svc = null; binding = false; refresh() }
    }
    private val permListener = Shizuku.OnRequestPermissionResultListener { _, _ -> bind(); refresh() }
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
        col.addView(TextView(this).apply { text = "Vigo Navi"; textSize = 26f; setTextColor(Color.WHITE) })
        state = TextView(this).apply { textSize = 17f; setTextColor(0xFFFFD7D0.toInt()); setPadding(0, px(12), 0, px(12)) }
        col.addView(state)
        fun btn(t: String, f: () -> Unit) = col.addView(Button(this).apply { text = t; setOnClickListener { f() } },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(6) })
        btn("1 · Shizuku-Berechtigung erteilen") {
            try { if (Shizuku.pingBinder()) Shizuku.requestPermission(1) } catch (_: Exception) { }
            refresh()
        }
        btn("2 · Brücke starten") {
            val s = svc
            if (s == null) { bind(); state.text = "Verbinde mit Shizuku …" }
            else state.text = try { s.start(applicationInfo.sourceDir) } catch (e: Exception) { "Fehler: ${e.message}" }
        }
        btn("Brücke stoppen") { try { svc?.stop() } catch (_: Exception) { } }
        btn("Brücke ganz beenden") {
            try { Shizuku.unbindUserService(args, conn, true) } catch (_: Exception) { }
            svc = null; binding = false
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
        bind()
    }

    override fun onResume() { super.onResume(); h.post(tick) }
    override fun onPause() { super.onPause(); h.removeCallbacks(tick) }
    override fun onDestroy() {
        super.onDestroy()
        Shizuku.removeRequestPermissionResultListener(permListener)
    }

    private fun shizukuOk(): Boolean = try {
        Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (_: Exception) { false }

    private fun bind() {
        if (!shizukuOk() || svc != null || binding) return
        binding = true
        try { Shizuku.bindUserService(args, conn) } catch (e: Exception) { state.text = "Shizuku-Fehler: ${e.message}" }
    }

    private fun ips(): String = try {
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
            .flatMap { i -> i.inetAddresses.toList().filter { it is java.net.Inet4Address }.map { "${i.name} ${it.hostAddress}" } }
            .joinToString(", ")
    } catch (_: Exception) { "?" }

    private fun refresh() {
        val ping = try { Shizuku.pingBinder() } catch (_: Exception) { false }
        val head = when {
            !ping -> "Shizuku läuft nicht. Erst die App Shizuku öffnen und starten (kabelloses Debugging)."
            !shizukuOk() -> "Shizuku läuft – bitte Schritt 1: Berechtigung erteilen."
            svc == null -> "Shizuku bereit, Brücke wird verbunden …"
            else -> "Shizuku bereit."
        }
        state.text = "$head\nHandy-Adressen: ${ips()}"
        logView.text = try { svc?.status() ?: "(Protokoll erscheint, sobald die App mit der Brücke verbunden ist)" } catch (_: Exception) { svc = null; binding = false; "" }
        if (ping && shizukuOk() && svc == null) bind()
    }
}
