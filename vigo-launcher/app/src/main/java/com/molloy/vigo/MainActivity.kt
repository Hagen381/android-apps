package com.molloy.vigo

import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Startbildschirm „Sport Digital“, Aufteilung 3: Toyota-Zeichen rechts frei, links Uhr und Musik. */
class MainActivity : Activity() {
    private val h = Handler(Looper.getMainLooper())
    // Lebenszeichen an Vigo Licht, solange das Radio an ist (sonst beendet sich die App nach 3 Min.)
    private val heartbeat = object : Runnable {
        override fun run() { LightLink.send(this@MainActivity, "ping"); PhoneInfo.autoConnect(this@MainActivity); PhoneInfo.askBridge(this@MainActivity); AudioSwitch.refresh(this@MainActivity); h.postDelayed(this, 30_000) }
    }
    // Ladestand und Ladekabel öfter abfragen, damit der Blitz bald nach dem Einstecken erscheint
    private val akkuTick = object : Runnable {
        override fun run() { PhoneInfo.askIfOld(this@MainActivity); h.postDelayed(this, 10_000) }
    }
    private lateinit var clock: TextView
    private lateinit var date: TextView
    private lateinit var card: MusicCard
    private lateinit var pWifi: Pill
    private lateinit var pBt: Pill
    private lateinit var btPanel: BtPanel
    private lateinit var wifiPanel: WifiPanel
    private lateinit var pNight: Pill
    private lateinit var pAudio: Pill
    private lateinit var stBt: ImageView
    private lateinit var stWifi: ImageView
    private lateinit var stGps: ImageView
    private val ST_OFF = 0xFF8E8E8E.toInt()
    @Volatile private var lastFix = 0L
    private val gpsL = object : android.location.LocationListener {
        override fun onLocationChanged(l: android.location.Location) { lastFix = android.os.SystemClock.elapsedRealtime() }
        override fun onStatusChanged(p: String?, s: Int, b: Bundle?) {}
        override fun onProviderEnabled(p: String) {}
        override fun onProviderDisabled(p: String) {}
    }
    private lateinit var bright: android.widget.SeekBar
    private val onAudio: () -> Unit = { val (i, t, a) = AudioSwitch.look(); pAudio.set(i, t, a) }
    private lateinit var badge: PhoneBadge
    private lateinit var outText: TextView
    private var ticks = 0
    private val tick = object : Runnable {
        override fun run() {
            refreshClock(); card.refreshProgress()
            if (++ticks % 5 == 0) refreshStatus()
            h.postDelayed(this, 1000)
        }
    }
    private val onMedia: () -> Unit = { card.refresh(); refreshStatus() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        h.post(heartbeat); h.postDelayed(akkuTick, 10_000)
        TapGlow.register(application)
        window.decorView.background = GrillBg(this, 0.735f, true)
        ReverseService.start(this)
        PhoneInfo.init(this)

        val root = FrameLayout(this).apply {
            background = GrillBg(this@MainActivity, 0.735f, true)
            setPadding(dp(26), dp(18), dp(26), dp(24))
        }

        // Obere Leiste (ersetzt die System-Statusleiste): links Schalter, rechts Helligkeit, Verbindungen, Zurück
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        fun pill(p: Pill) = top.addView(p.apply { tx.textSize = 17f; setPadding(dp(10), 0, dp(12), 0) },
            LinearLayout.LayoutParams(-2, dp(46)).apply { rightMargin = dp(8) })
        pWifi = Pill(this, R.drawable.ic_wifi, "WLAN") { wifiPanel.toggle() }
        pBt = Pill(this, R.drawable.ic_bt, "Bluetooth") { btPanel.toggle() }
        pill(pWifi); pill(pBt)
        pill(Pill(this, R.drawable.ic_apps, "Apps") { startActivity(Intent(this, AppsActivity::class.java)) })
        pill(Pill(this, R.drawable.ic_tune, "Klang") { launchPackage(PKG_AUDIO) })
        pNight = Pill(this, R.drawable.ic_sun, "Tag") { toggleNight() }
        pill(pNight)
        // Farbschema Rot / Blau / Schwarz-Weiß
        pill(Pill(this, R.drawable.ic_light, Theme.NAMES[Theme.look]) {
            Theme.set(this, (Theme.look + 1) % 3)
            recreate()
        })
        pAudio = Pill(this, R.drawable.ic_car, "Auto") { pAudio.set(R.drawable.ic_car, "…", false); AudioSwitch.toggle(this) }
        pill(pAudio)
        top.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        top.addView(icon(R.drawable.ic_sun, Sport.RED_SOFT, 18))
        bright = android.widget.SeekBar(this).apply {
            max = 255
            progressTintList = android.content.res.ColorStateList.valueOf(Sport.RED)
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(tc(0x55FF3A24))
            thumbTintList = android.content.res.ColorStateList.valueOf(Sport.RED)
            setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: android.widget.SeekBar, v: Int, user: Boolean) { if (user) setBrightness(v.coerceAtLeast(1)) }
                override fun onStartTrackingTouch(s: android.widget.SeekBar) {}
                override fun onStopTrackingTouch(s: android.widget.SeekBar) {}
            })
        }
        top.addView(bright, LinearLayout.LayoutParams(dp(140), dp(40)).apply { rightMargin = dp(10) })
        // Verbindungen: rot = verbunden, grau = nicht verbunden
        stBt = icon(R.drawable.ic_bt, ST_OFF, 24); stWifi = icon(R.drawable.ic_wifi, ST_OFF, 24); stGps = icon(R.drawable.ic_gps, ST_OFF, 24)
        for (v in listOf(stBt, stWifi, stGps)) top.addView(v, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(12) })
        // Zurück-Pfeil im eigenen Stil
        top.addView(Pill(this, R.drawable.ic_back, "") { KeysService.back(this) }.apply {
            tx.visibility = View.GONE; setPadding(dp(16), 0, dp(16), 0)
        }, LinearLayout.LayoutParams(-2, dp(46)))
        root.addView(top, FrameLayout.LayoutParams(-1, dp(48), Gravity.TOP))

        // Handy und Akku: eine Zeile tiefer rechts
        badge = PhoneBadge(this, big = true)
        root.addView(badge, FrameLayout.LayoutParams(-2, dp(48), Gravity.TOP or Gravity.END).apply { topMargin = dp(60) })

        // Schnellziele: kleine Knöpfe rechts unter dem Handy; Maps läuft im Mirror
        fun ziel(res: Int, text: String, nr: Int, top: Int) = root.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            background = withRipple(ChamferBg(this@MainActivity, 12f, false))
            contentDescription = "Navigation: $text"; isClickable = true
            setOnClickListener { startActivity(Intent(this@MainActivity, NaviActivity::class.java).putExtra(NaviActivity.EXTRA_MIRROR, true).putExtra(NaviActivity.EXTRA_ZIEL, nr)) }
            addView(icon(res, Sport.RED, 26))
            addView(sportLabel(text, 19f, Col.WHITE, exo(true)).apply { setPadding(dp(10), 0, 0, 0) })
        }, FrameLayout.LayoutParams(dp(154), dp(56), Gravity.TOP or Gravity.END).apply { topMargin = dp(top) })
        ziel(R.drawable.ic_gym, "Gym", 1, 130)
        ziel(R.drawable.ic_home, "Zu Hause", 2, 196)

        // Links oben: Uhr und Datum
        val cbox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        clock = sportLabel("00:00", 120f, Col.WHITE, orbitron()).apply {
            ellipsize = null  // Uhr nie mit „…“ abschneiden
            setShadowLayer(dpf(22f), 0f, 0f, tc(0xFFFF2A14.toInt()))
            isLongClickable = true
            setOnLongClickListener { launchPackage(PKG_SETTINGS); true }
        }
        date = sportLabel("", 21f, Sport.RED_SOFT, exo()).apply {
            letterSpacing = 0.19f
            isLongClickable = true
            setOnLongClickListener { startActivity(Intent(this@MainActivity, SetupActivity::class.java)); true }
        }
        cbox.addView(clock, LinearLayout.LayoutParams(-2, -2))  // eigene Breite, nicht die der Datumszeile
        // Außentemperatur neben dem Datum (Wetterdienst), leer solange kein aktueller Wert da ist
        outText = sportLabel("", 21f, Sport.PALE, exo(true)).apply { setPadding(dp(18), 0, 0, 0) }
        val dateRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        dateRow.addView(date); dateRow.addView(outText)
        cbox.addView(dateRow, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(10); leftMargin = dp(6) })
        root.addView(cbox, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply {
            topMargin = dp(88); leftMargin = dp(6)
        })

        // Musik links in der Mitte
        card = MusicCard(this)
        root.addView(card, FrameLayout.LayoutParams(dp(700), dp(150), Gravity.TOP or Gravity.START).apply {
            topMargin = dp(282)
        })

        // Unten: fünf Kacheln; „Fahrzeug“ öffnet den Tacho, dort Umschalter zur Telemetrie
        fun tile(res: Int, text: String, open: () -> Unit) = res to (text to open)
        val bottom = tileRow(listOf(
            tile(R.drawable.ic_speed, "Fahrzeug") { startActivity(Intent(this, TachoActivity::class.java)) },
            tile(R.drawable.ic_nav, "Navigation") { launchPackage(PKG_MAPS) },
            tile(R.drawable.ic_music, "Musik") { startActivity(Intent(this, PlayerActivity::class.java)) },
            tile(R.drawable.ic_cast, "Mirror") { startActivity(Intent(this, NaviActivity::class.java).putExtra(NaviActivity.EXTRA_MIRROR, true)) },
            tile(R.drawable.ic_light, "Glow") { startActivity(Intent(this, LightActivity::class.java)) }))
        root.addView(bottom, FrameLayout.LayoutParams(-1, dp(118), Gravity.BOTTOM))

        setContentView(root)
        btPanel = BtPanel(this)
        addContentView(btPanel, android.view.ViewGroup.LayoutParams(-1, -1))
        wifiPanel = WifiPanel(this)
        addContentView(wifiPanel, android.view.ViewGroup.LayoutParams(-1, -1))
        btPanel.onShow = { wifiPanel.hide() }; wifiPanel.onShow = { btPanel.hide() }
    }

    override fun onResume() {
        super.onResume()
        MediaHub.listen(this, onMedia)
        PhoneInfo.listener = { refreshStatus() }
        card.refresh(); refreshStatus()
        AudioSwitch.listeners += onAudio; onAudio(); AudioSwitch.refresh(this)
        PhoneInfo.autoConnect(this)
        try { (getSystemService(Context.LOCATION_SERVICE) as android.location.LocationManager).requestLocationUpdates(android.location.LocationManager.GPS_PROVIDER, 5000L, 0f, gpsL) }
        catch (_: SecurityException) { try { requestPermissions(arrayOf(android.Manifest.permission.ACCESS_FINE_LOCATION), 7) } catch (_: Exception) { } }
        catch (_: Exception) { }
        h.post(tick)
        preloadMaps()
    }

    override fun onPause() {
        super.onPause()
        try { (getSystemService(Context.LOCATION_SERVICE) as android.location.LocationManager).removeUpdates(gpsL) } catch (_: Exception) { }
        MediaHub.unlisten(this, onMedia)
        PhoneInfo.listener = null
        h.removeCallbacks(tick)
        AudioSwitch.listeners -= onAudio
    }

    /**
     * Maps vorladen: einmal kurz nach dem Hochfahren Maps öffnen (lädt Karte, holt GPS-Fix)
     * und nach 8 s wieder zum Startbildschirm. Beim späteren Antippen ist Maps dann sofort da.
     */
    private fun preloadMaps() {
        if (preloadDone) return
        preloadDone = true
        val sp = getSharedPreferences("start", MODE_PRIVATE)
        if (!sp.getBoolean("preloadMaps", true)) return
        if (android.os.SystemClock.elapsedRealtime() > 5 * 60_000L) return   // nur direkt nach dem Hochfahren
        h.postDelayed({
            if (ReverseService.reverseActive) return@postDelayed
            launchPackage(PKG_MAPS)
            h.postDelayed({
                if (!ReverseService.reverseActive) startActivity(Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_NO_ANIMATION))
            }, 8000)
        }, 3000)
    }

    companion object { @Volatile var preloadDone = false }

    @Deprecated("Startbildschirm: Zurück bleibt hier")
    override fun onBackPressed() { btPanel.hide(); wifiPanel.hide() /* Startbildschirm – sonst nichts tun */ }

    private fun refreshClock() {
        val now = Date()
        clock.text = SimpleDateFormat("HH:mm", Locale.GERMANY).format(now)
        date.text = SimpleDateFormat("EEEE, d. MMMM", Locale.GERMANY).format(now).uppercase(Locale.GERMANY)
        Weather.askIfOld(this) { refreshClock() }
        outText.text = Weather.now()?.let { "$it °C" } ?: ""
    }

    private fun openSetting(action: String) {
        try { startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        catch (_: Exception) { launchPackage(PKG_SETTINGS) }
    }

    // ---- Tag / Nacht und Helligkeitsregler ----
    private fun isNight() = getSharedPreferences("start", MODE_PRIVATE).getBoolean("night", false)

    private fun canWrite(): Boolean {
        if (Settings.System.canWrite(this)) return true
        android.widget.Toast.makeText(this, "Bitte „Systemeinstellungen ändern“ für Vigo Start erlauben",
            android.widget.Toast.LENGTH_LONG).show()
        try { startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName"))) }
        catch (_: Exception) { }
        return false
    }

    private fun setBrightness(v: Int) {
        if (!canWrite()) return
        try {
            Settings.System.putInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
            Settings.System.putInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, v.coerceIn(1, 255))
        } catch (_: Exception) { }
    }

    /** Tag = ganz hell, Nacht = ganz dunkel. Mit dem Regler lässt sich danach feinjustieren. */
    private fun toggleNight() {
        if (!canWrite()) return
        val night = !isNight()
        setBrightness(if (night) 5 else 255)
        getSharedPreferences("start", MODE_PRIVATE).edit().putBoolean("night", night).apply()
        refreshStatus()
    }

    private fun refreshStatus() {
        if (::btPanel.isInitialized) btPanel.refresh()
        if (::wifiPanel.isInitialized) wifiPanel.refresh()
        try { bright.progress = Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, 255) } catch (_: Exception) { }
        val gpsOn = try {
            (getSystemService(Context.LOCATION_SERVICE) as android.location.LocationManager).isProviderEnabled(android.location.LocationManager.GPS_PROVIDER)
        } catch (_: Exception) { false }
        val wifiOn = try {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            wm.isWifiEnabled && (wm.connectionInfo?.networkId ?: -1) != -1
        } catch (_: Exception) { false }
        pWifi.set(R.drawable.ic_wifi, "WLAN", wifiOn)
        val btOn = try { BluetoothAdapter.getDefaultAdapter()?.isEnabled == true } catch (_: Exception) { false }
        pBt.set(R.drawable.ic_bt, "Bluetooth", btOn)
        if (isNight()) pNight.set(R.drawable.ic_moon, "Nacht", true) else pNight.set(R.drawable.ic_sun, "Tag", true)

        val name = PhoneInfo.shownName() ?: if (MediaHub.track.title.isNotBlank()) "Handy verbunden" else null
        badge.fallback = name; badge.refresh()
        stBt.setColorFilter(if (name != null) Sport.RED else ST_OFF)
        stWifi.setColorFilter(if (wifiOn) Sport.RED else ST_OFF)
        stGps.setColorFilter(if (gpsOn && android.os.SystemClock.elapsedRealtime() - lastFix < 20_000) Sport.RED else ST_OFF)
    }
}

