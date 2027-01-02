package com.molloy.vigo

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

private fun th(v: Float) = String.format(Locale.GERMANY, "%,.0f", v)
private fun day(t: Long, f: String = "dd.MM.") = SimpleDateFormat(f, Locale.GERMANY).format(Date(t))
private val MON = arrayOf("Jan", "Feb", "Mär", "Apr", "Mai", "Jun", "Jul", "Aug", "Sep", "Okt", "Nov", "Dez")
private val MONL = arrayOf("Januar", "Februar", "März", "April", "Mai", "Juni", "Juli", "August", "September", "Oktober", "November", "Dezember")

/** Tankseite (Entwurf T1): Tankinhalt mit Reichweite, Verbrauch, letzte Füllung. Alles aus dem Tankbuch, ohne OBD. */
class TankActivity : Activity() {
    private lateinit var page: TankPage
    private val h = Handler(Looper.getMainLooper())
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        page = TankPage(this)
        val root = pageRoot(page)
        place(root, whiteHome(), 24, 12, 60, 46)
        placeTabs(root, 2)
        placeBadge(root)
        dialTap(root, page.tank, "Reichweite") { stats(0) }
        dialTap(root, page.cons, "Verbrauch") { stats(1) }
        tapBox(root, 534, 98, 212, 370, "Letzte Füllung") { stats(3) }
        listOf(2, 2, 1, 2, 2, 3).forEachIndexed { i, k -> tapBox(root, (30 + 1220 / 6f * i).toInt() + 6, 618, 191, 98, "Statistik $i") { stats(k) } }
        place(root, plateButton("Tanken") { startActivity(Intent(this, TankEntryActivity::class.java)) }.apply { textSize = 26f; background = plate(true) }, 534, 486, 212, 84)
        setContentView(root)
    }
    private fun stats(i: Int) = startActivity(Intent(this, TankStatsActivity::class.java).putExtra("tab", i))
    override fun onResume() { super.onResume(); h.post(tick) }
    override fun onPause() { super.onPause(); h.removeCallbacks(tick) }
    private val tick = object : Runnable { override fun run() { page.show(Tankbuch.data(this@TankActivity)); h.postDelayed(this, 2000) } }
}

class TankPage(ctx: Context) : DialPage(ctx) {
    override val carbon = true
    val tank = ledDial(270f, 344f, 262f, Gauges.of("tank"), 0.14f, 0.745f, leds = 60, labels = listOf("E", "¼", "½", "¾", "F")).apply { ledZones = emptyList() }
    val cons = ledDial(1010f, 344f, 262f, Gauges.of("avgTank"), 0.14f, 0.745f, leds = 60)
    private var d = TankData(emptyList(), null, Tankbuch.SIZE, 0)
    fun show(x: TankData) { d = x; value("tank", (x.gauge ?: 0f) * 4f); value("cons", x.avg ?: 0f); invalidate() }
    private fun mx(i: Int) = 30f + 1220f / 6 * (i + 0.5f)

    override fun drawBase(c: Canvas) {
        led.background(c, listOf(tank, cons))
        led.face(c, tank); led.face(c, cons)
        dp.text(c, "km Reichweite ›", 270f, 370f, 19f, Dc.SUB); dp.text(c, "Ø l/100 km ›", 1010f, 370f, 19f, Dc.SUB)
        led.box(c, 534f, 98f, 212f, 370f, 18f)
        led.strip(c, 6)
        listOf("Kosten je km ›", "", "Ausgewertet ›", "Getankt ›", "Ø Preis ›", "Tankungen ›").forEachIndexed { i, s -> dp.text(c, s, mx(i), 646f, 17f, Dc.SUB) }
    }
    override fun drawLive(c: Canvas) {
        led.live(c, tank, v("tank")); led.live(c, cons, v("cons"))
        led.num(c, d.range?.toString() ?: "–", 267f, 338f, 66f, if (d.left != null && d.left!! < Tankbuch.RESERVE + 8f) Dc.RED_HI else Dc.WHITE, maxW = 200f, glow = true)
        led.num(c, d.avg?.let { dp.num(it, 1) } ?: "–", 1007f, 338f, 66f, maxW = 200f, glow = true)
        val l = d.last; val m = d.months(1)[0]
        if (l == null) {
            dp.text(c, "Tankbuch leer", 640f, 140f, 22f, Dc.WHITE)
            listOf("Beim nächsten", "Volltanken auf", "„Tanken“ tippen.", "", "Verbrauch und", "Reichweite gibt es", "ab der zweiten", "Volltankung.").forEachIndexed { i, s -> dp.text(c, s, 640f, 190f + i * 30f, 19f, Dc.SUB) }
        } else {
            dp.text(c, "Letzte Füllung ›", 640f, 134f, 19f, Dc.SUB); dp.text(c, day(l.t, "dd.MM.yyyy"), 640f, 162f, 18f, Dc.DIM)
            led.num(c, "${dp.num(l.liters, 1)} l", 638f, 212f, 38f, maxW = 190f)
            dp.text(c, "à ${dp.num(l.price, 2)} THB", 640f, 244f, 19f, Dc.SUB)
            led.num(c, "${th(l.total)} THB", 638f, 282f, 26f, maxW = 190f)
            led.fade(c, 546f, 734f, 304f)
            dp.text(c, "Danach gefahren", 640f, 338f, 17f, Dc.DIM)
            led.num(c, d.since?.let { "${th(it.toFloat())} km" } ?: "–", 638f, 378f, 32f, maxW = 190f)
            val r = d.left
            dp.text(c, if (r != null) "Rest ca. ${r.roundToInt()} l" else "Rest erst nach der", 640f, if (r != null) 432f else 420f, if (r != null) 20f else 16f, if (r != null) Dc.WHITE else Dc.DIM)
            if (r == null) dp.text(c, "2. Volltankung", 640f, 442f, 16f, Dc.DIM)
        }
        dp.text(c, "${MONL[m.month]} ›", mx(1), 646f, 17f, Dc.SUB)
        fun f(i: Int, s: String?, u: String) = if (s == null) led.num(c, "–", mx(i), 681f, 31f) else led.numUnit(c, s, u, mx(i), 681f, 29f, Dc.WHITE)
        f(0, d.perKm?.let { dp.num(it, 2) }, "THB"); f(1, th(m.cost), "THB"); f(2, if (d.km > 0) th(d.km.toFloat()) else null, "km")
        f(3, if (l != null) dp.num(d.liters, 0) else null, "l"); f(4, d.avgPrice?.let { dp.num(it, 2) }, "THB"); led.num(c, "${d.fills.size}", mx(5), 681f, 31f)
    }
}

