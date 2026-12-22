package com.molloy.vigo

import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.app.Application
import android.content.Context
import android.net.wifi.SupplicantState
import android.net.wifi.WifiManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast

/** App-weit: in allen eigenen Seiten die System-Statusleiste ausblenden – ihre Funktionen stecken in unserer oberen Leiste. */
class VigoApp : Application() {
    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityResumed(a: Activity) = a.hideBars()
            override fun onActivityCreated(a: Activity, b: Bundle?) {}
            override fun onActivityStarted(a: Activity) {}
            override fun onActivityPaused(a: Activity) {}
            override fun onActivityStopped(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
    }
}

@Suppress("DEPRECATION")
fun Activity.hideBars() {
    val v = window.decorView
    val f = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
        View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
    v.systemUiVisibility = f
    v.setOnSystemUiVisibilityChangeListener { vis ->
        if (vis and View.SYSTEM_UI_FLAG_FULLSCREEN == 0) v.postDelayed({ v.systemUiVisibility = f }, 1500)
    }
}

/** Bedienungshilfe nur für zwei Tasten: Zurück und „Zuletzt benutzte Apps“ (geht sonst ohne Systemleiste nicht). */
class KeysService : AccessibilityService() {
    override fun onServiceConnected() { inst = this }
    override fun onAccessibilityEvent(e: AccessibilityEvent?) {}
    override fun onInterrupt() {}
    override fun onDestroy() { inst = null; super.onDestroy() }

    companion object {
        @Volatile var inst: KeysService? = null
        private fun act(ctx: Context, a: Int) {
            val s = inst
            if (s == null || !s.performGlobalAction(a))
                Toast.makeText(ctx, "Tasten-Dienst von Vigo Start ist nicht eingeschaltet", Toast.LENGTH_LONG).show()
        }
        fun recents(ctx: Context) = act(ctx, GLOBAL_ACTION_RECENTS)
        fun back(ctx: Context) = act(ctx, GLOBAL_ACTION_BACK)
    }
}

/** Nach dem Verbinden des Handys: WLAN sofort suchen lassen, bis der Hotspot da ist (höchstens 90 s). */
object WifiKick {
    private val h = Handler(Looper.getMainLooper())
    private var until = 0L
    fun start(ctx: Context) {
        val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        until = SystemClock.elapsedRealtime() + 90_000
        h.removeCallbacksAndMessages(null)
        h.post(object : Runnable {
            override fun run() {
                try {
                    if (!wm.isWifiEnabled) wm.isWifiEnabled = true
                    val ci = wm.connectionInfo
                    val ok = ci != null && ci.networkId != -1 && ci.supplicantState == SupplicantState.COMPLETED
                    if (ok || SystemClock.elapsedRealtime() > until) return
                    @Suppress("DEPRECATION") wm.startScan()
                    wm.reconnect()
                } catch (_: Exception) { }
                h.postDelayed(this, 3000)
            }
        })
    }
}

/**
 * Handy-Hotspot hat Vorrang vor allen anderen WLANs (auch dem Heim-WLAN).
 * Den Namen des Hotspots lernt das Radio selbst: Antwortet die Brücke am Gateway des aktuellen WLANs,
 * ist dieses WLAN der Handy-Hotspot. Ist er in Reichweite und das Radio woanders verbunden, wechselt es hinüber.
 */
object HotspotPrefer {
    private val h = Handler(Looper.getMainLooper())
    private val pool = java.util.concurrent.Executors.newSingleThreadExecutor()
    private var started = false
    private var lastScan = 0L
    private var lastSwitch = 0L
    private fun unq(s: String?) = (s ?: "").removeSurrounding("\"")

    fun start(ctx: Context) {
        if (started) return
        started = true
        val app = ctx.applicationContext
        h.postDelayed(object : Runnable {
            override fun run() { pool.execute { tick(app) }; h.postDelayed(this, 10_000) }
        }, 4000)
    }

    fun ssid(ctx: Context): String? = ctx.getSharedPreferences("start", Context.MODE_PRIVATE).getString("hotspot_ssid", null)

    private fun tick(ctx: Context) {
        try {
            val wm = ctx.getSystemService(Context.WIFI_SERVICE) as WifiManager
            if (!wm.isWifiEnabled) return
            val ci = wm.connectionInfo
            val connected = ci != null && ci.networkId != -1 && ci.supplicantState == SupplicantState.COMPLETED
            val cur = if (connected) unq(ci.ssid) else ""
            val known = ssid(ctx)
            // Lernen: Brücke am Gateway = Handy-Hotspot
            if (connected && cur.isNotBlank() && cur != "<unknown ssid>" && cur != known) {
                val gw = wm.dhcpInfo?.gateway ?: 0
                if (gw != 0 && bridgeAt(gw)) {
                    ctx.getSharedPreferences("start", Context.MODE_PRIVATE).edit().putString("hotspot_ssid", cur).apply()
                    return
                }
            }
            if (known == null || cur == known) return
            val now = SystemClock.elapsedRealtime()
            if (now - lastScan > 30_000) { lastScan = now; @Suppress("DEPRECATION") wm.startScan() }
            val seen = try { wm.scanResults } catch (_: Exception) { emptyList() }
                .filter { it.SSID == known }.maxByOrNull { it.level } ?: return
            if (seen.level < -82) return  // zu schwach, lieber bleiben
            val cfg = try { wm.configuredNetworks } catch (_: Exception) { null }
                ?.firstOrNull { unq(it.SSID) == known } ?: return
            if (now - lastSwitch < 25_000) return  // nach einem Versuch Zeit zum Verbinden lassen
            lastSwitch = now
            wm.enableNetwork(cfg.networkId, true)
            wm.reconnect()
        } catch (_: Exception) { }
    }

    private fun bridgeAt(gw: Int): Boolean = try {
        val ip = java.net.InetAddress.getByAddress(byteArrayOf((gw and 0xff).toByte(), (gw shr 8 and 0xff).toByte(), (gw shr 16 and 0xff).toByte(), (gw shr 24 and 0xff).toByte()))
        java.net.DatagramSocket().use { s ->
            s.soTimeout = 1500
            val q = "VIGONAVI?".toByteArray()
            s.send(java.net.DatagramPacket(q, q.size, ip, 27185))
            val buf = ByteArray(128); val p = java.net.DatagramPacket(buf, buf.size)
            s.receive(p)
            String(p.data, 0, p.length).startsWith("VIGONAVI ")
        }
    } catch (_: Exception) { false }
}
