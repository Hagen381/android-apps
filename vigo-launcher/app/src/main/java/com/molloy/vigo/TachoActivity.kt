package com.molloy.vigo

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.*
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.FrameLayout
import android.widget.TextView
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.*

/**
 * Tacho im analogen Sport-Stil: Tempo vom GPS (Handy vor Radio), Navi-Hinweis aus Google Maps über die Brücke,
 * Steigung und Höhe. Drehzahl, Tank und Verbrauch kommen aus [Obd] – bis zum Adapter nur Beispielwerte.
 */
class TachoActivity : Activity() {
    private lateinit var page: TachoPage
    private lateinit var gpsTx: TextView
    private val log = SpeedLog.now
    private lateinit var root: FrameLayout
    private var speed: DetailUi? = null
    private lateinit var speedPage: DetailPage
    private var speedOpen = false
    private val h = Handler(Looper.getMainLooper())
    private val pool = Executors.newSingleThreadExecutor()
    private var lm: LocationManager? = null
    private var lastFix = 0L

    // Höhe und Steigung
    private var alt = Double.NaN
    private var dist = 0.0
    private var prev: Location? = null
    private var prevSrc = ""
    private val speedFilter = SpeedFilter()
    private val samples = ArrayDeque<Pair<Double, Double>>()   // (Strecke, Höhe)
    private var slopePct = 0.0
    private var sAlt = Double.NaN
    private val geoidOff0 by lazy { getSharedPreferences("tacho", MODE_PRIVATE).getFloat("geoid", 24f).toDouble() }
    private var geoidOffSet = Double.NaN
    private var geoidOff: Double
        get() = if (geoidOffSet.isNaN()) geoidOff0 else geoidOffSet
        set(v) { geoidOffSet = v }
    private var slopeBaro = false
    private var heading = -1f
    private var navIconKey = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        page = TachoPage(this)
        root = pageRoot(page)
        place(root, whiteHome(), 24, 12, 60, 46)
        place(root, plateButton("Motor Telemetrie ›") { startActivity(android.content.Intent(this, TelemetryActivity::class.java)) }, 530, 12, 220, 52)
        // Button: Tippen sucht das Handy-GPS neu und gibt ihm Vorrang
        gpsTx = plateButton("suche GPS …") { refreshGps() }.apply { textSize = 15f; ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(dp(8), 0, dp(8), 0) }
        place(root, gpsTx, 762, 12, 292, 46)
        placeBadge(root)
        page.taps { d, key, title -> dialTap(root, d, title) { if (key == "speed") showSpeed() else openDetail(key) } }
        page.trip = log.meters
        setContentView(root)
    }

    /** Tempo-Seite: liegt in derselben Activity, damit das GPS ohne Unterbrechung weiterläuft. */
    private fun showSpeed() {
        val u = speed ?: run {
            speedPage = DetailPage(this, Gauges.of("speed"))
            DetailUi(this, speedPage) { hideSpeed() }.also {
                speed = it
                place(it.root, plateButton("Fahrt neu starten") { log.reset(); page.trip = 0.0; speedPage.refresh() }, 834, 12, 220, 46)
            }
        }
        speedOpen = true; speedPage.value("speed", shownSpeed); speedInfo(); speedPage.refresh(); setContentView(u.root)
    }
    private fun hideSpeed() { speedOpen = false; setContentView(root) }
    @Deprecated("") override fun onBackPressed() { if (speedOpen) hideSpeed() else @Suppress("DEPRECATION") super.onBackPressed() }
    private var shownSpeed = 0f
    private fun setSpeed(v: Float) { shownSpeed = v; page.value("speed", v); if (speedOpen) speedPage.value("speed", v) }
    private fun speedInfo() {
        val ok = lastFix > 0 && android.os.SystemClock.elapsedRealtime() - lastFix < 5000
        speedPage.extra = listOf("Quelle" to if (ok) src else "kein Empfang", "Genauigkeit" to (prev?.takeIf { ok && it.hasAccuracy() }?.let { "${it.accuracy.roundToInt()} m" } ?: "–"),
            "Richtung" to page.direction(), "Steigung" to page.slope, "Höhe" to page.alt)
    }

    // ---------- GPS ----------

    private val listener = object : LocationListener {
        // Radio-GPS nur, wenn das Handy-GPS gerade nichts liefert
        override fun onLocationChanged(l: Location) { val now = android.os.SystemClock.elapsedRealtime(); if (now - phoneFix > 2500 && now > radioHold) { src = "Radio"; onFix(l) } }
        @Deprecated("") override fun onStatusChanged(p: String?, s: Int, e: Bundle?) {}
        override fun onProviderEnabled(p: String) {}
        override fun onProviderDisabled(p: String) {}
    }

    // ---------- Handy-GPS (Vigo-Connector, UDP 27186) – hat Vorrang vor dem Radio-GPS ----------
    @Volatile private var phoneFix = 0L
    @Volatile private var radioHold = 0L
    @Volatile private var pollGen = 0
    @Volatile private var polling = false
    private var src = ""
    @Volatile private var phoneNote = "keine Antwort"
    private var phoneAddr: java.net.InetAddress? = null

    /** GPS-Button: Abfrage neu starten, Handy neu suchen, Radio-GPS 5 s zurückhalten. */
    private fun refreshGps() {
        phoneAddr = null; phoneFix = 0L; phoneNote = "suche …"
        radioHold = android.os.SystemClock.elapsedRealtime() + 5000
        lastFix = 0L; src = ""
        gpsTx.text = "suche Handy-GPS …"; gpsTx.setTextColor(Dc.WHITE)
        if (polling) pollPhone()
    }

    private fun pollPhone() = Thread {
        val gen = ++pollGen
        DatagramSocket().use { s ->
            s.broadcast = true; s.soTimeout = 700
            val q = "VIGONAVI-GPS?".toByteArray()
            val buf = ByteArray(512)
            while (polling && gen == pollGen) {
                val t0 = android.os.SystemClock.elapsedRealtime()
                try {
                    val to = phoneAddr?.let { listOf(it) } ?: LightLink.targets(this)
                    for (a in to) try { s.send(DatagramPacket(q, q.size, a, 27186)) } catch (_: Exception) { }
                    // Alle Antworten dieser Runde lesen (evtl. mehrere Handys im Hotspot), die erste gültige Ortung zählt
                    var got = false; var any = false
                    while (!got) {
                    val left = 700 - (android.os.SystemClock.elapsedRealtime() - t0)
                    if (left <= 0) break
                    s.soTimeout = left.toInt()
                    val pk = DatagramPacket(buf, buf.size)
                    try { s.receive(pk) } catch (_: java.net.SocketTimeoutException) { break }
                    any = true
                    val f = String(pk.data, 0, pk.length).split('\t')
                    if (f[0] == "VIGONAVI-GPS" && f.size >= 8) {
                        got = true
                        val l = Location("handy").apply {
                            latitude = f[1].toDouble(); longitude = f[2].toDouble()
                            time = System.currentTimeMillis() - f[6].toLong()
                            f[3].toFloat().let { if (it >= 0) speed = it / 3.6f }
                            f[4].toFloat().let { if (it >= 0) bearing = it }
                            f[5].toDouble().let { if (it > -9000) altitude = it }
                            accuracy = f[7].toFloat()
                            if (f.size >= 10) extras = android.os.Bundle().apply {
                                putDouble("msl", f[8].toDoubleOrNull() ?: -9999.0)
                                putFloat("press", f[9].toFloatOrNull() ?: -1f)
                            }
                        }
                        phoneAddr = pk.address // nur ein Handy merken, das wirklich eine Ortung liefert
                        phoneNote = ""
                        phoneFix = android.os.SystemClock.elapsedRealtime()
                        h.post { src = "Handy"; onFix(l) }
                    } else if (f[0] == "VIGONAVI-GPS-") { phoneAddr = null; phoneNote = f.getOrNull(1)?.takeIf { it.isNotBlank() } ?: "kein Fix" }
                    }
                    if (!any) { phoneAddr = null; phoneNote = "keine Antwort" }
                } catch (_: Exception) { phoneAddr = null; phoneNote = "keine Antwort" }
                val rest = 500 - (android.os.SystemClock.elapsedRealtime() - t0)
                if (rest > 0) Thread.sleep(rest)
            }
        }
    }.start()

    private fun onFix(l: Location) {
        lastFix = android.os.SystemClock.elapsedRealtime()
        // Beim Wechsel Handy ↔ Radio springt die Position: keine Strecke und kein Tempo daraus rechnen
        if (src != prevSrc) { prevSrc = src; prev = null }
        val p = prev
        // Das Handy schickt dieselbe Ortung mehrmals – sie darf einen Ausreißer nicht bestätigen
        if (p != null && kotlin.math.abs(l.time - p.time) < 150) return
        val acc = if (l.hasAccuracy()) l.accuracy else 20f
        val kmh = if (l.hasSpeed()) l.speed * 3.6f
            else if (p != null && l.time > p.time) p.distanceTo(l) / ((l.time - p.time) / 1000f) * 3.6f else 0f
        val v = speedFilter.add(kmh, lastFix, acc)
        if (v >= 6f && l.hasBearing()) heading = l.bearing
        page.heading = heading; setSpeed(v)
        Alarms.check(this, Gauges.of("speed"), v, true)

        val m = if (p != null) p.distanceTo(l).toDouble() else 0.0
        dist += m
        log.add(v, kmh, if (m < 500) m else 0.0, lastFix); page.trip = log.meters
        prev = l
        // Anzeige: Meereshöhe vom Handy, sonst GPS-Höhe. Steigung: Luftdruck vom Handy, sonst GPS-Höhe.
        val msl = l.extras?.getDouble("msl", -9999.0) ?: -9999.0
        val pr = l.extras?.getFloat("press", -1f) ?: -1f
        // Radio-GPS kennt nur die Höhe übers Erdmodell → Versatz zur Meereshöhe vom Handy lernen (Samui: ca. +24 m)
        if (msl > -9000 && l.hasAltitude()) {
            val off = msl - l.altitude
            if (kotlin.math.abs(off - geoidOff) > 0.5) { geoidOff = off; getSharedPreferences("tacho", MODE_PRIVATE).edit().putFloat("geoid", off.toFloat()).apply() }
        }
        val raw = if (msl > -9000) msl else if (l.hasAltitude()) l.altitude + geoidOff else Double.NaN
        if (!raw.isNaN()) {
            alt = if (alt.isNaN()) raw else alt * 0.8 + raw * 0.2
            page.alt = "${alt.roundToInt()} m"
            val baro = pr > 0f
            if (baro != slopeBaro) { slopeBaro = baro; samples.clear(); sAlt = Double.NaN }
            val sRaw = if (baro) android.hardware.SensorManager.getAltitude(1013.25f, pr).toDouble() else raw
            sAlt = if (sAlt.isNaN()) sRaw else if (baro) sAlt * 0.5 + sRaw * 0.5 else sAlt * 0.8 + sRaw * 0.2
            samples.addLast(dist to sAlt)
            while (samples.size > 2 && dist - samples.elementAt(1).first >= 80.0) samples.removeFirst()
            val first = samples.first()
            val run = dist - first.first
            if (v >= 8f && run >= 40.0) {
                val s = ((sAlt - first.second) / run * 100.0).coerceIn(-30.0, 30.0)
                slopePct = slopePct * 0.6 + s * 0.4
            } else if (v < 3f) slopePct *= 0.9
            val r = slopePct.roundToInt()
            page.slope = (if (r > 0) "+" else "") + "$r %"
        }
    }

    @SuppressLint("MissingPermission")
    override fun onResume() {
        super.onResume()
        lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        try { lm?.requestLocationUpdates(LocationManager.GPS_PROVIDER, 500L, 0f, listener) } catch (_: Exception) { gpsTx.text = "kein GPS-Zugriff" }
        polling = true; pollPhone()
        h.post(tick)
    }

    override fun onPause() {
        super.onPause()
        try { lm?.removeUpdates(listener) } catch (_: Exception) { }
        polling = false
        h.removeCallbacks(tick)
    }

    /** Jede Sekunde: GPS-Zustand, alle 2 s Navi-Hinweis vom Handy holen. */
    private var n = 0
    private val tick = object : Runnable {
        override fun run() {
            val age = android.os.SystemClock.elapsedRealtime() - lastFix
            gpsTx.text = if (lastFix > 0 && age < 5000) (if (src == "Radio" && phoneNote.isNotEmpty()) "GPS ● Radio · Handy: $phoneNote" else "GPS ● $src") else "suche GPS …"
            gpsTx.setTextColor(if (lastFix > 0 && age < 5000) Dc.WHITE else Dc.DIM)
            if (lastFix > 0 && age > 5000) setSpeed(0f)
            page.refreshObd()
            if (speedOpen) { speedInfo(); speedPage.refresh() }
            if (n++ % 2 == 0) askNav()
            h.postDelayed(this, 1000)
        }
    }

    // ---------- Navi-Hinweis ----------

    private fun askNav() = pool.execute {
        var reply: String? = null
        // Zuerst der Benachrichtigungs-Leser in Vigo-Connector (mit Abbiegepfeil), sonst die Brücke (nur Text)
        for (port in intArrayOf(27186, 27185)) {
            try {
                DatagramSocket().use { s ->
                    s.broadcast = true; s.soTimeout = 1000
                    val q = "VIGONAVI-NAV?".toByteArray()
                    for (a in LightLink.targets(this)) try { s.send(DatagramPacket(q, q.size, a, port)) } catch (_: Exception) { }
                    val buf = ByteArray(60_000); val pk = DatagramPacket(buf, buf.size)
                    s.receive(pk); reply = String(pk.data, 0, pk.length, Charsets.UTF_8)
                }
            } catch (_: Exception) { }
            if (reply != null) break
        }
        h.post { showNav(reply) }
    }

    private fun showNav(r: String?) {
        if (r == null || !r.startsWith("VIGONAVI-NAV\t")) {
            navIconKey = ""
            page.nav(null, if (r == null) "Handy nicht erreichbar" else "Keine Navigation",
                if (r == null) "Vigo-Connector auf dem Handy an?" else "Ziel in Maps auf dem Handy starten", "–", "")
            return
        }
        val f = r.split('\t')
        val title = f.getOrElse(1) { "" }; val text = f.getOrElse(2) { "" }; val sub = f.getOrElse(3) { "" }; val ic = f.getOrElse(4) { "" }
        // Ankunftszeit: erste Uhrzeit in den Feldern; der Rest des Untertitels als Zusatz (Dauer, Strecke)
        val eta = Regex("""\b(\d{1,2}:\d{2})\b""").find("$sub · $text · $title")?.groupValues?.get(1)
        if (ic.isEmpty()) { navIconKey = ""; navBmp = null }
        else if (ic.hashCode().toString() != navIconKey) {
            navIconKey = ic.hashCode().toString()
            navBmp = try { android.util.Base64.decode(ic, android.util.Base64.DEFAULT).let { BitmapFactory.decodeByteArray(it, 0, it.size) } } catch (_: Exception) { null }
        }
        page.nav(navBmp, title, text, eta ?: "–", sub)
    }
    private var navBmp: Bitmap? = null
}