// ---------- Statistik ----------

class TankStatsActivity : Activity() {
    private var tab = 0
    private lateinit var page: TankStatsPage
    override fun onCreate(savedInstanceState: Bundle?) { super.onCreate(savedInstanceState); tab = savedInstanceState?.getInt("tab") ?: intent.getIntExtra("tab", 0); build() }
    override fun onSaveInstanceState(o: Bundle) { super.onSaveInstanceState(o); o.putInt("tab", tab) }
    override fun onResume() { super.onResume(); page.show(Tankbuch.data(this)) }
    private fun build(at: Int = 0) {
        page = TankStatsPage(this, tab); page.first = at; page.show(Tankbuch.data(this))
        val root = pageRoot(page)
        place(root, whiteHome(), 24, 12, 60, 46)
        place(root, plateButton("‹ Zurück") { finish() }, 96, 12, 120, 46)
        place(root, segTabs(TankStatsPage.TABS, tab) { tab = it; build() }, 232, 12, 600, 46)
        placeBadge(root)
        if (tab == 0) {
            tapBox(root, 30, 90, 592, 322, "Füllstand einstellen") { startActivity(Intent(this, LevelActivity::class.java)) }
            tapBox(root, 30, 634, 592, 58, "Kilometerstand eintragen") { startActivity(Intent(this, KmActivity::class.java)) }
            place(root, plateButton("−") { Tankbuch.resize(this, -1); page.show(Tankbuch.data(this)) }.apply { textSize = 28f }, 664, 474, 74, 66)
            place(root, plateButton("+") { Tankbuch.resize(this, 1); page.show(Tankbuch.data(this)) }.apply { textSize = 28f }, 912, 474, 74, 66)
        }
        if (tab == 3) {
            for (i in 0 until TankStatsPage.ROWS) page.row(i)?.let { f -> tapBox(root, 30, 126 + i * 76, 1220, 74, "Tankung ändern") { startActivity(Intent(this, TankEntryActivity::class.java).putExtra("t", f.t)) } }
            place(root, plateButton("‹ Neuere") { if (page.first > 0) build(page.first - TankStatsPage.ROWS) }, 24, 660, 200, 50)
            place(root, plateButton("Ältere ›") { if (page.first + TankStatsPage.ROWS < Tankbuch.all(this).size) build(page.first + TankStatsPage.ROWS) }, 1056, 660, 200, 50)
        }
        setContentView(root)
    }
    override fun onRestart() { super.onRestart(); build(if (page.first < Tankbuch.all(this).size) page.first else 0) }
}

class TankStatsPage(ctx: Context, private val tab: Int) : DialPage(ctx) {
    companion object { val TABS = listOf("Reichweite", "Verbrauch", "Kosten", "Tankbuch"); const val ROWS = 7; private const val RESERVE = Tankbuch.RESERVE }
    override val carbon = true
    var first = 0
    private var d = TankData(emptyList(), null, Tankbuch.SIZE, 0)
    fun show(x: TankData) { d = x; invalidate() }
    fun row(i: Int) = Tankbuch.all(context).asReversed().getOrNull(first + i)
    private val left = Paint.Align.LEFT; private val right = Paint.Align.RIGHT

