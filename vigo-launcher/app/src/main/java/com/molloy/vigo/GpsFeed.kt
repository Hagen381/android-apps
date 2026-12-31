package com.molloy.vigo

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import java.net.DatagramPacket
import java.net.DatagramSocket
import kotlin.math.roundToInt

/** Tempo, Richtung, Höhe und Steigung aus dem GPS (Handy vor Radio) – für Tacho-Seite und Splitscreen. */
/** [record] aus: nur anzeigen, nicht in Verlauf und Strecke mitschreiben (sonst zählt es neben dem Tacho doppelt). */
class GpsFeed(ctx: Context, private val record: Boolean = true, private val pollMs: Long = 500, private val onChange: () -> Unit) {
    private val app = ctx.applicationContext
    private val h = Handler(Looper.getMainLooper())
    private val log = SpeedLog.now
    private var lastFix = 0L
    /** Tempo aus dem GPS, 0 ohne Empfang. */
    var gpsSpeed = 0f; private set
        get() = if (ok()) field else 0f
    /** Angezeigtes Tempo: vom Auto (OBD); das GPS springt nur ein, wenn das Auto keines liefert. */
    val speed get() = Obd.speed() ?: gpsSpeed
    fun hasSpeed() = Obd.speed() != null || ok()
    var accuracy: Float? = null; private set
    var slopeText = "0 %"; private set
    var altText = "– m"; private set

    // Höhe und Steigung
    var alt = Double.NaN; private set
    private var dist = 0.0
    private var prev: Location? = null
    private var prevSrc = ""
    private val speedFilter = SpeedFilter()
    private val samples = ArrayDeque<Pair<Double, Double>>()   // (Strecke, Höhe)
    var slopePct = 0.0; private set
    private var sAlt = Double.NaN
    private val geoidOff0 by lazy { app.getSharedPreferences("tacho", Context.MODE_PRIVATE).getFloat("geoid", 24f).toDouble() }
    private var geoidOffSet = Double.NaN
    private var geoidOff: Double
        get() = if (geoidOffSet.isNaN()) geoidOff0 else geoidOffSet
        set(v) { geoidOffSet = v }
    private var slopeBaro = false
    var heading = -1f; private set

    private fun age() = android.os.SystemClock.elapsedRealtime() - lastFix
    fun ok() = lastFix > 0 && age() < 5000
    fun status() = if (ok()) (if (src == "Radio" && phoneNote.isNotEmpty()) "GPS ● Radio · Handy: $phoneNote" else "GPS ● $src") else if (noAccess) "kein GPS-Zugriff" else "suche GPS …"
    private var noAccess = false
    fun direction() = directionText(heading)

    /** Tempo-, Steigungs- und Höhenseite mit den aktuellen Werten versorgen. */
    fun fill(p: DetailPage) {
        when (p.def.key) { "speed" -> p.value("speed", speed); "slope" -> p.value("slope", slopePct.toFloat()); "height" -> p.value("height", if (alt.isNaN()) 0f else alt.toFloat()) }
        val ok = ok()
        val sp = p.def.key == "speed"; val car = Obd.speed() != null
        p.extra = listOf("Tempo" to "${speed.roundToInt()} km/h", "Quelle" to if (sp && car) "Auto (OBD)" else if (ok) src else "kein Empfang",
            "Laut GPS" to if (!sp) "" else if (ok) "${gpsSpeed.roundToInt()} km/h" else "–", "Genauigkeit" to (accuracy?.takeIf { ok }?.let { "${it.roundToInt()} m" } ?: "–"),
            "Richtung" to direction(), "Steigung" to if (sp) "" else slopeText, "Höhe" to altText).filter { (a, b) -> b.isNotEmpty() && !a.equals(p.def.title, true) }
    }

    @SuppressLint("MissingPermission")
    fun start() {
        if (polling) return
        val lm = app.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        noAccess = false
        try { lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 500L, 0f, listener) } catch (_: Exception) { noAccess = true }
        polling = true; pollPhone()
    }
    fun stop() {
        try { (app.getSystemService(Context.LOCATION_SERVICE) as LocationManager).removeUpdates(listener) } catch (_: Exception) { }
        polling = false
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
    var src = ""; private set
    @Volatile private var phoneNote = "keine Antwort"
    private var phoneAddr: java.net.InetAddress? = null

    /** Abfrage neu starten, Handy neu suchen, Radio-GPS 5 s zurückhalten. */
    fun research() {
        phoneAddr = null; phoneFix = 0L; phoneNote = "suche …"
        radioHold = android.os.SystemClock.elapsedRealtime() + 5000
        lastFix = 0L; src = ""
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
                    val to = phoneAddr?.let { listOf(it) } ?: LightLink.targets(app)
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
                val rest = pollMs - (android.os.SystemClock.elapsedRealtime() - t0)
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
        accuracy = if (l.hasAccuracy()) l.accuracy else null
        val acc = if (l.hasAccuracy()) l.accuracy else 20f
        val kmh = if (l.hasSpeed()) l.speed * 3.6f
            else if (p != null && l.time > p.time) p.distanceTo(l) / ((l.time - p.time) / 1000f) * 3.6f else 0f
        val v = speedFilter.add(kmh, lastFix, acc)
        if (v >= 6f && l.hasBearing()) heading = l.bearing
        gpsSpeed = v
        if (record) Alarms.check(app, Gauges.of("speed"), speed, true)

        val m = if (p != null) p.distanceTo(l).toDouble() else 0.0
        dist += m
        // Strecke und Tempoverlauf schreibt sonst der dauerhafte Zähler mit dem Radio-GPS; hier nur, wenn der nichts empfängt
        if (record && !Km.active()) log.add(Obd.speed() ?: v, Obd.speed() ?: kmh, if (m < 500) m else 0.0, lastFix)
        prev = l
        // Anzeige: Meereshöhe vom Handy, sonst GPS-Höhe. Steigung: Luftdruck vom Handy, sonst GPS-Höhe.
        val msl = l.extras?.getDouble("msl", -9999.0) ?: -9999.0
        val pr = l.extras?.getFloat("press", -1f) ?: -1f
        // Radio-GPS kennt nur die Höhe übers Erdmodell → Versatz zur Meereshöhe vom Handy lernen (Samui: ca. +24 m)
        if (msl > -9000 && l.hasAltitude()) {
            val off = msl - l.altitude
            if (kotlin.math.abs(off - geoidOff) > 0.5) { geoidOff = off; app.getSharedPreferences("tacho", Context.MODE_PRIVATE).edit().putFloat("geoid", off.toFloat()).apply() }
        }
        val raw = if (msl > -9000) msl else if (l.hasAltitude()) l.altitude + geoidOff else Double.NaN
        if (!raw.isNaN()) {
            alt = if (alt.isNaN()) raw else alt * 0.8 + raw * 0.2
            altText = "${alt.roundToInt()} m"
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
            slopeText = (if (r > 0) "+" else "") + "$r %".replace('-', '−')
            if (record) { SpeedLog.slope.add(slopePct.toFloat(), 0f, 0.0, lastFix); SpeedLog.height.add(alt.toFloat(), 0f, 0.0, lastFix) }
        }
        onChange()
    }
}

private val DIRS = arrayOf("N", "NO", "O", "SO", "S", "SW", "W", "NW")
fun directionText(heading: Float) = if (heading < 0) "–" else "${DIRS[((heading + 22.5f) / 45f).toInt() % 8]} ${heading.roundToInt() % 360}°"
