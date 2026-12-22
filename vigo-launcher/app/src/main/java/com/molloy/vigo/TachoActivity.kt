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
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.util.concurrent.Executors
import kotlin.math.*

/**
 * Tacho im Race-Stil (Entwurf C): Rundinstrument 0–180 km/h vom GPS des Radios,
 * Himmelsrichtung, links der Navi-Hinweis aus Google Maps (über die Brücke auf dem Handy),
 * rechts Steigung und Höhe mit Verlauf.
 */
class TachoActivity : Activity() {
    private lateinit var gauge: GaugeView
    private lateinit var slope: SlopeView
    private lateinit var slopeTx: TextView
    private lateinit var altTx: TextView
    private lateinit var spark: SparkView
    private lateinit var etaTx: TextView
    private lateinit var etaSub: TextView
    private lateinit var gpsTx: TextView
    private lateinit var navIcon: ImageView
    private lateinit var navTitle: TextView
    private lateinit var navText: TextView
    private lateinit var navSub: TextView
    private val h = Handler(Looper.getMainLooper())
    private val pool = Executors.newSingleThreadExecutor()
    private var lm: LocationManager? = null
    private var lastFix = 0L

    // Höhe und Steigung
    private var alt = Double.NaN
    private var dist = 0.0
    private var prev: Location? = null
    private val samples = ArrayDeque<Pair<Double, Double>>()   // (Strecke, Höhe)
    private val profile = ArrayList<Float>()
    private var lastProfileDist = -999.0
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
        window.decorView.background = GrillBg(this, 0.5f, true)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(26), dp(18), dp(30), dp(20))
            background = GrillBg(this@TachoActivity, 0.5f, true)
        }
        gpsTx = sportLabel("suche GPS …", 19f, Sport.RED_SOFT, exo(true))
        // Button: Tippen sucht das Handy-GPS neu und gibt ihm Vorrang
        gpsTx.apply {
            background = pressable(0x22FFFFFF, 10); isClickable = true
            setPadding(dp(12), dp(4), dp(12), dp(4))
            setOnClickListener { refreshGps() }
        }
        root.addView(sportHeader("TACHO", gpsTx), LinearLayout.LayoutParams(-1, dp(48)))

        val body = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        root.addView(body, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(14) })

        // Links: Navigation
        val left = column()
        left.addView(lab("Navigation"))
        navIcon = ImageView(this).apply { setImageResource(R.drawable.ic_nav); setColorFilter(Sport.OFF) }
        left.addView(navIcon, LinearLayout.LayoutParams(dp(120), dp(120)).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(10) })
        navTitle = multi("Keine Navigation", 30f, Col.WHITE, orbitron(true), 2)
        navText = multi("Ziel in Maps auf dem Handy starten", 21f, Sport.PALE, exo(true), 2)
        navSub = multi("", 18f, Sport.RED_TEXT, exo(false), 2)
        left.addView(navTitle, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        left.addView(navText, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        left.addView(navSub, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        // Ankunft direkt unter dem Navi-Hinweis
        left.addView(View(this).apply { setBackgroundColor(tc(0x80FF3A24.toInt())) }, LinearLayout.LayoutParams(-1, 1).apply { topMargin = dp(10) })
        left.addView(lab("Ankunft"), LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(10) })
        etaTx = sportLabel("–", 36f, Col.WHITE, orbitron(true))
        left.addView(etaTx)
        etaSub = multi("", 17f, Sport.RED_TEXT, exo(true), 2)
        left.addView(etaSub)
        body.addView(left, LinearLayout.LayoutParams(dp(300), -1))

        // Mitte: Rundinstrument
        gauge = GaugeView(this)
        body.addView(gauge, LinearLayout.LayoutParams(0, -1, 1f))

        // Rechts: Steigung, Höhe
        val right = column()
        right.addView(lab("Steigung"))
        slope = SlopeView(this)
        right.addView(slope, LinearLayout.LayoutParams(-1, dp(120)).apply { topMargin = dp(6) })
        slopeTx = sportLabel(zero("0 %"), 44f, Sport.RED, orbitron(true)).apply { setShadowLayer(dpf(14f), 0f, 0f, tc(0xFFFF2A14.toInt())) }
        right.addView(slopeTx)
        right.addView(lab("Höhe"), LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(16) })
        altTx = sportLabel("– m", 38f, Col.WHITE, orbitron(true))
        right.addView(altTx)
        spark = SparkView(this)
        right.addView(spark, LinearLayout.LayoutParams(-1, dp(110)).apply { topMargin = dp(8) })
        body.addView(right, LinearLayout.LayoutParams(dp(300), -1))

        setContentView(root)
    }

    private fun column() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(20), dp(24), dp(20))
        background = ChamferBg(this@TachoActivity, 16f, false)
    }
    private fun lab(s: String) = sportLabel(s.uppercase(), 15f, Sport.RED_SOFT, exo(true)).apply { letterSpacing = 0.12f }
    private fun multi(s: String, sp: Float, c: Int, tf: Typeface, lines: Int) = sportLabel(s, sp, c, tf).apply {
        setSingleLine(false); maxLines = lines; gravity = Gravity.CENTER_HORIZONTAL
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
        gpsTx.text = "suche Handy-GPS …"; gpsTx.setTextColor(Sport.RED_SOFT)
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
        val p = prev
        val kmh = if (l.hasSpeed()) l.speed * 3.6f
            else if (p != null && l.time > p.time) p.distanceTo(l) / ((l.time - p.time) / 1000f) * 3.6f else 0f
        val v = if (kmh < 3f) 0f else kmh
        if (v >= 6f && l.hasBearing()) heading = l.bearing
        gauge.set(v, heading)

        if (p != null) dist += p.distanceTo(l).toDouble()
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
            altTx.text = zero("${alt.roundToInt()} m")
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
            slopeTx.text = zero((if (r > 0) "+" else "") + "$r %")
            slope.set(slopePct.toFloat())
            if (dist - lastProfileDist >= 50.0 || profile.isEmpty()) {
                lastProfileDist = dist; profile += alt.toFloat()
                while (profile.size > 40) profile.removeAt(0)
                spark.set(profile)
            }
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
            gpsTx.setTextColor(if (lastFix > 0 && age < 5000) Sport.RED_SOFT else Sport.OFF)
            if (lastFix > 0 && age > 5000) gauge.set(0f, heading)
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
            navIcon.setImageResource(R.drawable.ic_nav); navIcon.setColorFilter(Sport.OFF); navIconKey = ""
            navTitle.text = if (r == null) "Handy nicht erreichbar" else "Keine Navigation"
            navText.text = if (r == null) "Vigo-Connector auf dem Handy an?" else "Ziel in Maps auf dem Handy starten"
            navSub.text = ""; etaTx.text = "–"; etaSub.text = ""
            return
        }
        val f = r.split('\t')
        val title = f.getOrElse(1) { "" }; val text = f.getOrElse(2) { "" }; val sub = f.getOrElse(3) { "" }; val ic = f.getOrElse(4) { "" }
        navTitle.text = title
        navTitle.textSize = if (title.length > 14) 22f else 30f
        navText.text = text
        // Ankunftszeit: erste Uhrzeit in den Feldern; der Rest des Untertitels als Zusatz (Dauer, Strecke)
        val all = "$sub · $text · $title"
        val eta = Regex("""\b(\d{1,2}:\d{2})\b""").find(all)?.groupValues?.get(1)
        etaTx.text = eta?.let { zero(it) } ?: "–"
        etaSub.text = sub
        navSub.text = ""
        if (ic.isNotEmpty() && ic.hashCode().toString() != navIconKey) {
            navIconKey = ic.hashCode().toString()
            try {
                val b = android.util.Base64.decode(ic, android.util.Base64.DEFAULT)
                navIcon.setImageBitmap(BitmapFactory.decodeByteArray(b, 0, b.size)); navIcon.colorFilter = null
            } catch (_: Exception) { }
        } else if (ic.isEmpty()) {
            navIcon.setImageResource(R.drawable.ic_nav); navIcon.setColorFilter(Sport.RED); navIconKey = ""
        }
    }
}