    private fun head(c: Canvas, s: String, x: Float, y: Float) = dp.text(c, s, x + 20f, y + 32f, 16f, Dc.DIM, left)
    override fun drawBase(c: Canvas) {
        led.background(c, emptyList())
        fun b(x: Float, y: Float, w: Float, h: Float, s: String) { dp.box(c, x, y, w, h); head(c, s, x, y) }
        when (tab) {
            0 -> { b(26f, 78f, 600f, 336f, "IM TANK (GESCHÄTZT)"); b(640f, 78f, 614f, 336f, "SO WEIT KOMMST DU BIS E"); b(26f, 428f, 600f, 270f, "WENN DU JETZT VOLLTANKST"); b(640f, 428f, 614f, 270f, "TANKGRÖSSE")
                dp.para(c, "76 l laut Toyota-Handbuch. Ändern nur, wenn deine Tankungen etwas anderes zeigen.", 660f, 588f, 18f, Dc.SUB, 570f, 2)
                dp.para(c, "Der Rest wird aus den Kilometern und deinem Durchschnitt gerechnet.", 660f, 654f, 18f, Dc.SUB, 570f, 2) }
            1 -> { b(26f, 78f, 800f, 336f, "VERBRAUCH JE FÜLLUNG (l/100 km)"); b(840f, 78f, 414f, 336f, "ZAHLEN"); b(26f, 428f, 800f, 270f, "KILOMETER JE FÜLLUNG"); b(840f, 428f, 414f, 270f, "AUFFÄLLIG?") }
            2 -> { b(26f, 78f, 800f, 336f, "AUSGABEN JE MONAT (THB)"); b(840f, 78f, 414f, 336f, "ZAHLEN"); b(26f, 428f, 800f, 270f, "DIESELPREIS JE TANKUNG (THB/l)"); b(840f, 428f, 414f, 270f, "PREIS") }
            else -> { dp.box(c, 24f, 78f, 1232f, 576f)
                for ((s, x) in listOf("DATUM" to 50f, "LITER" to 300f, "THB/l" to 440f, "THB" to 580f, "KILOMETERSTAND" to 720f, "TANK" to 930f, "l/100 km" to 1060f)) dp.text(c, s, x, 112f, 16f, Dc.DIM, left) }
        }
    }

    private fun kv(c: Canvas, x: Float, w: Float, y: Float, a: String, b: String?, u: String, col: Int = Dc.WHITE) {
        dp.text(c, a, x, y, 20f, Dc.SUB, left)
        if (b == null) { dp.text(c, "–", x + w, y, 22f, Dc.DIM, right); return }
        val q = if (u.isEmpty()) 0f else dp.width(u, 18f) + 8f
        if (u.isNotEmpty()) dp.text(c, u, x + w, y, 18f, ACC, right)
        led.num(c, b, x + w - q, y, 26f, col, right, maxW = w * 0.5f)
    }
    private fun line(c: Canvas, x: Float, w: Float, y: Float) { dp.p.style = Paint.Style.FILL; dp.p.color = 0x24FFFFFF; c.drawRect(x, y, x + w, y + 1f, dp.p) }
    private fun empty(c: Canvas, s: String, x: Float, y: Float) = dp.text(c, s, x, y, 21f, Dc.DIM)

    private val rr = RectF()
    /** Balken; der letzte leuchtet, [mark] = gestrichelte Vergleichslinie. */
    private fun bars(c: Canvas, x: Float, y: Float, w: Float, h: Float, v: List<Pair<String, Float>>, dec: Int, mark: Float? = null) {
        val p = dp.p; val b = y + h - 30f; val top = max(v.maxOf { it.second }, mark ?: 0f).coerceAtLeast(0.01f); val k = (h - 66f) / top; val cw = w / v.size.coerceAtLeast(4); val bw = (cw * 0.58f).coerceAtMost(84f)
        v.forEachIndexed { i, (s, a) ->
            val m = x + cw * (i + 0.5f); val t = b - a * k
            if (a > 0f) {
                p.style = Paint.Style.FILL; p.color = if (i == v.size - 1) ACC else LedPainter.mix(0xFF101214.toInt(), ACC, 0.62f)
                rr.set(m - bw / 2, t, m + bw / 2, b + 8f); c.save(); c.clipRect(m - bw, 0f, m + bw, b); c.drawRoundRect(rr, 7f, 7f, p); c.restore()
                led.num(c, if (dec == 0) th(a) else dp.num(a, dec), m, if (mark == null) t - 10f else maxOf(t, b - mark * k) + 32f, 21f, maxW = bw - 6f)
            }
            dp.text(c, s, m, b + 24f, 16f, Dc.SUB)
        }
        line(c, x, w, b)
        if (mark != null) { p.color = Dc.WHITE; val my = b - mark * k; var q = x; while (q < x + w) { c.drawRect(q, my, minOf(q + 9f, x + w), my + 1.5f, p); q += 16f } }
    }

    override fun drawLive(c: Canvas) = when (tab) { 0 -> range(c); 1 -> cons(c); 2 -> cost(c); else -> book(c) }