/**
 * Verbundenes Handy: Name über die Bluetooth-Profile des Radios (HFP-Client 16, A2DP-Sink 11),
 * Akkustand über die HFP-Meldungen des Handys (0–5 Stufen) oder die Geräte-Akkuanzeige.
 */
object PhoneInfo {
    private var hfp: BluetoothProfile? = null
    private var a2dp: BluetoothProfile? = null
    @Volatile private var lastBattery = -1
    @Volatile private var lastAddr: String? = null
    // Genauer Wert von der Brücke in „Vigo Navi“ (Bluetooth liefert nur 5 Stufen)
    @Volatile private var bridgeBattery = -1
    @Volatile private var bridgeTime = 0L
    @Volatile private var bridgeCharging = false
    /** Bluetooth-Name des Handys, von dem der Brücken-Akku stammt (nur diesem Gerät zuordnen). */
    @Volatile private var bridgeName = ""
    private val pool = java.util.concurrent.Executors.newSingleThreadExecutor()

    /** true nach Trennen/Wechsel von Hand: Brücke auf dem Handy verbindet dann nicht selbst neu (bis Zündung neu). */
    @Volatile var btHold = false

    fun bridgeSend(ctx: Context, msg: String) {
        val app = ctx.applicationContext
        pool.execute {
            try { java.net.DatagramSocket().use { s -> s.broadcast = true; val q = msg.toByteArray()
                for (a in LightLink.targets(app)) try { s.send(java.net.DatagramPacket(q, q.size, a, 27185)) } catch (_: Exception) { } } } catch (_: Exception) { }
        }
    }

