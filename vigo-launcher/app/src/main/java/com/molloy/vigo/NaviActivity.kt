package com.molloy.vigo

import android.app.Activity
import android.content.Context
import android.media.MediaCodec
import android.media.MediaFormat
import android.net.wifi.WifiManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import kotlin.concurrent.thread

/**
 * Handy-Navi (Test 1): zeigt den unsichtbaren Maps-Bildschirm des Handys (App „Vigo Navi“)
 * im Vollbild. Tippen und Wischen gehen zurück ans Handy, Ton bleibt bei Bluetooth.
 */
class NaviActivity : Activity(), SurfaceHolder.Callback, SplitHost {
    /** Apps, die beim Zurückholen verzerrt dargestellt werden: frisch starten (Tabs stellt die App selbst wieder her). */
    private val RESTART_APPS = setOf("com.duckduckgo.mobile.android")
    /** Eigene Mirror-Kachel: Regenradar (TMD Surat Thani) als Vollbild-Ansicht im Vigo-Connector */
    private val RADAR = "vigo.radar"
    companion object { const val EXTRA_MIRROR = "mirror"; const val EXTRA_ZIEL = "ziel"; var front: NaviActivity? = null; private set
        /** Ein Sendefaden für alle: Berührungen kommen in der richtigen Reihenfolge am Handy an. */
        private val sender = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "steuerung").apply { isDaemon = true } }
    }
    /** Schnellziel, das nach dem Verbinden gestartet wird: 1 = Gym, 2 = Zu Hause, 0 = keins. */
    @Volatile private var ziel = 0
    private var mirror = false
    private lateinit var picker: FrameLayout
    private lateinit var pickerGrid: LinearLayout
    @Volatile private var apps: List<Triple<String, String, android.graphics.Bitmap?>> = emptyList()
    private val main = Handler(Looper.getMainLooper())
    private lateinit var surface: SurfaceView
    private lateinit var info: TextView
    @Volatile private var alive = false
    @Volatile private var video: Socket? = null
    @Volatile private var ctrl: DataOutputStream? = null
    @Volatile private var ctrlSock: Socket? = null
    @Volatile private var vw = 1280
    @Volatile private var vh = 720
    @Volatile private var codec: MediaCodec? = null
    @Volatile private var phoneAddr: InetAddress? = null
    @Volatile private var currentPkg: String? = null
    @Volatile private var lastData = 0L
    // Messwerte fürs Protokoll (logcat VigoMirror)
    @Volatile private var stIn = 0; @Volatile private var stOut = 0; private var stBytes = 0L; private var stWait = 0; private var stT = 0L
    private var holderReady = false
    // Splitscreen: links das Handybild, rechts Start, Tacho, Motor, Musik oder Glow
    private lateinit var stage: FrameLayout
    private lateinit var splitBox: FrameLayout
    private lateinit var gripBox: FrameLayout
    private lateinit var detailBox: FrameLayout
    private lateinit var splitBtn: ImageView
    private var panel: SplitPanel? = null
    private var split = false
    /** 0 = Navi 2/3, 1 = halb und halb, 2 = Navi 1/3 */
    private var splitSize = 1
    private var splitTab = 0
    /** Der Connector kann die Bildgröße im Betrieb ändern (ab 5.22). */
    @Volatile private var flex = false
    /** Nach jedem neuen Bildformat wird geprüft, ob es die gewünschte Breite ist; höchstens viermal nachfragen. */
    @Volatile private var sizeTries = 0
    private var worker: Thread? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Während Mirror läuft: alle 30 s den Hitzeschutz des Handys abfragen (Warnung kommt als Hinweis)
        Thread {
            while (!isFinishing && !isDestroyed) {
                try { Thread.sleep(30_000) } catch (_: InterruptedException) { break }
                phoneAddr?.let { checkHeat(it) }
            }
        }.apply { isDaemon = true }.start()
        mirror = intent.getBooleanExtra(EXTRA_MIRROR, false)
        ziel = if (savedInstanceState == null) intent.getIntExtra(EXTRA_ZIEL, 0) else 0
        val root = FrameLayout(this).apply { setBackgroundColor(0xFF000000.toInt()) }
        surface = SurfaceView(this)
        surface.holder.addCallback(this)
        // Bildfläche endet vor der Leiste rechts (eigener Rand), damit die Knöpfe nichts vom Handybild verdecken
        stage = FrameLayout(this)
        stage.addView(surface, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        root.addView(stage, FrameLayout.LayoutParams(-1, -1).apply { rightMargin = dp(88) })
        stage.addView(ring, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        surface.setOnTouchListener { v, e -> touch(v, e); true }

        info = sportLabel("Suche Handy …", 22f, Sport.PALE, exo(true)).apply {
            gravity = Gravity.CENTER; setSingleLine(false); maxLines = 6
        }
        root.addView(info, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER).apply { leftMargin = dp(60); rightMargin = dp(60) })

        // Schmale Leiste rechts, nur Symbole: Startbildschirm, Zurück, Apps, Beenden (bzw. Maps)
        val bar = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun b(icon: Int, desc: String, f: () -> Unit) = ImageView(this).apply {
            setImageResource(icon); setColorFilter(Sport.RED); scaleType = ImageView.ScaleType.FIT_CENTER
            val p = dp(14); setPadding(p, p, p, p)
            background = withRipple(ChamferBg(this@NaviActivity, 12f, false))
            contentDescription = desc; isClickable = true; setOnClickListener { f() }
        }.also { bar.addView(it, LinearLayout.LayoutParams(dp(60), dp(56)).apply { bottomMargin = dp(10) }) }
        b(R.drawable.ic_home, "Startbildschirm") { finish() }
        b(R.drawable.ic_back, "Zurück") { sendBack() }
        if (mirror) {
            b(R.drawable.ic_apps, "Apps") { showPicker(true) }
            b(R.drawable.ic_close, "App beenden") { killApp() }
        } else b(R.drawable.ic_nav, "Maps") { sendStartApp(PKG_MAPS) }
        splitBtn = b(R.drawable.ic_split, "Splitscreen") { split = !split; applySplit() }
        if (mirror) b(R.drawable.ic_paste, "Einfügen") { paste() }
        bar.addView(PhoneBadge(this, tall = true), LinearLayout.LayoutParams(dp(60), -2).apply { topMargin = dp(4) })
        // Mirror: Auswahl der Handy-Apps (Liste kommt von der Brücke)
        pickerGrid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        picker = FrameLayout(this).apply {
            setBackgroundColor(tc(0xE6100404.toInt())); isClickable = true; visibility = View.GONE
            addView(LinearLayout(this@NaviActivity).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                addView(sportLabel("MIRROR", 30f, Col.WHITE, orbitron(true)).apply {
                    letterSpacing = 0.1f; setShadowLayer(dpf(14f), 0f, 0f, tc(0xFFFF2A14.toInt()))
                })
                addView(sportLabel("App vom Handy aufs Display holen", 18f, Sport.RED_TEXT, exo(false)).apply { setPadding(0, dp(6), 0, dp(26)) })
                addView(pickerGrid)
            }, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        }
        splitBox = FrameLayout(this); gripBox = FrameLayout(this)
        root.addView(splitBox, FrameLayout.LayoutParams(0, -1, Gravity.END).apply { rightMargin = dp(88) })
        root.addView(gripBox, FrameLayout.LayoutParams(dp(GRIP), -1, Gravity.END))
        root.addView(picker, FrameLayout.LayoutParams(-1, -1))
        root.addView(bar, FrameLayout.LayoutParams(-2, -2, Gravity.END or Gravity.TOP).apply { topMargin = dp(16); rightMargin = dp(8) })
        detailBox = FrameLayout(this).apply { visibility = View.GONE; isClickable = true }
        root.addView(detailBox, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        val sp = getSharedPreferences("start", MODE_PRIVATE)
        split = sp.getBoolean("split", false); splitSize = sp.getInt("splitSize", 1).coerceIn(0, 2); splitTab = sp.getInt("splitTab", 0).coerceIn(0, 4)
        applySplit()
    }

    // ---- Splitscreen ----

    /** Aufteilung herstellen, merken und dem Handy die neue Bildbreite schicken. */
    private fun applySplit() {
        getSharedPreferences("start", MODE_PRIVATE).edit().putBoolean("split", split).putInt("splitSize", splitSize).putInt("splitTab", splitTab).apply()
        panel?.stop(); panel = null; splitBox.removeAllViews(); gripBox.removeAllViews()
        val w = if (split) SplitPanel.WIDTHS[splitSize] else 0
        splitBtn.mark(split); splitBtn.setColorFilter(if (split) Col.WHITE else Sport.RED)
        splitBox.visibility = if (split) View.VISIBLE else View.GONE; gripBox.visibility = splitBox.visibility
        stage.layoutParams = (stage.layoutParams as FrameLayout.LayoutParams).apply { rightMargin = dp(88 + if (split) w + SplitPanel.LINE else 0) }
        if (split) {
            splitBox.layoutParams = splitBox.layoutParams.apply { width = dp(w) }
            val p = SplitPanel(this, this, splitSize, splitTab)
            panel = p; splitBox.addView(p, FrameLayout.LayoutParams(-1, -1)); if (alive) p.start()
            gripBox.layoutParams = (gripBox.layoutParams as FrameLayout.LayoutParams).apply { rightMargin = dp(88 + w + SplitPanel.LINE / 2 - GRIP / 2) }
            buildGrip()
        }
        stage.post { fitSurface(vw, vh) }
        sizeTries = 0; sendSize()
    }
    private val GRIP = 48

    /** Trennlinie mit zwei Pfeilen: nach rechts = Navi größer, nach links = andere Seite größer. */
    private fun buildGrip() {
        gripBox.addView(View(this).apply { setBackgroundColor(Sport.RED) }, FrameLayout.LayoutParams(dp(3), -1, Gravity.CENTER_HORIZONTAL))
        fun arrow(s: String, desc: String, y: Int, to: Int) {
            val on = to in 0..2
            gripBox.addView(sportLabel(s, 40f, if (on) Col.WHITE else tc(0xFF5A201A.toInt()), exo(true)).apply {
                gravity = Gravity.CENTER; contentDescription = desc
                background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = dpf(14f); setColor(tc(0xFF1A0504.toInt())); setStroke(dp(2), if (on) Sport.RED else tc(0xFF5A201A.toInt())) }
                if (on) setOnClickListener { splitSize = to; applySplit() }
            }, FrameLayout.LayoutParams(-1, dp(104)).apply { topMargin = dp(y) })
        }
        arrow("›", "Navi größer", 252, splitSize - 1)
        arrow("‹", "Rechte Seite größer", 364, splitSize + 1)
    }

    /** Dem Handy die Bildbreite schicken (scrcpy RESIZE_DISPLAY); ohne [flex] wird das Bild nur verkleinert gezeigt. */
    private fun sendSize() {
        val w = if (split) SplitPanel.NAVI[splitSize] else 1192
        if (!flex || codec == null || w == vw) return
        android.util.Log.i("VigoMirror", "Bildbreite $vw -> $w")
        send { o -> o.writeByte(21); o.writeShort(w); o.writeShort(720) }
    }

    override fun splitTab(i: Int) { splitTab = i; applySplit() }
    override fun splitGrow() { splitSize = if (splitSize == 2) 1 else splitSize + 1; applySplit() }
    override fun splitApps() = showPicker(true)
    override fun splitZiel(nr: Int) {
        val ph = phoneAddr; val vs = video
        if (ph == null || vs == null) { android.widget.Toast.makeText(this, "Handy noch nicht verbunden", android.widget.Toast.LENGTH_SHORT).show(); return }
        if (ziel > 0) return
        ziel = nr
        thread(name = "ziel") { startZiel(ph, vs) }
    }

    /** Detailseite über allem, damit das Navi dahinter weiterläuft. */
    override fun splitDetail(key: String) {
        val p = DetailPage(this, Gauges.of(key))
        val u = DetailUi(this, p) { closeDetail() }
        if (key == "speed") place(u.root, plateButton("Fahrt neu starten") { SpeedLog.now.reset(); p.refresh() }, 834, 12, 220, 46)
        detailBox.removeAllViews(); detailBox.addView(u.root, FrameLayout.LayoutParams(-1, -1)); detailBox.visibility = View.VISIBLE
        panel?.detail = p; panel?.refreshDetail()
    }
    private fun closeDetail() { panel?.detail = null; detailBox.visibility = View.GONE; detailBox.removeAllViews() }
    @Deprecated("") override fun onBackPressed() { if (detailBox.visibility == View.VISIBLE) closeDetail() else @Suppress("DEPRECATION") super.onBackPressed() }

    override fun onResume() { super.onResume(); front = this; alive = true; panel?.start(); if (holderReady) startWorker() }
    override fun onPause() { super.onPause(); if (front === this) front = null; alive = false; panel?.stop(); closeAll() }

    override fun surfaceCreated(h: SurfaceHolder) { holderReady = true; if (alive) startWorker() }
    override fun surfaceChanged(h: SurfaceHolder, f: Int, w: Int, hh: Int) {}
    override fun surfaceDestroyed(h: SurfaceHolder) { holderReady = false; closeAll() }

    private fun say(s: String?) = main.post {
        if (s == null) info.visibility = View.GONE else { info.visibility = View.VISIBLE; info.text = s }
    }

    private fun startWorker() {
        if (worker?.isAlive == true) return
        worker = thread(name = "navi") {
            while (alive) {
                try { runSession() } catch (e: Exception) { say("Verbindung getrennt: ${e.message}\nNeuer Versuch …") }
                closeAll()
                if (alive) Thread.sleep(2000)
            }
        }
    }

    /** Sucht das Handy per Rundruf im WLAN (Antwort von der Brücke in „Vigo Navi“). */
    private fun findPhone(): InetAddress? {
        DatagramSocket().use { s ->
            s.broadcast = true; s.soTimeout = 1500
            val q = "VIGONAVI?".toByteArray()
            val targets = mutableListOf(InetAddress.getByName("255.255.255.255"))
            try {
                val d = (applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager).dhcpInfo
                if (d != null && d.ipAddress != 0) {
                    val bc = (d.ipAddress and d.netmask) or d.netmask.inv()
                    targets += InetAddress.getByAddress(ByteArray(4) { (bc shr (it * 8) and 0xFF).toByte() })
                    if (d.gateway != 0) targets += InetAddress.getByAddress(ByteArray(4) { (d.gateway shr (it * 8) and 0xFF).toByte() })
                }
            } catch (_: Exception) { }
            repeat(3) {
                for (t in targets) try { s.send(DatagramPacket(q, q.size, t, 27185)) } catch (_: Exception) { }
                try {
                    val buf = ByteArray(64); val p = DatagramPacket(buf, buf.size)
                    s.receive(p)
                    val r = String(p.data, 0, p.length)
                    if (r.startsWith("VIGONAVI ")) { flex = r.contains(" FLEX"); takt = r.contains(" TAKT"); return p.address }
                } catch (_: Exception) { }
            }
        }
        return null
    }

    /** Hitzeschutz des Handys abfragen (Akku-Antwort der Brücke, drittes Feld „Stufe Temperatur“). */
    private fun checkHeat(phone: InetAddress) {
        try {
            DatagramSocket().use { s ->
                s.soTimeout = 1500
                val q = "VIGONAVI-AKKU?".toByteArray()
                s.send(DatagramPacket(q, q.size, phone, 27185))
                val buf = ByteArray(256); val p = DatagramPacket(buf, buf.size); s.receive(p)
                String(p.data, 0, p.length).split("\t").getOrNull(2)?.trim()?.split(" ")?.let {
                    PhoneInfo.heat(this, it[0].toIntOrNull() ?: 0, it.getOrNull(1)?.toIntOrNull() ?: 0)
                }
            }
        } catch (_: Exception) { }
    }

    private fun runSession() {
        say("Suche Handy …\n(Vigo-Connector auf dem Handy: Brücke starten)")
        val phone = findPhone() ?: throw IllegalStateException("Handy nicht gefunden")
        phoneAddr = phone; sizeTries = 0
        checkHeat(phone)
        if (PhoneInfo.heatLevel >= 2) throw IllegalStateException("Handy zu heiß (${PhoneInfo.heatTemp} °C) – Mirror ist aus, bis es abgekühlt ist")
        say("Handy gefunden (${phone.hostAddress}), " + (if (ziel > 0) "starte Navigation …" else if (mirror) "lade Apps …" else "starte Maps …"))
        if (mirror) thread { loadApps(phone) }
        val vs = Socket().apply { tcpNoDelay = true; receiveBufferSize = 64 * 1024; connect(InetSocketAddress(phone, 27183), 4000) }
        video = vs
        val cs = Socket().apply { tcpNoDelay = true; connect(InetSocketAddress(phone, 27184), 4000) }
        ctrlSock = cs
        ctrl = DataOutputStream(cs.getOutputStream().buffered())
        val inp = DataInputStream(vs.getInputStream().buffered(64 * 1024))

        val codecId = inp.readInt()
        if (codecId == 0 || codecId == 1) throw IllegalStateException("Handy verweigert das Bild (Code $codecId)")
        if (!mirror) main.postDelayed({ sendStartApp(PKG_MAPS) }, 600)
        if (ziel > 0) thread(name = "ziel") { startZiel(phone, vs) }
        // Neue Sitzung nach einer Unterbrechung: zuletzt gezeigte App wieder aufs Radio holen
        currentPkg?.let { p -> if (mirror) main.postDelayed({ showPicker(false); sendStartApp(p) }, 800) }
        // Selbstheilung: kommt 6 s lang kein Bild (z. B. Handy per Ein/Aus-Taste schlafen gelegt), neu verbinden
        lastData = android.os.SystemClock.elapsedRealtime()
        thread(name = "waechter") {
            while (alive && video === vs) {
                Thread.sleep(2000)
                // Nur wenn eine App läuft: eine leere Anzeige (Auswahl offen) schickt zu Recht keine Bilder
                // abgeschaltet: ruhige Bilder schicken keine Daten; das Neuverbinden nach der Ein/Aus-Taste macht ab Vigo-Connector 3.8 die Brücke
                if (false && codec != null) {
                    android.util.Log.i("VigoMirror", "6 s kein Bild – verbinde neu")
                    say("Bild unterbrochen – verbinde neu …")
                    try { vs.close() } catch (_: Exception) { }
                    break
                }
            }
        }

        var buf = ByteArray(512 * 1024)
        while (alive) {
            val ptsFlags = inp.readLong()
            lastData = android.os.SystemClock.elapsedRealtime()
            if (ptsFlags < 0) {   // Sitzungsdaten: oberstes Bit gesetzt → Breite, Höhe
                val w = (ptsFlags and 0xFFFFFFFFL).toInt()
                val h = inp.readInt()
                vw = w; vh = h
                configure(w, h)
                continue
            }
            val size = inp.readInt()
            if (size > buf.size) buf = ByteArray(size)
            inp.readFully(buf, 0, size)
            val config = ptsFlags and (1L shl 62) != 0L
            val pts = ptsFlags and ((1L shl 61) - 1)
            feed(buf, size, if (config) 0 else pts, config)
        }
    }

    /** Schnellziel: Die Brücke startet Maps mit der Navigation. Das Radio kennt nur die Nummer, nicht die Adresse. */
    private fun startZiel(phone: InetAddress, session: Socket) {
        val nr = ziel
        var r = ""; var silent = 0
        for (i in 1..12) {
            if (!alive || video !== session) return   // Verbindung weg: nächste Sitzung versucht es neu
            r = try {
                DatagramSocket().use { s ->
                    s.soTimeout = 7000
                    val q = "VIGONAVI-ZIEL$nr".toByteArray(); s.send(DatagramPacket(q, q.size, phone, 27185))
                    val p = DatagramPacket(ByteArray(64), 64); s.receive(p); String(p.data, 0, p.length)
                }
            } catch (_: Exception) { "" }
            if (r == "" && ++silent >= 2) break
            if (r != "" && r != "ZIEL KEINBILD") break
            Thread.sleep(700)
        }
        android.util.Log.i("VigoMirror", "Schnellziel $nr: ${r.ifEmpty { "keine Antwort" }}")
        main.post {
            ziel = 0
            if (r == "ZIEL OK") { currentPkg = PKG_MAPS; showPicker(false); return@post }
            android.widget.Toast.makeText(this, when (r) {
                "ZIEL LEER" -> "Ziel noch nicht festgelegt – im Vigo-Connector am Handy unter „Ziele fürs Auto“"
                "" -> "Handy antwortet nicht – Vigo-Connector aktuell?"
                else -> "Navigation konnte nicht gestartet werden"
            }, android.widget.Toast.LENGTH_LONG).show()
            if (currentPkg == null) showPicker(true)
        }
    }

    /** Holt die Mirror-Apps von der Brücke (TCP 27186): je Zeile „Name<TAB>Paket“. */
    private fun loadApps(phone: InetAddress) {
        val list = try {
            Socket().use { s ->
                s.connect(InetSocketAddress(phone, 27186), 4000); s.soTimeout = 20000
                s.getInputStream().bufferedReader().readLines().mapNotNull { l ->
                    val p = l.split('\t')
                    if (p.size < 2) null else Triple(p[0], p[1], p.getOrNull(2)?.takeIf { it.isNotEmpty() }?.let {
                        try { val b = android.util.Base64.decode(it, 0); android.graphics.BitmapFactory.decodeByteArray(b, 0, b.size) } catch (_: Exception) { null }
                    })
                }
            }
        } catch (_: Exception) { emptyList() }
        apps = list
        main.post { buildPicker(); if (currentPkg == null && ziel == 0) showPicker(true) }
    }

    private fun buildPicker() {
        pickerGrid.removeAllViews()
        if (apps.isEmpty()) {
            pickerGrid.addView(sportLabel("Keine Apps gefunden.\nVigo-Connector auf dem Handy aktualisieren?", 20f, Sport.PALE, exo(true)).apply { gravity = Gravity.CENTER })
            return
        }
        val tiles = apps + Triple<String, String, android.graphics.Bitmap?>("Regenradar", RADAR, null)
        tiles.chunked(if (tiles.size > 8) 5 else 4).forEach { row ->
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
            row.forEach { (name, pkg, bmp) ->
                r.addView(appTile(name, bmp, if (pkg == RADAR) R.drawable.ic_cloud else R.drawable.ic_cast) { sendStartApp(pkg); showPicker(false) },
                    LinearLayout.LayoutParams(dp(200), dp(150)).apply { setMargins(dp(10), dp(10), dp(10), dp(10)) })
            }
            pickerGrid.addView(r)
        }
    }

    /** Kachel mit echtem App-Symbol und Namen, im Sport-Design. */
    private fun appTile(name: String, bmp: android.graphics.Bitmap?, icon: Int, onClick: () -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
        background = withRipple(ChamferBg(this@NaviActivity, 16f, false))
        isClickable = true; setOnClickListener { onClick() }
        addView(android.widget.ImageView(this@NaviActivity).apply {
            if (bmp != null) setImageBitmap(bmp) else { setImageResource(icon); setColorFilter(Sport.RED) }
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
        }, LinearLayout.LayoutParams(dp(68), dp(68)))
        addView(sportLabel(name.uppercase(), 15f, Col.WHITE, orbitron(true)).apply {
            letterSpacing = 0.04f; gravity = Gravity.CENTER; setPadding(0, dp(12), 0, 0)
        })
    }

    private fun showPicker(on: Boolean) { if (!on) lastData = android.os.SystemClock.elapsedRealtime(); picker.visibility = if (on) View.VISIBLE else View.GONE }

    /** Schützt den Decoder: Wird er freigegeben, während noch ein Bild hineinkopiert wird, stürzt die App ab. */
    private val codecLock = Any()
    private fun dropCodec() = synchronized(codecLock) {
        val c = codec
        codec = null
        if (c != null) { try { c.stop() } catch (_: Exception) { }; try { c.release() } catch (_: Exception) { } }
    }

    private fun configure(w: Int, h: Int) {
        dropCodec()
        val c = MediaCodec.createDecoderByType("video/avc")
        val f = MediaFormat.createVideoFormat("video/avc", w, h)
        if (android.os.Build.VERSION.SDK_INT >= 23) f.setInteger(MediaFormat.KEY_PRIORITY, 0)  // Echtzeit
        f.setInteger("low-latency", 1); f.setInteger("vdec-lowlatency", 1)  // Decoder ohne Vorpuffer (MediaTek)
        c.configure(f, surface.holder.surface, null, 0)
        c.start()
        codec = c
        // Fertige Bilder sofort anzeigen (eigener Faden), nicht erst wenn das nächste Bild ankommt
        thread(name = "anzeige") {
            val info = MediaCodec.BufferInfo()
            while (codec === c) {
                try {
                    val o = c.dequeueOutputBuffer(info, 20_000)
                    if (o >= 0) { c.releaseOutputBuffer(o, System.nanoTime()); stOut++ }
                } catch (_: Exception) { break }
            }
        }
        say(null)
        // Handy-Display schaltet ab Vigo-Connector 3.7 die Brücke aus – nur wenn das Handy vorher aus war
        main.post { fitSurface(w, h); if (sizeTries++ < 4) sendSize() }
    }

    /** Bild im richtigen Seitenverhältnis einpassen. */
    private fun fitSurface(w: Int, h: Int) {
        val pw = (surface.parent as View).width; val ph = (surface.parent as View).height
        if (pw == 0 || ph == 0) return
        val s = minOf(pw.toFloat() / w, ph.toFloat() / h)
        surface.layoutParams = FrameLayout.LayoutParams((w * s).toInt(), (h * s).toInt(), Gravity.CENTER)
    }

    private fun feed(data: ByteArray, size: Int, pts: Long, config: Boolean) {
        val c = codec ?: return
        val t0 = System.nanoTime()
        val idx = c.dequeueInputBuffer(200_000)
        val waitMs = ((System.nanoTime() - t0) / 1_000_000).toInt()
        stIn++; stBytes += size; if (waitMs > stWait) stWait = waitMs
        val now = System.currentTimeMillis()
        if (now - stT > 5000) {
            android.util.Log.i("VigoMirror", "5s: empfangen $stIn Bilder, ${stBytes / 1024} KB, angezeigt $stOut, laengste Decoder-Wartezeit $stWait ms, verfuegbar ${video?.getInputStream()?.available() ?: -1} B")
            stIn = 0; stOut = 0; stBytes = 0; stWait = 0; stT = now
        }
        if (idx >= 0) synchronized(codecLock) {
            if (codec !== c) return
            val ib: ByteBuffer = c.getInputBuffer(idx) ?: return
            ib.clear(); ib.put(data, 0, size)
            c.queueInputBuffer(idx, 0, size, pts, if (config) MediaCodec.BUFFER_FLAG_CODEC_CONFIG else 0)
        }
    }

    // ---- Steuerung (scrcpy-Steuerprotokoll) ----
    private fun send(f: (DataOutputStream) -> Unit) {
        val o = ctrl ?: return
        sender.execute { try { synchronized(o) { f(o); o.flush() } } catch (_: Exception) { } }
    }

    // Langes Drücken: kleines Zittern des Fingers nicht weitergeben, sonst bricht das Handy es als Wischen ab
    private var still = false
    private var downX = 0f
    private var downY = 0f
    private var offX = 0f   // im Zitterbereich zurückgehaltener Weg, damit die Bewegung ohne Sprung beginnt
    private var offY = 0f
    @Volatile private var takt = false   // Brücke stellt den Takt der Berührungen wieder her

    private val ring by lazy { TapRing(this) }

    private fun touch(v: View, e: MotionEvent) {
        ring.follow(v, e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { still = true; downX = e.x; downY = e.y; offX = 0f; offY = 0f }
            MotionEvent.ACTION_POINTER_DOWN -> still = false
            MotionEvent.ACTION_MOVE -> if (still) {
                // Wer gleich losfährt, will scrollen; wer schon ruht, drückt lang
                val grenze = dp(if (e.eventTime - e.downTime < 250) 10 else 16)
                if (Math.hypot((e.x - downX).toDouble(), (e.y - downY).toDouble()) <= grenze) return
                still = false; offX = e.x - downX; offY = e.y - downY
            }
        }
        val action = when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> 0
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> 1
            MotionEvent.ACTION_MOVE -> 2
            else -> 1
        }
        val w = vw; val h = vh
        val sx = w.toFloat() / v.width; val sy = h.toFloat() / v.height
        val idx = if (e.actionMasked == MotionEvent.ACTION_MOVE) -1 else e.actionIndex
        val list = if (idx < 0) (0 until e.pointerCount).toList() else listOf(idx)
        val pts = list.map { Triple(e.getPointerId(it).toLong(), ((if (still) downX else e.getX(it) - offX) * sx).toInt(), ((if (still) downY else e.getY(it) - offY) * sy).toInt()) }
        val zeit = if (takt) (e.eventTime and 0x7FFFFFFF).toInt() else 0
        send { o ->
            for ((id, x, y) in pts) {
                o.writeByte(2)                 // INJECT_TOUCH_EVENT
                o.writeByte(action)
                o.writeLong(id)
                o.writeInt(x.coerceIn(0, w - 1)); o.writeInt(y.coerceIn(0, h - 1))
                o.writeShort(w); o.writeShort(h)
                o.writeShort(if (action == 1) 0 else 0xFFFF)   // Druck
                o.writeInt(zeit); o.writeInt(0)   // Taste (hier die Zeit, die Brücke nimmt sie wieder heraus), Tasten
            }
        }
    }

    private fun sendBack() = send { o ->
        // INJECT_KEYCODE: Zurück (4), gedrückt und losgelassen
        for (a in 0..1) { o.writeByte(0); o.writeByte(a); o.writeInt(4); o.writeInt(0); o.writeInt(0) }
    }

    /** Kopierten Text vom Handy ins aktive Textfeld einfügen (macht die Brücke; der Text selbst kommt nicht aufs Radio). */
    private fun paste() {
        val ph = phoneAddr ?: return
        thread(name = "einfuegen") {
            val r = try {
                DatagramSocket().use { s ->
                    s.soTimeout = 5000
                    val q = "VIGONAVI-EINFUEGEN".toByteArray(); s.send(DatagramPacket(q, q.size, ph, 27185))
                    val p = DatagramPacket(ByteArray(64), 64); s.receive(p); String(p.data, 0, p.length)
                }
            } catch (_: Exception) { "" }
            android.util.Log.i("VigoMirror", "Einfügen: ${r.ifEmpty { "keine Antwort" }}")
            val t = when (r) {
                "EINFUEGEN OK" -> return@thread
                "EINFUEGEN GESPERRT" -> "Handy ist gesperrt – zum Einfügen bitte kurz entsperren"
                "EINFUEGEN KEINBILD" -> "Zuerst eine App öffnen und ins Textfeld tippen"
                else -> "Handy antwortet nicht – Vigo-Connector aktuell?"
            }
            main.post { android.widget.Toast.makeText(this, t, android.widget.Toast.LENGTH_LONG).show() }
        }
    }

    // Handy-Display beim Start aus (zweimal, falls Android es gleich wieder einschaltet) – danach nicht mehr,
    // damit man das Handy jederzeit normal benutzen kann
    private var offCount = 0
    private val displayOff = object : Runnable {
        override fun run() { if (codec != null && offCount < 2) { offCount++; sendDisplayPower(false); main.postDelayed(this, 4000) } }
    }

    private fun sendDisplayPower(on: Boolean) = send { o -> o.writeByte(10); o.writeBoolean(on) }

    /** Gerade gezeigte App auf dem Handy beenden (Brücke: am force-stop, nur Apps aus der Mirror-Liste). */
    private fun killApp() {
        val pkg = currentPkg ?: return showPicker(true)
        if (pkg == RADAR) { sendBack(); currentPkg = null; showPicker(true); return }  // Radar schließt sich mit Zurück, Connector nie beenden
        val ph = phoneAddr ?: return
        thread {
            try { java.net.DatagramSocket().use { s -> val b = "VIGONAVI-STOP $pkg".toByteArray(); s.send(java.net.DatagramPacket(b, b.size, ph, 27185)) } } catch (_: Exception) { }
        }
        currentPkg = null
        showPicker(true)
    }

    private fun sendStartApp(pkg: String) {
        if (pkg == RADAR) {
            currentPkg = pkg; lastData = android.os.SystemClock.elapsedRealtime()
            val ph = phoneAddr ?: return
            thread { try { java.net.DatagramSocket().use { s -> val b = "VIGONAVI-RADAR".toByteArray(); s.send(java.net.DatagramPacket(b, b.size, ph, 27185)) } } catch (_: Exception) { } }
            return
        }
        sendApp(pkg)
    }

    private fun sendApp(pkg: String) = send { o ->
        currentPkg = pkg
        lastData = android.os.SystemClock.elapsedRealtime()  // App-Start: Wächter bekommt neue Schonfrist
        val b = (if (pkg in RESTART_APPS) "+$pkg" else pkg).toByteArray()
        o.writeByte(16); o.writeByte(b.size); o.write(b)
    }

    private fun closeAll() {
        try { video?.close() } catch (_: Exception) { }
        try { ctrlSock?.close() } catch (_: Exception) { }
        video = null; ctrl = null; ctrlSock = null
        dropCodec()
    }
}