/** Rundinstrument 0–180 km/h mit Leuchtbogen, Zahl in der Mitte und Himmelsrichtung. */
class GaugeView(ctx: Context) : View(ctx) {
    private var speed = 0f
    private var shown = 0f
    private var heading = -1f
    private val d = resources.displayMetrics.density
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = tc(0x2EFF3A24); strokeCap = Paint.Cap.BUTT }
    private val bar = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.BUTT }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; maskFilter = BlurMaskFilter(14 * d, BlurMaskFilter.Blur.NORMAL) }
    private val tick = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.BUTT }
    private val num = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = ctx.orbitron(false); color = tc(0xFFFFD0C8.toInt()) }
    private val big = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = ctx.orbitron(true); color = Color.WHITE }
    private val bigGlow = Paint(big).apply { color = tc(0xFFFF2A14.toInt()); maskFilter = BlurMaskFilter(18 * d, BlurMaskFilter.Blur.NORMAL) }
    private val unit = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = ctx.exo(true); color = tc(0xFFFF8F80.toInt()); letterSpacing = 0.15f }
    private val dir = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = ctx.orbitron(true); color = tc(0xFFFF3A24.toInt()) }
    private val arc = RectF()
    private val needle = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = tc(0xFFFF3A24.toInt()); strokeCap = Paint.Cap.ROUND }
    private val needleGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = tc(0xAAFF2A14.toInt()); strokeCap = Paint.Cap.ROUND; maskFilter = BlurMaskFilter(10 * d, BlurMaskFilter.Blur.NORMAL) }
    private val hub = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = tc(0xFF1A0404.toInt()) }
    private val hubRing = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = tc(0xFFFF3A24.toInt()); style = Paint.Style.STROKE; strokeWidth = 3 * d }

    init { setLayerType(LAYER_TYPE_SOFTWARE, null) }

    fun set(kmh: Float, head: Float) { speed = kmh; heading = head; post(anim) }
    private val anim = object : Runnable {
        override fun run() {
            val diff = speed - shown
            shown += diff * 0.35f
            if (abs(diff) > 0.2f) postOnAnimation(this) else shown = speed
            invalidate()
        }
    }

    override fun onDraw(c: Canvas) {
        val cx = width / 2f; val cy = height * 0.53f
        val r = min(width / 2f, height * 0.5f) - 18 * d
        val w = 22 * d
        val a0 = 135f; val sweep = 270f; val max = 180f
        arc.set(cx - r, cy - r, cx + r, cy + r)
        track.strokeWidth = w
        c.drawArc(arc, a0, sweep, false, track)
        val frac = (shown / max).coerceIn(0f, 1f)
        if (frac > 0.002f) {
            bar.strokeWidth = w
            bar.shader = SweepGradient(cx, cy, intArrayOf(tc(0xFF8A0C04.toInt()), tc(0xFFFF2A14.toInt()), tc(0xFFFF7A50.toInt()), tc(0xFF8A0C04.toInt())), floatArrayOf(0f, 0.5f, 0.74f, 1f))
                .also { m -> Matrix().apply { setRotate(a0 - 10, cx, cy); m.setLocalMatrix(this) } }
            glow.strokeWidth = w; glow.color = tc(0xCCFF2A14.toInt())
            c.drawArc(arc, a0, sweep * frac, false, glow)
            c.drawArc(arc, a0, sweep * frac, false, bar)
        }
        num.textSize = 20 * d
        var v = 0
        while (v <= max) {
            val ang = Math.toRadians((a0 + sweep * v / max).toDouble())
            val major = v % 20 == 0
            val rin = r - w / 2 - (if (major) 30 else 16) * d; val rout = r - w / 2 - 6 * d
            tick.strokeWidth = (if (major) 4 else 2) * d
            tick.color = if (v <= shown) tc(0xFFFF5A40.toInt()) else tc(0x8CFFBEB4.toInt())
            c.drawLine(cx + rout * cos(ang).toFloat(), cy + rout * sin(ang).toFloat(), cx + rin * cos(ang).toFloat(), cy + rin * sin(ang).toFloat(), tick)
            if (major) {
                val rt = r - w / 2 - 52 * d
                c.drawText("$v", cx + rt * cos(ang).toFloat(), cy + rt * sin(ang).toFloat() + 8 * d, num)
            }
            v += 10
        }
        // Nadel mit Leuchten, Drehpunkt in der Mitte
        val na = Math.toRadians((a0 + sweep * frac).toDouble())
        val nl = r - w / 2 - 12 * d
        val nx = cx + nl * cos(na).toFloat(); val ny = cy + nl * sin(na).toFloat()
        val tx0 = cx - 26 * d * cos(na).toFloat(); val ty0 = cy - 26 * d * sin(na).toFloat()
        needleGlow.strokeWidth = 10 * d; c.drawLine(tx0, ty0, nx, ny, needleGlow)
        needle.strokeWidth = 5 * d; c.drawLine(tx0, ty0, nx, ny, needle)
        c.drawCircle(cx, cy, 20 * d, hub); c.drawCircle(cx, cy, 20 * d, hubRing); c.drawCircle(cx, cy, 6 * d, needle)
        // Zahl unter dem Drehpunkt
        val s = zero(shown.roundToInt().toString())
        big.textSize = r * 0.34f; bigGlow.textSize = big.textSize
        val by2 = cy + r * 0.50f
        c.drawText(s, cx, by2, bigGlow)
        c.drawText(s, cx, by2, big)
        unit.textSize = 20 * d
        c.drawText("KM/H", cx, by2 + 30 * d, unit)
        dir.textSize = 28 * d
        val names = arrayOf("N", "NO", "O", "SO", "S", "SW", "W", "NW")
        val ht = if (heading < 0) "–" else "${names[((heading + 22.5f) / 45f).toInt() % 8]} ${heading.roundToInt() % 360}°"
        c.drawText(zero(ht), cx, cy - r * 0.42f, dir)
    }
}