    private fun range(c: Canvas) {
        val l = d.left; val a = d.avg; val p = dp.p
        led.num(c, l?.let { "${it.roundToInt()}" } ?: "–", 60f, 208f, 92f, if (l != null && l < RESERVE) Dc.RED_HI else Dc.WHITE, left, glow = true)
        dp.text(c, if (l != null) "von ${d.size} l · einstellen ›" else "Füllstand einstellen ›", if (l != null) 236f else 150f, 206f, 24f, Dc.SUB, left)
        // Tankbalken mit rotem Reservebereich
        val x = 50f; val y = 260f; val w = 552f; val h = 54f
        p.style = Paint.Style.FILL; p.color = 0xFF22252A.toInt(); rr.set(x, y, x + w, y + h); c.drawRoundRect(rr, 10f, 10f, p)
        if (l != null && l > 0f) { c.save(); c.clipRect(x, y, x + w * l / d.size, y + h); p.color = if (l < RESERVE) Dc.RED_HI else ACC; c.drawRoundRect(rr, 10f, 10f, p); c.restore() }
        p.color = Dc.RED_HI; c.drawRect(x, y + h + 6f, x + w * RESERVE / d.size, y + h + 11f, p)
        // E steht nicht bei 0: Darunter liegt die Reserve
        val e = w * RESERVE / d.size
        p.color = 0x66FFFFFF; for (i in 0..3) { val m = x + e + (w - e) * i / 4; c.drawRect(m - 1f, y, m + 1f, y + h, p) }
        listOf("E", "¼", "½", "¾", "F").forEachIndexed { i, s -> dp.text(c, s, x + e + (w - e - 8f) * i / 4, y + h + 38f, 20f, if (i == 0) Dc.RED_HI else Dc.WHITE) }
        dp.text(c, "Rot: Reserve unter E, etwa ${RESERVE.toInt()} l", x, y + h + 78f, 17f, Dc.DIM, left)
        // Reichweiten
        val rx = 660f; val rw = 574f
        fun km(v: Int?) = v?.let { th(it.toFloat()) }
        kv(c, rx, rw, 156f, if (a == null && l != null) "Angenommen ${dp.num(d.rate!!, 1)} l/100 km" else "Wie im Durchschnitt${a?.let { " (${dp.num(it, 1)} l)" } ?: ""}", km(d.range), "km"); line(c, rx, rw, 174f)
        kv(c, rx, rw, 208f, "Sparsam wie bei der besten Füllung", km(d.rangeAt(d.best?.cons, RESERVE)), "km"); line(c, rx, rw, 226f)
        kv(c, rx, rw, 260f, "Durstig wie bei der schlechtesten", km(d.rangeAt(d.worst?.cons, RESERVE)), "km"); line(c, rx, rw, 278f)
        kv(c, rx, rw, 312f, "Reserve danach, nicht einplanen", a?.let { th(minOf(RESERVE, l ?: 0f) / it * 100f) }.takeIf { l != null }, "km"); line(c, rx, rw, 330f)
        val days = d.kmPerDay?.let { k -> d.range?.let { (it / k).roundToInt() } }
        kv(c, rx, rw, 364f, "Reicht bei deinem Alltag noch etwa", days?.toString(), if (days == 1) "Tag" else "Tage")
        // Volltanken
        val need = l?.let { (d.size - it).coerceAtLeast(0f) }; val pr = d.last?.price
        kv(c, 46f, 560f, 506f, "Passt hinein", need?.let { "${it.roundToInt()}" }, "l"); line(c, 46f, 560f, 524f)
        kv(c, 46f, 560f, 558f, "Kostet etwa${pr?.let { " (à ${dp.num(it, 2)})" } ?: ""}", need?.let { n -> pr?.let { th(n * it) } }, "THB"); line(c, 46f, 560f, 576f)
        kv(c, 46f, 560f, 610f, "Seit dem letzten Tanken", d.since?.let { th(it.toFloat()) }, "km"); line(c, 46f, 560f, 628f)
        kv(c, 46f, 560f, 662f, if (d.odo == null) "Kilometerstand eintragen ›" else "Kilometerstand ›", d.odo?.let { th(it.toInt().toFloat()) }, "km")
        led.num(c, "${d.size} l", 824f, 519f, 34f, maxW = 160f)
    }