    fun heartbeat(ctx: Context) = bridgeSend(ctx, "VIGONAVI-HALLO ${if (btHold || !BtWatch.isOn()) 1 else 0}")

    /** Fragt die Brücke nach dem genauen Akkustand; meldet sich danach über [listener]. */
    fun askBridge(ctx: Context) {
        val app = ctx.applicationContext
        lastAsk = android.os.SystemClock.elapsedRealtime()
        pool.execute {
            try {
                java.net.DatagramSocket().use { s ->
                    s.broadcast = true; s.soTimeout = 1500
                    val q = "VIGONAVI-AKKU?".toByteArray()
                    for (a in LightLink.targets(app)) try { s.send(java.net.DatagramPacket(q, q.size, a, 27185)) } catch (_: Exception) { }
                    val buf = ByteArray(256); val pk = java.net.DatagramPacket(buf, buf.size)
                    s.receive(pk)
                    val parts = String(pk.data, 0, pk.length).removePrefix("AKKU ").split("\t")
                    val a = parseAkku(parts[0]); val v = a.first
                    if (v in 0..100) { bridgeBattery = v; bridgeCharging = a.second; bridgeName = parts.getOrNull(1)?.trim() ?: ""; bridgeTime = android.os.SystemClock.elapsedRealtime() }
                    parts.getOrNull(2)?.trim()?.split(" ")?.let { hp -> heat(app, hp[0].toIntOrNull() ?: 0, hp.getOrNull(1)?.toIntOrNull() ?: 0) }
                }
            } catch (_: Exception) { }
            android.os.Handler(android.os.Looper.getMainLooper()).post { listener?.invoke() }
        }
    }
    var listener: (() -> Unit)? = null

