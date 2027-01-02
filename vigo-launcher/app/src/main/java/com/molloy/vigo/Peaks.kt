package com.molloy.vigo

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Ein Höchstwert: wie viel, wann (Uhrzeit des Radios) und bei welchem Tempo. Kein Ort. */
class Peak(val v: Float, val t: Long, val kmh: Float)

/** Höchstwerte der laufenden oder letzten Fahrt und die Rekorde. Gezählt wird nur bei laufendem Motor. */
object Peaks {
    /** Reihenfolge auf der Seite; dahinter der höchste glaubhafte Wert, darüber ist es ein Lesefehler. */
    private val LIMIT = linkedMapOf("kmh" to 220f, "rpm" to 6000f, "boost" to 2.5f, "cons" to 300f, "lph" to 80f, "inj" to 150f, "maf" to 300f, "rail" to 2200f, "cool" to 160f, "atf" to 200f, "iat" to 150f, "fuelT" to 150f)
    val keys: Set<String> = LIMIT.keys
    /** Unter diesem Tempo sagt „l/100 km“ nichts aus: Beim Anfahren wird der Wert beliebig groß. */
    const val MIN_KMH = 30f
    /** Nach dieser Pause beginnt eine neue Fahrt; ein Tankstopp zählt noch zur alten. */
    const val PAUSE = 30 * 60_000L

    private val trip = HashMap<String, Peak>(); private val best = HashMap<String, Peak>()
    var start = 0L; private set
    private var last = 0L; private var ctx: Context? = null; private var savedAt = 0L; private var dirty = false
    @Synchronized fun trip(k: String) = trip[k]
    @Synchronized fun best(k: String) = best[k]

    @Synchronized fun add(k: String, v: Float, kmh: Float, t: Long) {
        if (v.isNaN() || v <= 0f || v > (LIMIT[k] ?: return)) return
        if (k == "cons" && !(kmh >= MIN_KMH)) return
        if (start == 0L || kotlin.math.abs(t - last) > PAUSE) { trip.clear(); start = t; dirty = true }
        last = t
        if (v > (trip[k]?.v ?: 0f)) { trip[k] = Peak(v, t, kmh); dirty = true }
        if (v > (best[k]?.v ?: 0f)) { best[k] = Peak(v, t, kmh); dirty = true }
        // Neue Werte nach spätestens 2 s sichern, denn das Radio beendet die App beim Ausschalten hart; das Fahrtende jede Minute
        val e = SystemClock.elapsedRealtime(); if (savedAt == 0L || e - savedAt > if (dirty) 2000 else 60_000) { savedAt = e; save() }
    }
    private fun p(c: Context) = c.applicationContext.getSharedPreferences("spitzen", Context.MODE_PRIVATE)
    fun pack(m: Map<String, Peak>) = m.entries.joinToString(";") { (k, x) -> "$k,${x.v},${x.t},${x.kmh}" }
    fun unpack(s: String?): Map<String, Peak> = s.orEmpty().split(';').mapNotNull { q -> val a = q.split(','); if (a.size != 4 || a[0] !in keys) null else try { a[0] to Peak(a[1].toFloat(), a[2].toLong(), a[3].toFloat()) } catch (_: NumberFormatException) { null } }.toMap()
    private fun save() { dirty = false; p(ctx ?: return).edit().putString("fahrt", pack(trip)).putString("rekord", pack(best)).putLong("start", start).putLong("ende", last).apply() }
    @Synchronized fun load(c: Context) {
        if (ctx != null) return
        ctx = c.applicationContext; val q = p(c); trip.putAll(unpack(q.getString("fahrt", null))); best.putAll(unpack(q.getString("rekord", null))); start = q.getLong("start", 0); last = q.getLong("ende", 0)
    }
    /** Fahrt und Rekorde auf null. */
    @Synchronized fun clear(c: Context) { load(c); trip.clear(); best.clear(); start = 0; last = 0; save() }
    /** Wie nach einem Neustart der App. */
    @Synchronized fun forget() { ctx = null; trip.clear(); best.clear(); start = 0; last = 0; savedAt = 0 }
}

/** Fünfter Reiter: höchste Werte dieser Fahrt, darunter der Rekord. */
class PeakActivity : Activity() {
    private lateinit var page: PeakPage
    private val h = Handler(Looper.getMainLooper())
    private var sure = 0L
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState); Peaks.load(this)
        page = PeakPage(this)
        val root = pageRoot(page)
        place(root, whiteHome(), 24, 12, 60, 46); placeTabs(root, 4); placeBadge(root)
        PeakPage.KEYS.forEachIndexed { i, k -> val b = PeakPage.box(i); tapBox(root, b.left.toInt(), b.top.toInt(), b.width().toInt(), b.height().toInt(), k) { openDetail(k) } }
        // Zweimal tippen, damit die Rekorde nicht aus Versehen weg sind
        place(root, plateButton("Alles auf null") { }.apply { setOnClickListener {
            val t = SystemClock.uptimeMillis()
            if (sure != 0L && t - sure < 4000) { Peaks.clear(this@PeakActivity); sure = 0L; text = "Alles auf null"; page.refresh() }
            else { sure = t; text = "Wirklich löschen?"; postDelayed({ if (sure == t) { sure = 0L; text = "Alles auf null" } }, 4000) }
        } }, 1030, 656, 226, 52)
        setContentView(root)
    }
    override fun onResume() { super.onResume(); h.post(tick) }
    override fun onPause() { super.onPause(); h.removeCallbacks(tick) }
    private val tick = object : Runnable { override fun run() { page.refresh(); h.postDelayed(this, 1000) } }
}