    private fun cons(c: Canvas) {
        val s = d.segs.takeLast(8)
        if (s.isEmpty()) { empty(c, "Ab der zweiten Volltankung", 426f, 250f); empty(c, "Ab der zweiten Volltankung", 426f, 570f) }
        else {
            bars(c, 46f, 118f, 760f, 286f, s.map { day(it.to.t) to it.cons }, 1, d.avg)
            dp.text(c, "gestrichelt: Durchschnitt", 806f, 110f, 16f, Dc.DIM, right)
            bars(c, 46f, 462f, 760f, 228f, s.map { day(it.to.t) to it.km.toFloat() }, 0)
        }
        val x = 860f; val w = 374f; val l = d.segs.lastOrNull()
        led.num(c, d.avg?.let { dp.num(it, 1) } ?: "–", x, 178f, 60f, align = left, glow = true); dp.text(c, "Ø l/100 km", x + w, 176f, 19f, Dc.SUB, right)
        line(c, x, w, 198f); kv(c, x, w, 232f, "Letzte", l?.let { dp.num(it.cons, 1) }, "l/100")
        line(c, x, w, 250f); kv(c, x, w, 284f, "Beste", d.best?.let { dp.num(it.cons, 1) }, "l/100")
        line(c, x, w, 302f); kv(c, x, w, 336f, "Höchste", d.worst?.let { dp.num(it.cons, 1) }, "l/100")
        line(c, x, w, 354f); kv(c, x, w, 388f, "Ausgewertet", if (d.km > 0) th(d.km.toFloat()) else null, "km")
        val t = d.trend
        val (dot, txt) = when {
            t == null -> Dc.DIM to "Ab der vierten Volltankung vergleiche ich die letzte Füllung mit den früheren."
            t > 15f -> Dc.YELLOW to "Zuletzt ${t.roundToInt()} % mehr als sonst. Wenn du nicht anders gefahren bist: Reifendruck und Luftfilter prüfen."
            t < -10f -> Dc.GREEN to "Zuletzt ${abs(t).roundToInt()} % weniger als sonst."
            else -> Dc.GREEN to "Unauffällig: ${if (t.roundToInt() == 0) "genau wie sonst" else "${abs(t).roundToInt()} % ${if (t > 0) "mehr" else "weniger"} als sonst"}."
        }
        dp.p.style = Paint.Style.FILL; dp.p.color = dot; c.drawCircle(868f, 502f, 9f, dp.p)
        dp.para(c, txt, 890f, 509f, 20f, Dc.WHITE, 344f, 6)
    }

    private fun cost(c: Canvas) {
        val m = d.months(6); val x = 860f; val w = 374f
        if (d.fills.isEmpty()) { empty(c, "Noch keine Tankung eingetragen", 426f, 250f); empty(c, "Noch keine Tankung eingetragen", 426f, 570f) }
        else { bars(c, 46f, 118f, 760f, 286f, m.map { MON[it.month] to it.cost }, 0); prices(c, d.fills.takeLast(10)) }
        val now = m.last(); val prev = m[m.size - 2]; val some = d.fills.isNotEmpty()
        kv(c, x, w, 156f, MONL[now.month], if (some) th(now.cost) else null, "THB"); line(c, x, w, 174f)
        kv(c, x, w, 208f, MONL[prev.month], if (some) th(prev.cost) else null, "THB"); line(c, x, w, 226f)
        kv(c, x, w, 260f, "Jahr ${now.year}", if (some) th(d.yearCost()) else null, "THB"); line(c, x, w, 278f)
        kv(c, x, w, 312f, "Je Kilometer", d.perKm?.let { dp.num(it, 2) }, "THB"); line(c, x, w, 330f)
        kv(c, x, w, 364f, "100 km kosten", d.perKm?.let { th(it * 100) }, "THB")
        val lo = d.fills.minByOrNull { it.price }; val hi = d.fills.maxByOrNull { it.price }
        kv(c, x, w, 506f, "Letzter", d.last?.let { dp.num(it.price, 2) }, "THB"); line(c, x, w, 524f)
        kv(c, x, w, 558f, "Durchschnitt", d.avgPrice?.let { dp.num(it, 2) }, "THB"); line(c, x, w, 576f)
        kv(c, x, w, 610f, "Günstigster" + (lo?.let { " (${day(it.t)})" } ?: ""), lo?.let { dp.num(it.price, 2) }, "THB"); line(c, x, w, 628f)
        kv(c, x, w, 662f, "Teuerster" + (hi?.let { " (${day(it.t)})" } ?: ""), hi?.let { dp.num(it.price, 2) }, "THB")
    }
    private val path = Path()
    private fun prices(c: Canvas, f: List<Fill>) {
        val p = dp.p; val lo = f.minOf { it.price }; val hi = f.maxOf { it.price }; val sp = max(hi - lo, 1f); val cw = 760f / f.size.coerceAtLeast(4)
        fun px(i: Int) = 46f + cw * (i + 0.5f)
        fun py(v: Float) = 630f - (v - lo) / sp * 96f
        path.reset(); f.forEachIndexed { i, q -> if (i == 0) path.moveTo(px(i), py(q.price)) else path.lineTo(px(i), py(q.price)) }
        p.style = Paint.Style.STROKE; p.strokeWidth = 3f; p.strokeJoin = Paint.Join.ROUND; p.color = ACC; c.drawPath(path, p); p.style = Paint.Style.FILL
        f.forEachIndexed { i, q -> p.color = Dc.WHITE; c.drawCircle(px(i), py(q.price), 6f, p); led.num(c, dp.num(q.price, 2), px(i), py(q.price) - 16f, 18f, maxW = cw - 4f); dp.text(c, day(q.t), px(i), 684f, 16f, Dc.SUB) }
    }