/** Die gezeichnete Tacho-Seite. */
class TachoPage(ctx: Context) : DialPage(ctx) {
    private val red = listOf(Zone(4300f, 5000f, Dc.RED))
    private val speed = Dial(226f, 342f, 212f, 0f, 180f, 20f, 4)
    private val rpm = Dial(1054f, 342f, 212f, 0f, 5000f, 1000f, 10, red, div = 1000f, fs = 0.17f)
    private val tank = Dial(543f, 414f, 95f, 0f, 4f, 1f, 2, listOf(Zone(0f, 0.5f, Dc.RED)), labels = listOf("E", "", "½", "", "F"), a0 = 200f, sweep = 140f, fs = 0.24f, rt = 0.62f)
    private val cons = Dial(737f, 414f, 95f, 0f, 20f, 5f, 5, fs = 0.17f, rt = 0.63f)
    var heading = -1f
    var trip = 0.0
    var slope = "0 %"
    var alt = "– m"
    private var icon: Bitmap? = null
    private var title = "Keine Navigation"; private var text = ""; private var eta = "–"; private var etaSub = ""
    private val arrow = ctx.getDrawable(R.drawable.ic_nav)!!.mutate()

    fun nav(b: Bitmap?, t: String, x: String, e: String, s: String) { icon = b; title = t; text = x; eta = e; etaSub = s; invalidate() }
    fun refreshObd() { for (k in listOf("rpm", "tank", "cons")) { val x = Obd.get(k); value(k, x); Alarms.check(context, Gauges.of(k), x, Obd.live) }; invalidate() }
    fun taps(f: (Dial, String, String) -> Unit) { f(speed, "speed", "Tempo"); f(rpm, "rpm", "Drehzahl"); f(tank, "tank", "Tank"); f(cons, "cons", "Verbrauch") }
    private val names = arrayOf("N", "NO", "O", "SO", "S", "SW", "W", "NW")
    fun direction() = if (heading < 0) "–" else "${names[((heading + 22.5f) / 45f).toInt() % 8]} ${heading.roundToInt() % 360}°"