/** Steigung als schräge Linie mit kleinem Auto. */
class SlopeView(ctx: Context) : View(ctx) {
    private var pct = 0f
    private val d = resources.displayMetrics.density
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = tc(0xFFFF3A24.toInt()); strokeWidth = 4 * d; style = Paint.Style.STROKE }
    private val dash = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = tc(0x4DFFB4AA); strokeWidth = 2 * d; style = Paint.Style.STROKE; pathEffect = DashPathEffect(floatArrayOf(6 * d, 6 * d), 0f) }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = tc(0x59FF2A14) }
    private val car = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val wheel = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = tc(0xFFFF3A24.toInt()) }
    fun set(p: Float) { pct = p; invalidate() }
    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val hh = height.toFloat()
        val mid = hh * 0.62f
        val ang = atan(pct / 100f) * 2.2f   // etwas übertrieben, damit man es sieht
        val dy = tan(ang) * w / 2
        c.drawLine(0f, mid, w, mid, dash)
        val p = Path().apply { moveTo(0f, mid + dy); lineTo(w, mid - dy); lineTo(w, hh); lineTo(0f, hh); close() }
        c.drawPath(p, fill)
        c.drawLine(0f, mid + dy, w, mid - dy, line)
        c.save()
        c.translate(w / 2, mid)
        c.rotate(-Math.toDegrees(ang.toDouble()).toFloat())
        val cw = 70 * d
        c.drawRoundRect(RectF(-cw / 2, -26 * d, cw / 2, -8 * d), 4 * d, 4 * d, car)
        c.drawRoundRect(RectF(-cw / 2 + 12 * d, -40 * d, cw / 2 - 26 * d, -22 * d), 4 * d, 4 * d, car)
        c.drawCircle(-cw / 2 + 14 * d, -7 * d, 7 * d, wheel)
        c.drawCircle(cw / 2 - 14 * d, -7 * d, 7 * d, wheel)
        c.restore()
    }
}

/** Höhenverlauf der letzten Strecke als Linie. */
class SparkView(ctx: Context) : View(ctx) {
    private var pts: List<Float> = emptyList()
    private val d = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = tc(0xFFFF5A40.toInt()); strokeWidth = 3 * d; style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND }
    fun set(v: List<Float>) { pts = v.toList(); invalidate() }
    override fun onDraw(c: Canvas) {
        if (pts.size < 2) return
        val lo = pts.min(); val hi = max(pts.max(), lo + 10f)
        val path = Path()
        pts.forEachIndexed { i, v ->
            val x = width * i / (pts.size - 1f)
            val y = height - 4 * d - (v - lo) / (hi - lo) * (height - 8 * d)
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        c.drawPath(path, p)
    }
}

/** Orbitron fett zeichnet die Null durchgestrichen – das runde „O“ sieht im Race-Stil sauberer aus. */
fun zero(s: String) = s.replace('0', 'O')