    private fun book(c: Canvas) {
        if (d.fills.isEmpty()) { empty(c, "Noch keine Tankung eingetragen", 640f, 360f); return }
        val by = d.segs.associateBy { it.to.t }; val all = d.fills.asReversed()
        for (i in 0 until ROWS) {
            val f = all.getOrNull(first + i) ?: break; val y = 172f + i * 76f
            line(c, 44f, 1192f, y - 47f)
            dp.text(c, day(f.t, "dd.MM.yyyy"), 50f, y, 23f, Dc.WHITE, left); dp.text(c, day(f.t, "HH:mm"), 190f, y, 18f, Dc.DIM, left)
            led.num(c, dp.num(f.liters, 1), 300f, y, 24f, align = left); led.num(c, dp.num(f.price, 2), 440f, y, 24f, align = left); led.num(c, th(f.total), 580f, y, 24f, align = left)
            led.num(c, if (f.odo > 0) th(f.odo.toFloat()) else "–", 720f, y, 24f, align = left); dp.text(c, if (f.full) "voll" else "teilweise", 930f, y, 21f, Dc.SUB, left)
            led.num(c, by[f.t]?.let { dp.num(it.cons, 1) } ?: "–", 1060f, y, 24f, align = left); dp.text(c, "ändern ›", 1240f, y, 17f, ACC, right)
        }
        dp.text(c, "${first + 1} bis ${minOf(first + ROWS, all.size)} von ${all.size}", 640f, 692f, 19f, Dc.SUB)
    }
}

// ---------- Eingabe ----------

class TankEntryActivity : Activity() {
    private lateinit var page: TankEntryPage
    private var sure = ""
    private var del = false
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val all = Tankbuch.all(this); val old = intent.getLongExtra("t", 0L).let { t -> all.firstOrNull { it.t == t } }
        val form = FillForm(all.lastOrNull()?.price, { Km.at(this, it)?.toInt() }, old)
        page = TankEntryPage(this, form, old != null)
        val root = pageRoot(page)
        place(root, whiteHome(), 24, 12, 60, 46); placeBadge(root)
        for (i in 0..3) tapBox(root, 24, 84 + i * 96, 640, 84, TankEntryPage.NAMES[i]) { form.pick(i); say("") }
        listOf("7", "8", "9", "4", "5", "6", "1", "2", "3", ",", "0", "⌫").forEachIndexed { i, k ->
            place(root, plateButton(k) { form.key(k); say("") }.apply { textSize = 40f; if (k != "⌫") typeface = orbitron(true); contentDescription = if (k == "⌫") "Löschen" else k }, 696 + i % 3 * 190, 84 + i / 3 * 123, 178, 111) }
        place(root, plateButton("‹") { form.shift(-86_400_000L); say("") }.apply { textSize = 26f }, 24, 502, 56, 68)
        place(root, plateButton("›") { if (form.time + 86_400_000L <= System.currentTimeMillis() + 3_600_000L) form.shift(86_400_000L); say("") }.apply { textSize = 26f }, 278, 502, 56, 68)
        val tank = FrameLayout(this); place(root, tank, 354, 502, 310, 68)
        fun toggle() { tank.removeAllViews(); tank.addView(segTabs(listOf("Voll", "Teilweise"), if (form.full) 0 else 1) { form.full = it == 0; say(""); toggle() }, FrameLayout.LayoutParams(-1, -1)) }
        toggle()
        place(root, plateButton("Abbrechen") { finish() }.apply { textSize = 24f }, 24, 596, if (old == null) 640 else 312, 100)
        if (old != null) {
            lateinit var b: TextView
            b = plateButton("Löschen") { if (del) { Tankbuch.delete(this, old.t); finish() } else { del = true; b.text = "Wirklich löschen?"; b.background = plate(true); b.postDelayed({ del = false; b.text = "Löschen"; b.background = plate(false) }, 4000) } }.apply { textSize = 24f }
            place(root, b, 352, 596, 312, 100)
        }
        place(root, plateButton("Speichern") { save(form, old) }.apply { textSize = 30f; background = plate(true) }, 696, 596, 558, 100)
        setContentView(root)
    }
    private fun say(s: String) { page.note = s; if (s.isEmpty()) sure = ""; page.invalidate() }
    private fun save(f: FillForm, old: Fill?) {
        val all = Tankbuch.all(this)
        f.error(all)?.let { say(it); return }
        // Unwahrscheinliches nicht verbieten, aber einmal nachfragen
        f.doubt(all, Tankbuch.size(this))?.let { if (sure != it) { say("$it – stimmt das? Dann noch mal Speichern."); sure = it; return } }
        Tankbuch.save(this, f.fill(), old?.t); finish()
    }
}