    // ---------- Anzeige „verbundenes Handy“ auf allen Seiten ----------
    @Volatile private var lastAsk = 0L
    /** Brücke nur fragen, wenn die Startseite es nicht gerade getan hat. */
    fun askIfOld(ctx: Context) { if (lastAsk == 0L || android.os.SystemClock.elapsedRealtime() - lastAsk > 9_000) askBridge(ctx) }
    private fun fresh() = bridgeTime > 0 && android.os.SystemClock.elapsedRealtime() - bridgeTime < 3 * 60_000
    /** Name über Bluetooth, sonst das Handy, dessen Vigo-Connector über WLAN antwortet. */
    fun shownName(): String? = name() ?: bridgeName.takeIf { fresh() && it.isNotEmpty() }
    fun shownBattery(): Int = if (device() != null) battery() else if (fresh() && bridgeName.isNotEmpty()) bridgeBattery else -1
    /** Akkutemperatur in °C, 0 = unbekannt; nur vom Handy, das auch angezeigt wird. */
    fun temp(): Int = if (fresh() && bridgeName.isNotEmpty() && bridgeName == shownName()) heatTemp else 0
    /** Hängt das angezeigte Handy am Strom? Weiß nur der Vigo-Connector, Bluetooth meldet es nicht. */
    fun charging(): Boolean = bridgeCharging && fresh() && bridgeName.isNotEmpty() && bridgeName == shownName()
    private var started = false