    override fun drawBase(c: Canvas) {
        if (!Obd.live) {
            dp.text(c, "Drehzahl, Tank, Verbrauch:", 102f, 32f, 16f, Dc.YELLOW, Paint.Align.LEFT)
            dp.text(c, "nur Beispielwerte (kein OBD)", 102f, 53f, 16f, Dc.YELLOW, Paint.Align.LEFT)
        }
        for (d in listOf(speed, rpm, tank, cons)) dp.face(c, d)
        dp.text(c, "km/h", 226f, 342f - speed.f * 0.28f, 21f, Dc.SUB)
        dp.text(c, "U/min × 1000", 1054f, 342f - rpm.f * 0.28f, 17f, Dc.SUB)
        dp.text(c, "STRECKE KM", 226f, 474f, 14f, Dc.SUB)
        dp.text(c, "TANK", 543f, 449f, 15f, Dc.SUB); dp.text(c, "l/100 km", 737f, 460f, 13f, Dc.SUB)
        dp.text(c, if (Obd.live) "Reichweite" else "Reichweite 540 km", 543f, 540f, 18f, if (Obd.live) 0xFFDDDDDD.toInt() else Dc.YELLOW); dp.text(c, "Verbrauch", 737f, 540f, 18f, 0xFFDDDDDD.toInt())
        dp.box(c, 452f, 84f, 376f, 206f)
        dp.p.style = Paint.Style.FILL; dp.p.color = Dc.RED; c.drawRect(472f, 222f, 808f, 224f, dp.p)
        dp.text(c, "Ankunft", 474f, 251f, 20f, Dc.DIM, Paint.Align.LEFT)
        dp.box(c, 26f, 604f, 1228f, 90f)
        val names = listOf("Ø FAHRT", "Ø SEIT TANKEN", "VERBRAUCHT", "SPRITKOSTEN", "STEIGUNG", "HÖHE")
        val demo = listOf("8,9 l/100", "9,3 l/100", "4,2 l", "135 THB")
        names.forEachIndexed { i, s ->
            val m = 36f + 1208f / 6 * (i + 0.5f)
            dp.text(c, s, m, 638f, 15f, Dc.DIM)
            // Beispielwerte gelb, echte Werte weiß
            if (i < 4) dp.text(c, demo[i], m, 672f, 26f, if (Obd.live) Dc.WHITE else Dc.YELLOW)
            if (i > 0) { dp.p.color = 0x40FFFFFF; val x = 36f + 1208f / 6 * i; c.drawRect(x, 626f, x + 1f, 674f, dp.p) }
        }
    }