class TankEntryPage(ctx: Context, private val f: FillForm, private val edit: Boolean) : DialPage(ctx) {
    companion object { val NAMES = listOf("Liter", "Preis je Liter", "Gesamt", "Kilometerstand"); private val UNIT = listOf("l", "THB", "THB", "km") }
    override val carbon = true
    var note = ""
    override fun drawBase(c: Canvas) {
        led.background(c, emptyList())
        for (i in 0..3) dp.box(c, 24f, 84f + i * 96f, 640f, 84f)
        dp.text(c, "Datum", 24f, 492f, 17f, Dc.DIM, Paint.Align.LEFT); dp.text(c, "Tank", 354f, 492f, 17f, Dc.DIM, Paint.Align.LEFT)
        dp.box(c, 86f, 502f, 186f, 68f)
    }
    override fun drawLive(c: Canvas) {
        val l = Paint.Align.LEFT; val r = Paint.Align.RIGHT; val p = dp.p
        dp.text(c, note.ifEmpty { if (edit) "Tankung ändern" else "Tanken eintragen" }, 104f, 44f, if (note.isEmpty()) 25f else 21f, if (note.isEmpty()) Dc.WHITE else Dc.YELLOW, l, maxW = 930f)
        val hint = listOf("", "", "", if (f.kmTyped) "selbst eingetragen" else if (f.s[3].isEmpty()) "vom Tacho ablesen oder leer lassen" else "automatisch, antippen zum Ändern")
        for (i in 0..3) {
            val y = 84f + i * 96f; val on = i == f.sel; val h = if (i < 3 && i == f.auto) "wird ausgerechnet" else hint[i]
            if (on) { p.style = Paint.Style.STROKE; p.strokeWidth = 4f; p.color = ACC; c.drawRoundRect(25f, y + 1, 663f, y + 83f, 12f, 12f, p); p.style = Paint.Style.FILL }
            dp.text(c, NAMES[i], 46f, y + if (h.isEmpty()) 51f else 40f, 23f, Dc.WHITE, l)
            if (h.isNotEmpty()) dp.text(c, h, 46f, y + 66f, 16f, Dc.DIM, l)
            dp.text(c, UNIT[i], 644f, y + 54f, 20f, ACC, r)
            led.num(c, f.s[i].ifEmpty { if (on) "_" else "–" }, 590f, y + 55f, 36f, if (i < 3 && i == f.auto) Dc.SUB else Dc.WHITE, r, maxW = 250f)
        }
        dp.text(c, day(f.time, "dd.MM.yyyy"), 179f, 545f, 24f, Dc.WHITE, maxW = 170f)
    }
}

/** Nur den aktuellen Kilometerstand eintragen; danach zählt das Radio selbst weiter. */
/** Füllstand von der Tankuhr im Auto übernehmen: auf den Balken tippen, mit − und + fein einstellen. */
class LevelActivity : Activity() {
    private lateinit var page: LevelPage
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val d = Tankbuch.data(this); page = LevelPage(this, d.size, (d.left ?: (d.size / 2f)).coerceIn(0f, d.size.toFloat()))
        val root = pageRoot(page); place(root, whiteHome(), 24, 12, 60, 46); placeBadge(root)
        listOf("E", "¼", "½", "¾", "F").forEachIndexed { i, s -> place(root, plateButton(s) { page.gauge(i / 4f) }.apply { textSize = 34f }, 110 + i * 216, 430, 196, 90) }
        place(root, plateButton("−") { page.step(-1f) }.apply { textSize = 40f }, 860, 92, 180, 100)
        place(root, plateButton("+") { page.step(1f) }.apply { textSize = 40f }, 1060, 92, 180, 100)
        place(root, plateButton("Abbrechen") { finish() }.apply { textSize = 24f }, 24, 596, 400, 100)
        if (Tankbuch.level(this) != null) place(root, plateButton("Vergessen") { Tankbuch.setLevel(this, null); finish() }.apply { textSize = 24f }, 440, 596, 240, 100)
        place(root, plateButton("Speichern") {
            val km = Km.now(this)
            if (km == null) { page.note = "Bitte zuerst den Kilometerstand eintragen"; page.invalidate() }
            else { Tankbuch.setLevel(this, Level(System.currentTimeMillis(), page.l, km.toInt())); finish() }
        }.apply { textSize = 30f; background = plate(true) }, 696, 596, 558, 100)
        setContentView(root)
    }
}
@android.annotation.SuppressLint("ClickableViewAccessibility")
class LevelPage(ctx: Context, private val size: Int, l0: Float) : DialPage(ctx) {
    override val carbon = true
    var l = l0; private set
    var note = ""
    private val x = 110f; private val w = 1060f; private val y = 250f; private val h = 90f; private val r = Tankbuch.RESERVE
    private val rr = RectF()
    fun step(d: Float) { l = (l.roundToInt() + d).coerceIn(0f, size.toFloat()); invalidate() }
    fun gauge(q: Float) { l = r + (size - r) * q; invalidate() }
    override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
        val px = e.x * 1280f / width; val py = e.y * 720f / height
        if (e.actionMasked == android.view.MotionEvent.ACTION_UP || py !in y - 30f..y + h + 30f) return e.actionMasked != android.view.MotionEvent.ACTION_DOWN
        l = (size * (px - x) / w).coerceIn(0f, size.toFloat()); invalidate(); return true
    }
    override fun drawBase(c: Canvas) {
        led.background(c, emptyList())
        dp.text(c, "Stell den Balken so ein, wie die Tankuhr im Auto steht. Ab da rechnet das Radio mit den gefahrenen Kilometern weiter.", 110f, 560f, 18f, Dc.SUB, Paint.Align.LEFT, maxW = 1060f)
    }
    override fun drawLive(c: Canvas) {
        val p = dp.p; val k = w / size
        dp.text(c, note.ifEmpty { "Füllstand einstellen" }, 104f, 44f, if (note.isEmpty()) 25f else 21f, if (note.isEmpty()) Dc.WHITE else Dc.YELLOW, Paint.Align.LEFT)
        led.num(c, "${l.roundToInt()}", 110f, 180f, 84f, if (l < r) Dc.RED_HI else Dc.WHITE, Paint.Align.LEFT, glow = true); dp.text(c, "von $size l", 290f, 178f, 26f, Dc.SUB, Paint.Align.LEFT)
        p.style = Paint.Style.FILL; p.color = 0xFF22252A.toInt(); rr.set(x, y, x + w, y + h); c.drawRoundRect(rr, 12f, 12f, p)
        if (l > 0f) { c.save(); c.clipRect(x, y, x + l * k, y + h); p.color = if (l < r) Dc.RED_HI else ACC; c.drawRoundRect(rr, 12f, 12f, p); c.restore() }
        p.color = Dc.RED_HI; c.drawRect(x, y + h + 7f, x + r * k, y + h + 13f, p)
        for (i in 0..4) { val m = x + (r + (size - r) * i / 4) * k; p.color = 0x88FFFFFF.toInt(); if (i < 4) c.drawRect(m - 1.5f, y, m + 1.5f, y + h, p); dp.text(c, listOf("E", "¼", "½", "¾", "F")[i], m - if (i == 4) 8f else 0f, y + h + 46f, 26f, if (i == 0) Dc.RED_HI else Dc.WHITE) }
    }
}