    /** Hitzeschutz des Handys (vom Vigo-Connector): 0 normal, 1 warm, 2 zu heiß (Mirror aus). */
    @Volatile var heatLevel = 0
    @Volatile var heatTemp = 0
    fun heat(ctx: Context, lvl: Int, temp: Int) {
        val old = heatLevel; heatLevel = lvl; heatTemp = temp
        if (lvl == old) return
        val msg = when {
            lvl == 2 -> "Handy zu heiß ($temp °C) – Mirror ist aus, bis es abgekühlt ist"
            lvl == 1 && old == 0 -> "Handy wird heiß ($temp °C) – Kühlmodus an. Aus der Sonne nehmen, Ladekabel abziehen"
            lvl == 0 && old == 2 -> "Handy abgekühlt – Mirror geht wieder"
            else -> return
        }
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            android.widget.Toast.makeText(ctx.applicationContext, msg, android.widget.Toast.LENGTH_LONG).show()
        }
    }

    private var appCtx: Context? = null

    /** Kein Handy verbunden → das zuletzt verbundene (sonst ein gekoppeltes Telefon) aktiv über HFP und A2DP verbinden. */
    fun autoConnect(ctx: Context) {
        if (manualOff != null) return
        if (device() != null) return
        try {
            val a = BluetoothAdapter.getDefaultAdapter() ?: return
            if (!a.isEnabled) return
            val addr = ctx.getSharedPreferences("start", Context.MODE_PRIVATE).getString("phoneAddr", null)
            val d = a.bondedDevices.firstOrNull { it.address == addr }
                ?: a.bondedDevices.firstOrNull { it.bluetoothClass?.majorDeviceClass == android.bluetooth.BluetoothClass.Device.Major.PHONE }
                ?: return
            for (p in listOf(hfp, a2dp)) try { p?.javaClass?.getMethod("connect", BluetoothDevice::class.java)?.invoke(p, d) } catch (_: Throwable) { }
        } catch (_: Exception) { }
    }

    fun init(ctx: Context) {
        if (started) return
        started = true
        val app = ctx.applicationContext
        appCtx = app
        try {
            val a = BluetoothAdapter.getDefaultAdapter()
            if (a != null) {
                // Bluetooth-Name des Radios: „Vigo“ statt „Car BT“ (Wunsch Hagen 20.12.2026)
                try { if (a.isEnabled && a.name != "Vigo") a.name = "Vigo" } catch (_: Exception) { }
                val l = object : BluetoothProfile.ServiceListener {
                    override fun onServiceConnected(p: Int, proxy: BluetoothProfile) {
                        if (p == 16) hfp = proxy else a2dp = proxy
                        autoConnect(app)
                        listener?.invoke()
                    }
                    override fun onServiceDisconnected(p: Int) { if (p == 16) hfp = null else a2dp = null }
                }
                a.getProfileProxy(app, l, 16)
                a.getProfileProxy(app, l, 11)
            }
        } catch (_: Exception) { }
        val f = IntentFilter().apply {
            addAction("android.bluetooth.headsetclient.profile.action.AG_EVENT")
            addAction("android.bluetooth.device.action.BATTERY_LEVEL_CHANGED")
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        try {
            app.registerReceiver(object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) {
                    when (i.action) {
                        BluetoothDevice.ACTION_ACL_DISCONNECTED -> lastBattery = -1
                        BluetoothDevice.ACTION_ACL_CONNECTED -> WifiKick.start(c)
                        Intent.ACTION_SCREEN_ON -> { WifiKick.hold = false; manualOff = null; btHold = false; heartbeat(c); autoConnect(c) }
                        "android.bluetooth.device.action.BATTERY_LEVEL_CHANGED" -> {
                            val v = i.getIntExtra("android.bluetooth.device.extra.BATTERY_LEVEL", -1)
                            if (v in 0..100) lastBattery = v
                        }
                        else -> {
                            val v = i.getIntExtra("android.bluetooth.headsetclient.extra.BATTERY_LEVEL", -1)
                            if (v in 0..5) lastBattery = v * 20
                        }
                    }
                    listener?.invoke()
                }
            }, f)
        } catch (_: Exception) { }
    }

    fun connectedAddr(): String? = try { device()?.address } catch (_: Exception) { null }

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("bt", Context.MODE_PRIVATE)
    fun lastSeen(c: Context, addr: String) = prefs(c).getLong("seen_$addr", 0L)
    fun lastBattery(c: Context, addr: String) = prefs(c).getInt("bat_$addr", -1)

    /** Von Hand getrennt: Adresse; solange gesetzt, verbindet autoConnect nicht neu (bis Antippen oder Zündung neu). */
    @Volatile var manualOff: String? = null

    fun disconnect(c: Context, d: BluetoothDevice) {
        manualOff = d.address
        btHold = true; heartbeat(c)
        Thread {
            for (p in listOf(a2dp, hfp)) try { p?.javaClass?.getMethod("disconnect", BluetoothDevice::class.java)?.invoke(p, d) } catch (_: Throwable) { }
        }.start()
    }

    /** Anderes gekoppeltes Gerät aktiv schalten: aktuelles trennen, dann HFP und A2DP mit dem neuen verbinden. */
    fun connectTo(c: Context, d: BluetoothDevice) {
        manualOff = null
        btHold = true; heartbeat(c)
        val cur = device()
        Thread {
            try {
                if (cur != null && cur.address != d.address) {
                    for (p in listOf(hfp, a2dp)) try { p?.javaClass?.getMethod("disconnect", BluetoothDevice::class.java)?.invoke(p, cur) } catch (_: Throwable) { }
                    Thread.sleep(1500)
                }
                for (p in listOf(hfp, a2dp)) try { p?.javaClass?.getMethod("connect", BluetoothDevice::class.java)?.invoke(p, d) } catch (_: Throwable) { }
                c.applicationContext.getSharedPreferences("start", Context.MODE_PRIVATE).edit().putString("phoneAddr", d.address).apply()
            } catch (_: Throwable) { }
        }.start()
    }

    private fun device(): BluetoothDevice? =
        try { hfp?.connectedDevices?.firstOrNull() ?: a2dp?.connectedDevices?.firstOrNull() } catch (_: Exception) { null }

    fun name(): String? {
        val d = device() ?: return null
        if (d.address != lastAddr) { lastAddr = d.address; lastBattery = -1
            appCtx?.getSharedPreferences("start", Context.MODE_PRIVATE)?.edit()?.putString("phoneAddr", d.address)?.apply() }
        appCtx?.let { prefs(it).edit().putLong("seen_${d.address}", System.currentTimeMillis()).apply() }
        return try { d.name?.takeIf { it.isNotBlank() } ?: d.address } catch (_: Exception) { "Handy" }
    }

    fun battery(): Int {
        val d = device() ?: return -1
        val v = batteryRaw(d)
        if (v >= 0) appCtx?.let { prefs(it).edit().putInt("bat_${d.address}", v).apply() }
        return v
    }

    private fun batteryRaw(d: BluetoothDevice): Int {
        if (bridgeBattery >= 0 && android.os.SystemClock.elapsedRealtime() - bridgeTime < 3 * 60_000 && bridgeName.isNotEmpty() && bridgeName == (try { d.name } catch (_: Exception) { null })) return bridgeBattery
        try {
            val v = d.javaClass.getMethod("getBatteryLevel").invoke(d) as Int
            if (v in 0..100) return v
        } catch (_: Throwable) { }
        if (lastBattery >= 0) return lastBattery
        try {
            val p = hfp ?: return -1
            val b = p.javaClass.getMethod("getCurrentAgEvents", BluetoothDevice::class.java).invoke(p, d) as? Bundle
            val v = b?.getInt("android.bluetooth.headsetclient.extra.BATTERY_LEVEL", -1) ?: -1
            if (v in 0..5) { lastBattery = v * 20; return lastBattery }
        } catch (_: Throwable) { }
        return -1
    }
}

