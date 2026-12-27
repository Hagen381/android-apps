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
        Theme.load(this)
        BtWatch.start(this)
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
            if (inst?.performGlobalAction(a) == true) return
            // Dienst aus: einschalten und den Tastendruck gleich nachholen
            if (inst == null && enable(ctx)) {
                h.postDelayed({ if (inst?.performGlobalAction(a) != true) hint(ctx) }, 1500)
                return
            }
            hint(ctx)
        }
        private fun hint(ctx: Context) = Toast.makeText(ctx, "Tasten-Dienst von Vigo Start ist nicht eingeschaltet", Toast.LENGTH_LONG).show()

        private val h = Handler(Looper.getMainLooper())
        /** Android schaltet den Dienst ab, wenn das Radio die App beim Ausschalten beendet: nach jedem Start prüfen. */
        fun guard(ctx: Context) {
            val app = ctx.applicationContext
            for (s in longArrayOf(4, 15, 45)) h.postDelayed({ if (inst == null) enable(app) }, s * 1000)
        }
        /** Nur diesen Dienst eintragen, andere Bedienungshilfen bleiben. Braucht das per ADB gegebene Recht. */
        private fun enable(ctx: Context): Boolean = try {
            val cr = ctx.contentResolver
            val key = android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            val me = android.content.ComponentName(ctx, KeysService::class.java).flattenToString()
            val others = (android.provider.Settings.Secure.getString(cr, key) ?: "").split(':').filter { it.isNotEmpty() && it != me }
            // Schon eingetragen, aber nicht verbunden: erst austragen, damit Android neu verbindet
            android.provider.Settings.Secure.putString(cr, key, others.joinToString(":"))
            android.provider.Settings.Secure.putString(cr, key, (others + me).joinToString(":"))
            android.provider.Settings.Secure.putInt(cr, android.provider.Settings.Secure.ACCESSIBILITY_ENABLED, 1)
            android.util.Log.i("VigoKeys", "Tasten-Dienst eingeschaltet")
            true
        } catch (e: SecurityException) { android.util.Log.w("VigoKeys", "Recht fehlt: ${e.message}"); false }
        fun recents(ctx: Context) = act(ctx, GLOBAL_ACTION_RECENTS)
        fun back(ctx: Context) = act(ctx, GLOBAL_ACTION_BACK)
    }
}

/** Nach dem Verbinden des Handys: WLAN sofort suchen lassen, bis der Hotspot da ist (höchstens 90 s). */
object WifiKick {
    private val h = Handler(Looper.getMainLooper())
    private var until = 0L
    /** WLAN von Hand ausgeschaltet: nicht selbst wieder einschalten, bis das Radio das nächste Mal angeht. */
    @Volatile var hold = false
    fun start(ctx: Context) {
        if (hold) return
        val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        until = SystemClock.elapsedRealtime() + 90_000
        h.removeCallbacksAndMessages(null)
        h.post(object : Runnable {
            override fun run() {
                try {
                    if (hold) return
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

/**
 * Helligkeit automatisch: ab Sonnenaufgang Tag (ganz hell), ab 15 min nach Sonnenuntergang Nacht (ganz dunkel).
 * Schaltet nur beim Wechsel – wer zwischendurch von Hand umstellt, behält das bis zum nächsten Wechsel.
 * Sonnenzeiten aus der letzten GPS-Position des Radios (ohne Position: Mitte Thailand).
 */
object DayNight {
    private val h = Handler(Looper.getMainLooper())
    private var started = false

    fun start(ctx: Context) {
        if (started) return
        started = true
        val app = ctx.applicationContext
        h.postDelayed(object : Runnable {
            override fun run() { tick(app); h.postDelayed(this, 60_000) }
        }, 3000)
    }

    private fun tick(ctx: Context) {
        try {
            if (!android.provider.Settings.System.canWrite(ctx)) return
            val night = isNightNow(ctx)
            val sp = ctx.getSharedPreferences("start", Context.MODE_PRIVATE)
            val phase = if (night) "nacht" else "tag"
            if (sp.getString("auto_phase", null) == phase) return
            val cr = ctx.contentResolver
            android.provider.Settings.System.putInt(cr, android.provider.Settings.System.SCREEN_BRIGHTNESS_MODE, android.provider.Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
            android.provider.Settings.System.putInt(cr, android.provider.Settings.System.SCREEN_BRIGHTNESS, if (night) 5 else 255)
            sp.edit().putString("auto_phase", phase).putBoolean("night", night).apply()
            PhoneInfo.listener?.invoke()  // obere Leiste auffrischen (Tag/Nacht-Knopf, Regler)
        } catch (_: Exception) { }
    }

    private fun isNightNow(ctx: Context): Boolean {
        var lat = 13.0; var lon = 100.5
        try {
            val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as android.location.LocationManager
            val l = lm.getLastKnownLocation(android.location.LocationManager.GPS_PROVIDER)
                ?: lm.getLastKnownLocation(android.location.LocationManager.NETWORK_PROVIDER)
            if (l != null) { lat = l.latitude; lon = l.longitude }
        } catch (_: Exception) { }
        val c = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"))
        val nowUtcMin = c.get(java.util.Calendar.HOUR_OF_DAY) * 60.0 + c.get(java.util.Calendar.MINUTE)
        val (rise, set) = sunUtcMinutes(c.get(java.util.Calendar.DAY_OF_YEAR), lat, lon)
        // auf 0..1440 relativ zum Sonnenaufgang legen (Thailand: Untergang liegt in UTC nach Aufgang)
        fun rel(m: Double) = ((m - rise) % 1440 + 1440) % 1440
        return rel(nowUtcMin) > rel(set + 15)
    }

    /** Sonnenauf- und -untergang in UTC-Minuten (NOAA-Näherung). */
    private fun sunUtcMinutes(doy: Int, lat: Double, lon: Double): Pair<Double, Double> {
        val g = 2 * Math.PI / 365 * (doy - 1)
        val eqt = 229.18 * (0.000075 + 0.001868 * Math.cos(g) - 0.032077 * Math.sin(g) - 0.014615 * Math.cos(2 * g) - 0.040849 * Math.sin(2 * g))
        val decl = 0.006918 - 0.399912 * Math.cos(g) + 0.070257 * Math.sin(g) - 0.006758 * Math.cos(2 * g) + 0.000907 * Math.sin(2 * g) - 0.002697 * Math.cos(3 * g) + 0.00148 * Math.sin(3 * g)
        val la = Math.toRadians(lat)
        val ha = Math.toDegrees(Math.acos((Math.cos(Math.toRadians(90.833)) / (Math.cos(la) * Math.cos(decl)) - Math.tan(la) * Math.tan(decl)).coerceIn(-1.0, 1.0)))
        val rise = 720 - 4 * (lon + ha) - eqt
        val set = 720 - 4 * (lon - ha) - eqt
        return rise to set
    }
}
