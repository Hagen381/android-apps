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
 * Tacho im LED-Stil (Entwurf 31C): Tempo vom GPS (Handy vor Radio), Navi-Hinweis aus Google Maps über die Brücke,
 * Steigung und Höhe. Drehzahl, Tank und Verbrauch kommen aus [Obd] – bis zum Adapter nur Beispielwerte.
 */
class TachoActivity : Activity() {
    private lateinit var page: TachoPage
    private lateinit var gpsTx: TextView
    private val log = SpeedLog.now
    private lateinit var root: FrameLayout
    // GPS-Seiten (Tempo, Steigung, Höhe) liegen in derselben Activity, damit das GPS weiterläuft
    private val sub = HashMap<String, Pair<DetailUi, DetailPage>>()
    private var shownPage: DetailPage? = null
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
        placeTabs(root, 0) { startActivity(android.content.Intent(this, TelemetryActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)); overridePendingTransition(0, 0) }
        // Button: Tippen sucht das Handy-GPS neu und gibt ihm Vorrang
        gpsTx = flatButton("suche GPS …") { refreshGps() }.apply { textSize = 15f; ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(dp(8), 0, dp(8), 0) }
        place(root, gpsTx, 762, 12, 292, 46)
        placeBadge(root)
        page.taps { d, key, title -> dialTap(root, d, title) { openAny(key) } }
        listOf("avg", "avgTank", "used", "cost", "speed", "height").forEachIndexed { i, k -> tapBox(root, (30 + 1220 / 6f * i).toInt() + 6, 618, 191, 98, k) { openAny(k) } }
        tapBox(root, 540, 118, 200, 288, "Navigation") { startActivity(android.content.Intent(this, NaviActivity::class.java).putExtra(NaviActivity.EXTRA_MIRROR, true)) }
        tapBox(root, 540, 414, 200, 122, "Steigung") { openAny("slope") }
        page.trip = log.meters
        setContentView(root)
    }

    private fun openAny(key: String) { if (key in Gauges.gps) showGps(key) else openDetail(key) }
    private fun showGps(key: String) {
        val (u, p) = sub.getOrPut(key) {
            val p = DetailPage(this, Gauges.of(key))
            val u = DetailUi(this, p) { hideGps() }
            if (key == "speed") place(u.root, plateButton("Fahrt neu starten") { log.reset(); page.trip = 0.0; p.refresh() }, 834, 12, 220, 46)
            u to p
        }
        shownPage = p; if (key == "speed") p.value("speed", shownSpeed); gpsInfo(p); p.refresh(); setContentView(u.root)
    }
    private fun hideGps() { shownPage = null; setContentView(root) }
    @Deprecated("") override fun onBackPressed() { if (shownPage != null) hideGps() else @Suppress("DEPRECATION") super.onBackPressed() }
    private var shownSpeed = 0f
    private fun setSpeed(v: Float) { shownSpeed = v; page.value("speed", v); shownPage?.takeIf { it.def.key == "speed" }?.value("speed", v) }
    private fun gpsInfo(p: DetailPage) {
        when (p.def.key) { "slope" -> p.value("slope", slopePct.toFloat()); "height" -> p.value("height", if (alt.isNaN()) 0f else alt.toFloat()) }
        val ok = lastFix > 0 && android.os.SystemClock.elapsedRealtime() - lastFix < 5000
        p.extra = listOf("Tempo" to "${shownSpeed.roundToInt()} km/h", "Quelle" to if (ok) src else "kein Empfang", "Genauigkeit" to (prev?.takeIf { ok && it.hasAccuracy() }?.let { "${it.accuracy.roundToInt()} m" } ?: "–"),
            "Richtung" to page.direction(), "Steigung" to page.slope, "Höhe" to page.alt).filter { (a, _) -> !a.equals(p.def.title, true) }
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
            page.slope = (if (r > 0) "+" else "") + "$r %".replace('-', '−')
            page.value("slope", slopePct.toFloat())
            SpeedLog.slope.add(slopePct.toFloat(), 0f, 0.0, lastFix); SpeedLog.height.add(alt.toFloat(), 0f, 0.0, lastFix)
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
            shownPage?.let { gpsInfo(it); it.refresh() }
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

/** Die gezeichnete Tacho-Seite: zwei LED-Instrumente, Tank und Verbrauch als kleine Uhren darin, Navigation in der Mitte. */
class TachoPage(ctx: Context) : DialPage(ctx) {
    override val carbon = true
    private val speed = ledDial(270f, 344f, 262f, Gauges.of("speed"), 0.115f, 0.745f, leds = 60)
    private val rpm = ledDial(1010f, 344f, 262f, Gauges.of("rpm"), 0.19f, leds = 60).apply { ledZones = LedPainter.RPM }
    private val tank = subDial(270f, 486f, 79f, Gauges.of("tank"), 0.21f, listOf("E", "", "½", "", "F"))
    private val cons = subDial(1010f, 486f, 79f, Gauges.of("cons"), 0.18f)
    private val art = SlopeArt()
    var heading = -1f
    var trip = 0.0
    var slope = "0 %"
    var alt = "– m"
    private var icon: Bitmap? = null
    private var title = "Keine Navigation"; private var text = ""; private var eta = "–"; private var etaSub = ""
    private val arrow = ctx.getDrawable(R.drawable.ic_nav)!!.mutate()
    // Maps liefert den Pfeil meist weiß auf durchsichtig → in der Leitfarbe zeigen; ein Bild mit Hintergrund bleibt, wie es ist
    private val ip = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val tint = PorterDuffColorFilter(ACC, PorterDuff.Mode.MULTIPLY)
    private val ir = RectF(582f, 126f, 698f, 242f)

    fun nav(b: Bitmap?, t: String, x: String, e: String, s: String) {
        icon = b; title = t; text = x; eta = e; etaSub = s
        ip.colorFilter = if (b != null && Color.alpha(b.getPixel(0, 0)) < 40) tint else null
        invalidate()
    }
    fun refreshObd() { for (k in listOf("rpm", "tank", "cons", "avg", "avgTank", "used", "cost")) { val x = Obd.get(k); value(k, x); Alarms.check(context, Gauges.of(k), x, Obd.live) }; invalidate() }
    fun taps(f: (Dial, String, String) -> Unit) { f(speed, "speed", "Tempo"); f(rpm, "rpm", "Drehzahl"); f(tank, "tank", "Tank"); f(cons, "cons", "Verbrauch") }
    private val names = arrayOf("N", "NO", "O", "SO", "S", "SW", "W", "NW")
    fun direction() = if (heading < 0) "–" else "${names[((heading + 22.5f) / 45f).toInt() % 8]} ${heading.roundToInt() % 360}°"

    override fun drawBase(c: Canvas) {
        led.background(c, listOf(speed, rpm))
        if (!Obd.live) {
            dp.text(c, "Drehzahl, Tank, Verbrauch:", 640f, 32f, 16f, Dc.YELLOW)
            dp.text(c, "nur Beispielwerte (kein OBD)", 640f, 53f, 16f, Dc.YELLOW)
        }
        for (d in listOf(speed, rpm, tank, cons)) led.face(c, d)
        dp.text(c, "km/h ›", 270f, 364f, 18f, Dc.SUB); dp.text(c, "U/min ›", 1010f, 364f, 18f, Dc.SUB)
        dp.text(c, if (Obd.live) "Tank ›" else "km ›", 270f, 510f, 14f, Dc.SUB); dp.text(c, "l/100 ›", 1010f, 510f, 14f, Dc.SUB)
        led.box(c, 534f, 112f, 212f, 432f, 18f)
        led.fade(c, 546f, 734f, 409f)
        dp.text(c, "Steigung ›", 648f, 473f, 16f, Dc.SUB, Paint.Align.LEFT)
        led.strip(c, 6)
        listOf("Ø Fahrt ›", "Seit Tanken ›", "Verbraucht ›", "Spritkosten ›", "Strecke ›", "Höhe ›").forEachIndexed { i, s -> dp.text(c, s, mx(i), 646f, 17f, Dc.SUB) }
    }
    private fun mx(i: Int) = 30f + 1220f / 6 * (i + 0.5f)

    override fun drawLive(c: Canvas) {
        val demo = if (Obd.live) Dc.WHITE else Dc.YELLOW   // Beispielwerte gelb, echte Werte weiß
        led.live(c, speed, v("speed")); led.live(c, rpm, v("rpm")); led.live(c, tank, v("tank")); led.live(c, cons, v("cons"))
        led.num(c, "${v("speed").roundToInt()}", 266f, 334f, 78f, maxW = 190f, glow = true)
        led.num(c, "${v("rpm").toInt() / 10 * 10}", 1008f, 331f, 46f, demo, maxW = 190f, glow = true)
        led.num(c, if (Obd.live) "${(v("tank") * 25).roundToInt()} %" else "540", 269f, 492f, 18f, demo, maxW = 58f)
        led.num(c, dp.num(v("cons"), 1), 1009f, 493f, 20f, demo, maxW = 56f)
        val sp = Gauges.of("speed")
        if (Alarms.image(context, sp) && Alarms.active(context, sp, v("speed"))) {
            dp.box(c, 452f, 562f, 376f, 42f, 0xFFD8141C.toInt(), 0xFF96090F.toInt(), Dc.WHITE)
            dp.text(c, "Tempo über ${Alarms.limit(context, sp).roundToInt()} km/h", 640f, 591f, 23f, Dc.WHITE)
        }
        // Navigation
        val b = icon
        if (b != null) c.drawBitmap(b, null, ir, ip)
        else { arrow.setTint(Dc.DIM); arrow.setBounds(594, 138, 686, 230); arrow.draw(c) }
        if (title.length <= 10) led.num(c, title, 640f, 286f, 34f, maxW = 190f) else dp.text(c, title, 640f, 284f, 26f, Dc.WHITE, maxW = 192f)
        dp.center2(c, text, 640f, 314f, 18f, Dc.SUB, 194f)
        dp.text(c, "Ankunft $eta ›", 640f, 373f, 21f, Dc.WHITE)
        dp.text(c, etaSub, 640f, 396f, 15f, Dc.DIM, maxW = 194f)
        art.draw(c, 552f, 424f, 84f, 58f, v("slope"), 62f)
        led.num(c, slope, 648f, 452f, 23f, align = Paint.Align.LEFT, maxW = 88f)
        dp.text(c, "Richtung ${direction()}", 640f, 519f, 18f, Dc.SUB)
        // untere Leiste
        led.numUnit(c, dp.num(v("avg"), 1), "l/100", mx(0), 681f, 31f, demo); led.numUnit(c, dp.num(v("avgTank"), 1), "l/100", mx(1), 681f, 31f, demo)
        led.numUnit(c, dp.num(v("used"), 1), "l", mx(2), 681f, 31f, demo); led.numUnit(c, dp.num(v("cost"), 0), "THB", mx(3), 681f, 31f, demo)
        led.numUnit(c, dp.num((trip / 1000).toFloat(), 1), "km", mx(4), 681f, 31f, Dc.WHITE); led.numUnit(c, alt.removeSuffix(" m"), "m", mx(5), 681f, 31f, Dc.WHITE)
    }
}