class KmActivity : Activity() {
    private var s = ""
    private lateinit var page: KmPage
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        page = KmPage(this, Km.now(this)?.toInt())
        val root = pageRoot(page); place(root, whiteHome(), 24, 12, 60, 46); placeBadge(root)
        listOf("7", "8", "9", "4", "5", "6", "1", "2", "3", "", "0", "⌫").forEachIndexed { i, k -> if (k.isNotEmpty())
            place(root, plateButton(k) { s = if (k == "⌫") s.dropLast(1) else if (s.length < 6) (s + k).trimStart('0') else s; page.s = s; page.note = ""; page.invalidate() }.apply { textSize = 40f; if (k != "⌫") typeface = orbitron(true) }, 696 + i % 3 * 190, 84 + i / 3 * 123, 178, 111) }
        place(root, plateButton("Abbrechen") { finish() }.apply { textSize = 24f }, 24, 596, 640, 100)
        place(root, plateButton("Speichern") {
            val v = s.toIntOrNull() ?: 0; val last = Tankbuch.all(this).lastOrNull { it.odo > 0 }?.odo ?: 0
            if (v <= 0) { page.note = "Kilometerstand fehlt"; page.invalidate() } else if (v < last) { page.note = "Beim letzten Tanken waren es schon $last"; page.invalidate() }
            else { Km.set(this, v, System.currentTimeMillis()); finish() }
        }.apply { textSize = 30f; background = plate(true) }, 696, 596, 558, 100)
        setContentView(root)
    }
}
class KmPage(ctx: Context, private val now: Int?) : DialPage(ctx) {
    override val carbon = true
    var s = ""; var note = ""
    override fun drawBase(c: Canvas) {
        led.background(c, emptyList()); led.box(c, 24f, 86f, 640f, 150f)
        dp.para(c, "Den Stand vom Tacho deines Autos ablesen. Danach zählt das Radio selbst weiter und trägt ihn beim Tanken automatisch ein.", 30f, 300f, 21f, Dc.SUB, 620f, 4)
        if (now != null) dp.text(c, "Bisher gezählt: ${th(now.toFloat())} km", 30f, 470f, 21f, Dc.WHITE, Paint.Align.LEFT)
    }
    override fun drawLive(c: Canvas) {
        dp.text(c, note.ifEmpty { "Kilometerstand eintragen" }, 104f, 44f, if (note.isEmpty()) 25f else 21f, if (note.isEmpty()) Dc.WHITE else Dc.YELLOW, Paint.Align.LEFT)
        led.num(c, s.toIntOrNull()?.let { th(it.toFloat()) } ?: "_", 560f, 184f, 64f, align = Paint.Align.RIGHT, maxW = 500f, glow = true); dp.text(c, "km", 640f, 182f, 26f, ACC, Paint.Align.RIGHT)
    }
}