/** Musikkarte im Stil C: Cover, Titel, Interpret, Fortschritt, Tasten. Tippen öffnet den Player ([open] = etwas anderes); [narrow] = Tasten unter dem Titel. */
class MusicCard(private val a: Activity, narrow: Boolean = false, open: (() -> Unit)? = null) : LinearLayout(a) {
    private val cover = ImageView(a)
    private val title = a.sportLabel("", 26f, Col.WHITE, a.exo(true))
    private val sub = a.sportLabel("", 19f, Sport.RED_TEXT, a.exo())
    private val bar = ProgressLine(a, 6).apply { trackColor = tc(0x33FF3A24); fillColor = Sport.RED }
    private val playBtn: ImageView

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = a.withRipple(ChamferBg(a, 22f, true))
        setPadding(a.dp(16), a.dp(14), a.dp(14), a.dp(14))
        isClickable = true
        setOnClickListener { if (open != null) open() else a.startActivity(Intent(a, PlayerActivity::class.java)) }

        cover.scaleType = ImageView.ScaleType.CENTER_CROP
        cover.setBackgroundColor(Col.COVER)
        // schmal: obere Zeile Cover und Titel, darunter die Tasten
        val top = if (narrow) LinearLayout(a).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL } else this
        val keys = if (narrow) LinearLayout(a).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER } else this
        val cs = if (narrow) 88 else 120
        top.addView(cover, LayoutParams(a.dp(cs), a.dp(cs)))

        val col = LinearLayout(a).apply { orientation = VERTICAL }
        col.addView(title)
        col.addView(sub, LayoutParams(-1, -2).apply { topMargin = a.dp(4) })
        col.addView(bar, LayoutParams(-1, -2).apply { topMargin = a.dp(14) })
        top.addView(col, LayoutParams(0, -2, 1f).apply { leftMargin = a.dp(if (narrow) 14 else 22); rightMargin = a.dp(if (narrow) 0 else 10) })
        if (narrow) { orientation = VERTICAL; addView(top, LayoutParams(-1, a.dp(92))); addView(keys, LayoutParams(-1, 0, 1f)) }

        keys.addView(a.controlButton(R.drawable.ic_prev, 64, 40, null) { MediaHub.prev(a) }.apply { setColorFilter(Sport.PALE) })
        playBtn = a.controlButton(R.drawable.ic_pause, 72, 50, null) { MediaHub.playPause(a) }.apply { setColorFilter(Col.WHITE) }
        keys.addView(playBtn)
        keys.addView(a.controlButton(R.drawable.ic_next, 64, 40, null) { MediaHub.next(a) }.apply { setColorFilter(Sport.PALE) })
    }

    fun refresh() {
        val t = MediaHub.track
        if (t.title.isBlank()) {
            title.text = "Keine Musik"
            sub.text = if (MediaHub.listenerConnected) "Handy per Bluetooth verbinden"
                       else "Musikzugriff in „Vigo Einrichtung“ erlauben"
        } else {
            title.text = t.title
            sub.text = listOf(t.artist, t.album).filter { it.isNotBlank() }.joinToString(" · ")
                .ifEmpty { if (MediaHub.fromPhone) "am Handy · ${MediaHub.phoneApp}" else "" }
        }
        val art = MediaHub.art
        if (art != null) {
            cover.setImageBitmap(art); cover.clearColorFilter(); cover.setPadding(0, 0, 0, 0)
            cover.scaleType = ImageView.ScaleType.CENTER_CROP
        } else {
            cover.setImageResource(R.drawable.ic_disc); cover.setColorFilter(Sport.RED)
            val p = cover.layoutParams.width / 4; cover.setPadding(p, p, p, p)
            cover.scaleType = ImageView.ScaleType.FIT_CENTER
        }
        playBtn.setImageResource(if (MediaHub.playing) R.drawable.ic_pause else R.drawable.ic_play)
        refreshProgress()
    }

    fun refreshProgress() {
        val d = MediaHub.track.duration
        bar.fraction = if (d > 0) MediaHub.currentPosition().toFloat() / d else 0f
    }
}