    override fun drawLive(c: Canvas) {
        // Himmelsrichtung und Strecke
        dp.text(c, direction(), 1054f, 452f, 27f, Dc.WHITE)
        dp.drum(c, 226f, 426f, String.format(Locale.US, "%04d", (trip / 100).toLong() % 10000), 30f)
        dp.needle(c, speed, v("speed")); dp.needle(c, rpm, v("rpm")); dp.needle(c, tank, v("tank")); dp.needle(c, cons, v("cons"))
        dp.text(c, "${v("speed").roundToInt()}", 226f, 526f, 36f, Dc.WHITE, bold = true)
        dp.text(c, "${v("rpm").toInt() / 10 * 10}", 1054f, 526f, 30f, if (Obd.live) Dc.WHITE else Dc.YELLOW)
        dp.text(c, dp.num(v("cons"), 1), 737f, 484f, 21f, if (Obd.live) Dc.WHITE else Dc.YELLOW)
        val sp = Gauges.of("speed")
        if (Alarms.image(context, sp) && Alarms.active(context, sp, v("speed"))) {
            dp.box(c, 452f, 554f, 376f, 42f, 0xFFD8141C.toInt(), 0xFF96090F.toInt(), Dc.WHITE)
            dp.text(c, "Tempo über ${Alarms.limit(context, sp).roundToInt()} km/h", 640f, 583f, 23f, Dc.WHITE)
        }
        // Navigation
        val b = icon
        if (b != null) c.drawBitmap(b, null, RectF(472f, 100f, 584f, 212f), dp.p.apply { style = Paint.Style.FILL; color = Color.WHITE })
        else { arrow.setTint(Dc.DIM); arrow.setBounds(488, 112, 572, 196); arrow.draw(c) }
        dp.text(c, title, 602f, 144f, 40f, Dc.WHITE, Paint.Align.LEFT, maxW = 208f)
        dp.twoLines(c, text, 602f, 176f, 20f, 0xFFDDDDDD.toInt(), 208f)
        dp.text(c, eta, 806f, 266f, 34f, Dc.WHITE, Paint.Align.RIGHT)
        dp.text(c, etaSub, 474f, 276f, 17f, Dc.DIM, Paint.Align.LEFT, maxW = 220f)
        dp.text(c, slope, 36f + 1208f / 6 * 4.5f, 672f, 26f, Dc.WHITE); dp.text(c, alt, 36f + 1208f / 6 * 5.5f, 672f, 26f, Dc.WHITE)
    }
}
