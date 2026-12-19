package com.molloy.licht

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Einrichtung und Test: Dienst starten, Status sehen, Farben direkt ausprobieren. */
class MainActivity : Activity() {
    private val h = Handler(Looper.getMainLooper())
    private lateinit var st: TextView
    private val tick = object : Runnable {
        override fun run() {
            val list = LightService.devices.values.joinToString("\n") {
                "• ${it.name}  ${if (it.connected) "verbunden" else if (it.connecting) "verbinde …" else "getrennt"}"
            }
            st.text = "Dienst: ${if (LightService.instance != null) "läuft" else "aus"}\n${LightService.status}\n$list" +
                (if (LightService.lastCmd.isNotEmpty()) "\nLetzter Befehl: ${LightService.lastCmd}" else "") +
                (LightService.instance?.lastError?.takeIf { it.isNotEmpty() }?.let { "\nLetzter Fehler: $it" } ?: "")
            h.postDelayed(this, 700)
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(28), dp(20), dp(28))
            setBackgroundColor(0xFF111111.toInt())
        }
        fun text(s: String, size: Float, c: Int) = TextView(this).apply { text = s; textSize = size; setTextColor(c) }
        col.addView(text("Vigo Licht", 28f, Color.WHITE))
        col.addView(text("Steuert deine Unterbodenleuchten vom Autoradio aus. Das Handy muss dafür den Hotspot " +
            "fürs Radio anhaben (oder im selben WLAN sein). Lotus Lantern bitte schließen – die Leuchten " +
            "lassen nur eine Verbindung gleichzeitig zu.", 15f, 0xFFAAAAAA.toInt()).apply { setPadding(0, dp(8), 0, dp(16)) })
        st = text("", 16f, 0xFFD9B77A.toInt()); col.addView(st)

        fun btn(s: String, f: () -> Unit) = Button(this).apply { text = s; isAllCaps = false; setOnClickListener { f() } }
        col.addView(btn("Dienst starten") { start() }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })
        col.addView(btn("Leuchten neu suchen") { LightService.instance?.rescan() ?: start() })
        col.addView(btn("Dienst beenden") { stopService(Intent(this, LightService::class.java)) })

        col.addView(text("Test", 20f, Color.WHITE).apply { setPadding(0, dp(20), 0, dp(8)) })
        val row1 = LinearLayout(this)
        row1.addView(btn("An") { send("on") }, LinearLayout.LayoutParams(0, -2, 1f))
        row1.addView(btn("Aus") { send("off") }, LinearLayout.LayoutParams(0, -2, 1f))
        col.addView(row1)
        val colors = listOf(0xFF0000, 0x00FF00, 0x0000FF, 0xFFFFFF, 0x8000FF, 0x00FFFF, 0xFF6000)
        val row2 = LinearLayout(this).apply { gravity = Gravity.CENTER }
        for (c in colors) {
            row2.addView(TextView(this).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFF000000.toInt() or c) }
                setOnClickListener { send("color ${c shr 16 and 255} ${c shr 8 and 255} ${c and 255}") }
            }, LinearLayout.LayoutParams(dp(40), dp(40)).apply { setMargins(dp(5), dp(8), dp(5), dp(8)) })
        }
        col.addView(row2)
        setContentView(ScrollView(this).apply { setBackgroundColor(0xFF111111.toInt()); addView(col) })
        askPermissions()
    }

    private fun send(cmd: String) {
        val s = LightService.instance
        if (s == null) { start(); h.postDelayed({ LightService.instance?.command(cmd) }, 3000) } else s.command(cmd)
    }

    private fun start() {
        if (!hasPerms()) { askPermissions(); return }
        startForegroundService(Intent(this, LightService::class.java))
    }

    private fun perms(): Array<String> = if (Build.VERSION.SDK_INT >= 31)
        arrayOf("android.permission.BLUETOOTH_SCAN", "android.permission.BLUETOOTH_CONNECT") +
            (if (Build.VERSION.SDK_INT >= 33) arrayOf("android.permission.POST_NOTIFICATIONS") else emptyArray())
    else arrayOf("android.permission.ACCESS_FINE_LOCATION")

    private fun hasPerms() = perms().filter { !it.endsWith("NOTIFICATIONS") }
        .all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    private fun askPermissions() { if (!hasPerms()) requestPermissions(perms(), 1) else start() }

    override fun onRequestPermissionsResult(rc: Int, p: Array<out String>, r: IntArray) {
        if (hasPerms()) start()
    }

    override fun onResume() { super.onResume(); h.post(tick) }
    override fun onPause() { super.onPause(); h.removeCallbacks(tick) }
}