class PeakPage(ctx: Context) : DialPage(ctx) {
    override val carbon = true
    private val left = Paint.Align.LEFT; private val right = Paint.Align.RIGHT
    private val hm = SimpleDateFormat("HH:mm", Locale.GERMANY); private val dm = SimpleDateFormat("dd.MM.", Locale.GERMANY)
    // Beispiel, solange kein Adapter je Werte geliefert hat
    private val demo = mapOf("kmh" to 96f, "rpm" to 3350f, "boost" to 1.05f, "cons" to 42f, "lph" to 27f, "inj" to 68f, "maf" to 112f, "rail" to 1350f, "cool" to 92f, "atf" to 84f, "iat" to 47f, "fuelT" to 52f)
    private val sample get() = !Obd.live && Peaks.start == 0L
    private var was = sample
    fun refresh() { if (sample != was) { was = sample; redrawBase() }; invalidate() }

    override fun drawBase(c: Canvas) {
        led.background(c, emptyList())
        if (sample) dp.text(c, "gelb = Beispiel", 612f, 41f, 16f, Dc.YELLOW, left)
        KEYS.forEachIndexed { i, k -> val b = box(i); val g = Gauges.of(k)
            led.box(c, b.left, b.top, b.width(), b.height(), 14f)
            dp.text(c, "${NAMES[i]} ›", b.left + 18f, b.top + 32f, 20f, Dc.SUB, left); dp.text(c, g.unit, b.right - 18f, b.top + 98f, 20f, Dc.SUB, right)
            dp.p.style = Paint.Style.FILL; dp.p.color = 0x30FFFFFF; c.drawRect(b.left + 18f, b.top + 142f, b.right - 18f, b.top + 143.5f, dp.p) }
    }
    override fun drawLive(c: Canvas) {
        KEYS.forEachIndexed { i, k ->
            val b = box(i); val g = Gauges.of(k); val dec = if (k == "cons" || k == "lph") 1 else g.dec
            val x = if (sample) Peak(demo.getValue(k), 0, 88f) else Peaks.trip(k); val r = if (sample) x else Peaks.best(k)
            val s = { v: Float -> if (k == "rpm" || k == "rail") dp.tens(v) else dp.num(v, dec) }
            val top = x != null && r != null && x.v >= r.v && !sample
            led.num(c, x?.let { s(it.v) } ?: "–", b.left + 18f, b.top + 98f, 52f, if (sample) Dc.YELLOW else Dc.WHITE, left, maxW = 196f, glow = top)
            if (x != null && !sample) dp.text(c, hm.format(Date(x.t)) + (if (k != "kmh" && !x.kmh.isNaN()) " bei ${dp.num(x.kmh, 0)} km/h" else ""), b.left + 18f, b.top + 130f, 18f, Dc.SUB, left)
            val txt = if (sample) "Rekord" else if (r == null) "Noch kein Rekord" else if (top) "Neuer Rekord" else "Rekord ${s(r.v)} am ${dm.format(Date(r.t))}"
            dp.text(c, txt, b.left + 18f, b.top + 169f, 18f, if (top) ACC else Dc.WHITE, left, maxW = b.width() - 36f)
        }
        dp.text(c, if (sample) "Ohne OBD-Adapter gibt es keine Werte" else if (Peaks.start == 0L) "Zählt, sobald der Motor läuft" else "Höchstwerte der Fahrt ab ${hm.format(Date(Peaks.start))} Uhr. Nach 30 min Pause beginnt eine neue Fahrt.", 26f, 690f, 20f, Dc.SUB, left, maxW = 980f)
    }
    companion object {
        val KEYS = Peaks.keys.toList()
        private val NAMES = listOf("Tempo", "Drehzahl", "Ladedruck", "Verbrauch", "Verbrauch je Stunde", "Einspritzmenge", "Luftmasse", "Raildruck", "Kühlmittel", "Getriebeöl", "Ansaugluft", "Diesel")
        fun box(i: Int): android.graphics.RectF { val x = 24f + i % 4 * 310f; val y = 72f + i / 4 * 194f; return android.graphics.RectF(x, y, x + 302f, y + 186f) }
    }
}
