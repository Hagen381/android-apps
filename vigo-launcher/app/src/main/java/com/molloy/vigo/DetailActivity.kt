package com.molloy.vigo

import android.app.Activity
import android.content.Context
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import kotlin.math.abs

/** Detailseite eines Manometers: Verlauf, Kennzahlen, Erklärung, Warnung, passende Werte. */
class DetailActivity : Activity() {
    private lateinit var page: DetailPage
    private lateinit var ui: DetailUi
    private val h = Handler(Looper.getMainLooper())
    private var i = 0
    private lateinit var prevB: TextView
    private lateinit var nextB: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val list = Gauges.pages
        val key = savedInstanceState?.getString("key") ?: intent.getStringExtra("key")
        i = list.indexOfFirst { it.key == key }.coerceAtLeast(0)
        page = DetailPage(this, list[i])
        ui = DetailUi(this, page) { finish() }
        prevB = plateButton("") { go(-1) }.apply { textSize = 16f }
        nextB = plateButton("") { go(1) }.apply { textSize = 16f }
        place(ui.root, prevB, 742, 12, 150, 46); place(ui.root, nextB, 904, 12, 150, 46)
        setContentView(ui.root); names()
    }
    private fun at(k: Int) = Gauges.pages.let { it[(k + it.size) % it.size] }
    private fun names() { prevB.text = "‹ ${nice(at(i - 1).title)}"; nextB.text = "${nice(at(i + 1).title)} ›" }
    private fun nice(s: String) = s.split('-').joinToString("-") { if (it == "AGR") it else it.take(1) + it.drop(1).lowercase(java.util.Locale.GERMANY) }
    private fun go(d: Int) { i = (i + d + Gauges.pages.size) % Gauges.pages.size; page.show(Gauges.pages[i]); ui.sync(); names() }
    override fun onSaveInstanceState(o: Bundle) { super.onSaveInstanceState(o); o.putString("key", page.def.key) }
    override fun onResume() { super.onResume(); h.post(tick) }
    override fun onPause() { super.onPause(); h.removeCallbacks(tick) }
    private val tick = object : Runnable { override fun run() { page.refresh(); h.postDelayed(this, 1000) } }
}

fun Activity.openDetail(key: String) = startActivity(android.content.Intent(this, DetailActivity::class.java).putExtra("key", key))

/** Unsichtbare Tippfläche über einem Manometer; leuchtet beim Antippen in Kreisform auf. */
fun Activity.dialTap(root: FrameLayout, d: Dial, title: String, onClick: () -> Unit) {
    val v = View(this).apply {
        background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x80FFFFFF.toInt()), null,
            GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.WHITE) })
        contentDescription = title; isClickable = true
        // kurz warten, damit das Aufleuchten zu sehen ist
        setOnClickListener { postDelayed({ if (!isFinishing) onClick() }, 120) }
    }
    place(root, v, (d.x - d.r).toInt(), (d.y - d.r).toInt(), (2 * d.r).toInt(), (2 * d.r).toInt())
}

/** Knöpfe der Detailseite – gemeinsam für Motorwerte und Tempo. */
class DetailUi(private val a: Activity, private val page: DetailPage, onBack: () -> Unit) {
    val root = a.pageRoot(page)
    private val spans = listOf("5 min" to 300, "30 min" to 1800, "Fahrt" to 0).map { (s, n) -> a.plateButton(s) { page.span = n; page.refresh(); sync() } to n }
    private val minus = a.plateButton("−") { Alarms.change(a, page.def, -1); page.invalidate() }.apply { textSize = 26f }
    private val plus = a.plateButton("+") { Alarms.change(a, page.def, 1); page.invalidate() }.apply { textSize = 26f }
    // Beim Einschalten einmal piepen, damit man den Ton kennt
    private val sound = a.plateButton("") { Alarms.toggleSound(a, page.def); if (Alarms.sound(a, page.def)) Alarms.beep(); sync() }
    private val image = a.plateButton("") { Alarms.toggleImage(a, page.def); sync() }

    init {
        a.place(root, a.whiteHome(), 24, 12, 60, 46)
        a.placeBadge(root)
        a.place(root, a.plateButton("‹ Zurück") { onBack() }, 96, 12, 120, 46)
        spans.forEachIndexed { i, (b, _) -> a.place(root, b, 880 + i * 120, 86, 112, 42) }
        a.place(root, minus, 694, 536, 66, 62); a.place(root, plus, 880, 536, 66, 62)
        a.place(root, sound, 694, 618, 122, 60); a.place(root, image, 824, 618, 122, 60)
        sync()
    }
    fun sync() {
        for ((b, n) in spans) b.background = a.plate(n == page.span)
        val has = page.def.alarm != null
        for (b in listOf(minus, plus, sound, image)) b.visibility = if (has) View.VISIBLE else View.GONE
        if (has) {
            val s = Alarms.sound(a, page.def); val i = Alarms.image(a, page.def)
            sound.text = if (s) "Ton an" else "Ton aus"; sound.background = a.plate(s)
            image.text = if (i) "Bild an" else "Bild aus"; image.background = a.plate(i)
        }
        page.invalidate()
    }
}

class DetailPage(ctx: Context, start: GaugeDef) : DialPage(ctx) {
    var def = start; private set
    private var dial = big()
    /** Zeitraum in Sekunden, 0 = ganze Fahrt */
    var span = 1800
    /** Nur Tempo: Zusatzwerte vom Tacho (Bezeichnung, Wert). */
    var extra: List<Pair<String, String>> = emptyList()
    private val isSpeed get() = def.key == "speed"
    private val isGps get() = def.key in Gauges.gps
    private val log get() = when (def.key) { "slope" -> SpeedLog.slope; "height" -> SpeedLog.height; else -> SpeedLog.now }
    private val real get() = isGps || Obd.live
    override val carbon = true
    private val art = SlopeArt()
    private val n = 141
    private var pts = FloatArray(0)
    private var secs = 1800
    private val path = Path()
    override val frameMs = 60L

    private fun big() = ledDial(236f, 300f, 216f, def, if (def.key == "speed") 0.115f else if (def.key == "rpm") 0.18f else 0.125f, 0.74f, leds = 56).apply { if (def.key == "rpm") ledZones = LedPainter.RPM }
    private fun now() = android.os.SystemClock.elapsedRealtime()

    fun show(d: GaugeDef) { def = d; dial = big(); redrawBase(); refresh() }
    fun refresh() {
        if (isGps) { secs = if (span == 0) log.seconds(now()) else span; pts = log.series(secs, n, now()) }
        else { secs = if (span == 0) Obd.seconds else span; pts = Obd.series(def.key, secs, n); value(def.key, Obd.get(def.key)); for (k in def.related) value(k, Obd.get(k)) }
        invalidate()
    }
    private fun show(v: Float, d: GaugeDef = def): String { val s = dp.num(v * d.mul, d.dec); return if (d.key.startsWith("zyl") && v > 0 && s.any { it in '1'..'9' }) "+$s" else s }
    private fun time(s: Long) = if (s < 60) "$s s" else if (s < 3600) "${s / 60} min" else "${s / 3600}:${"%02d".format(s / 60 % 60)} h"

    private val gx = 536f; private val gw = 698f; private val gb = 336f; private val gh = 190f
    private fun yOf(v: Float) = gb - def.f(v) * gh

    override fun drawBase(c: Canvas) {
        val left = Paint.Align.LEFT; val p = dp.p
        led.background(c, listOf(dial))
        led.num(c, def.title, 236f, 45f, 24f, Dc.WHITE, left, maxW = 350f)
        if (!real) dp.text(c, "nur Beispielwerte", 612f, 44f, 18f, Dc.YELLOW)
        led.face(c, dial)
        dp.box(c, 468f, 78f, 786f, 296f); dp.text(c, "VERLAUF", 488f, 113f, 16f, Dc.DIM, left)
        p.style = Paint.Style.FILL
        for (z in def.zones) { val a = yOf(z.to); val b = yOf(z.from); if (b > a) { p.color = if (!Theme.mono) z.color and 0x00FFFFFF or 0x33000000 else if (z.color == Dc.GREEN) 0x10FFFFFF else z.color and 0x00FFFFFF or 0x4D000000; c.drawRect(gx, a, gx + gw, b, p) } }
        val k = def.marks?.ticks(1) ?: ((def.max - def.min) / def.step).toInt()
        val skip = if (k > 6) 2 else 1
        for (i in 0..k step skip) { val v = def.marks?.at(i / k.toFloat()) ?: (def.min + i * def.step); val y = yOf(v)
            p.style = Paint.Style.FILL; p.color = 0x24FFFFFF; c.drawRect(gx, y, gx + gw, y + 1f, p)
            dp.text(c, dp.num(v * def.mul, def.labelDec), gx - 10f, y + 5f, 14f, Dc.DIM, Paint.Align.RIGHT) }
        dp.box(c, 468f, 386f, 786f, 92f)
        p.style = Paint.Style.FILL; p.color = 0x40FFFFFF
        for (i in 1..4) { val x = 474f + 774f / 5 * i; c.drawRect(x, 408f, x + 1f, 456f, p) }
        dp.box(c, 26f, 530f, 640f, 168f)
        dp.box(c, 678f, 490f, 284f, 208f); dp.text(c, def.alarm.let { if (it == null) "WARNUNG" else if (it.below) "WARNUNG UNTER" else if (it.abs) "WARNUNG ÜBER ±" else "WARNUNG ÜBER" }, 698f, 520f, 16f, Dc.DIM, left)
        if (def.alarm == null) dp.para(c, "Für diesen Wert gibt es keine sinnvolle feste Grenze.", 698f, 560f, 18f, 0xFFDDDDDD.toInt(), 244f, 4)
        dp.box(c, 974f, 490f, 280f, 208f); dp.text(c, if (isSpeed) "MESSUNG" else if (isGps) "GPS" else "PASST DAZU", 994f, 520f, 16f, Dc.DIM, left)
        if (!isSpeed) dp.para(c, def.info, 46f, 598f, 18f, 0xFFDDDDDD.toInt(), if (def.key == "slope") 340f else 600f, 4)
    }

    override fun drawLive(c: Canvas) {
        val left = Paint.Align.LEFT; val right = Paint.Align.RIGHT
        val cur = v(def.key); val zone = Gauges.colorOf(def.key, dial, cur)
        val col = when (zone) { Dc.YELLOW -> Dc.YELLOW; Dc.RED -> Dc.RED_HI; else -> Dc.WHITE }
        led.live(c, dial, cur)
        led.num(c, show(cur), dial.x - 3f, dial.y + 18f, 54f, col, maxW = 164f, glow = true)
        dp.text(c, def.unit, dial.x, dial.y + 50f, 19f, Dc.SUB)
        if (def.key == "slope") art.draw(c, 410f, 544f, 240f, 140f, cur, 190f)
        chart(c)
        val kv = if (isSpeed) speedNumbers() else numbers()
        kv.forEachIndexed { i, (a, b) -> val m = 474f + 774f / 5 * (i + 0.5f)
            dp.text(c, a, m, 420f, 14f, Dc.DIM); dp.text(c, b, m, 455f, 24f, Dc.WHITE, maxW = 146f) }
        // Zustand
        if (isSpeed) {
            dp.text(c, "0 – 100 km/h", 46f, 568f, 21f, Dc.WHITE, left)
            val l = SpeedLog.now
            dp.text(c, "Letzte Messung", 46f, 604f, 18f, Dc.DIM, left); dp.text(c, sec(l.last100), 300f, 604f, 21f, Dc.WHITE, right)
            dp.text(c, "Beste dieser Fahrt", 46f, 636f, 18f, Dc.DIM, left); dp.text(c, sec(l.best100), 300f, 636f, 21f, Dc.WHITE, right)
            dp.para(c, "Startet von selbst aus dem Stand. Gemessen wird etwa einmal pro Sekunde, daher auf rund 1 s genau.", 336f, 580f, 16f, Dc.SUB, 310f, 4)
            dp.text(c, "Zählt immer mit, solange das Radio an ist.", 46f, 680f, 16f, Dc.SUB, left)
        } else {
            val (s, k) = if (cur.isNaN()) "Kein Wert vom Auto" to Dc.DIM else if (isGps) (if (def.key == "height") "Über dem Meer" else if (cur > 1f) "Bergauf" else if (cur < -1f) "Bergab" else "Eben") to Dc.DIM else when (zone) { Dc.GREEN -> "Normal" to Dc.GREEN; Dc.YELLOW -> "Beobachten" to Dc.YELLOW; Dc.RED -> "Schlecht" to Dc.RED
                else -> (if (def.zones.isEmpty()) "Ohne feste Grenze" else if (def.key == "cool" || def.key == "atf") "Noch nicht warm" else "Normal") to Dc.DIM }
            dp.p.style = Paint.Style.FILL; dp.p.color = k; c.drawCircle(54f, 558f, 8f, dp.p); dp.text(c, s, 72f, 565f, 21f, Dc.WHITE, left)
        }
        def.alarm?.let { dp.text(c, "${dp.num(Alarms.limit(context, def) * def.mul, def.dec)}${if (def.unit.length <= 4) " " + def.unit else ""}", 820f, 576f, 26f, if (Alarms.active(context, def, cur)) Dc.RED_HI else Dc.WHITE, maxW = 112f) }
        val rel = if (isGps) extra else def.related.map { k -> if (k == "railSoll") "Raildruck Soll" to "${dp.num(v(k), 0)} bar" else Gauges.of(k).let { nice(it.title) to "${show(v(k), it)} ${it.unit}" } }
        rel.forEachIndexed { i, (a, b) -> val y = if (rel.size > 4) 548f + i * 32f else 556f + i * 34f; dp.text(c, a, 994f, y, 17f, Dc.DIM, left); dp.text(c, b, 1236f, y, 18f, Dc.WHITE, right, maxW = 118f) }
    }
    private fun nice(s: String) = if (s.startsWith("AGR")) "AGR-Ventil" else s.take(1) + s.drop(1).lowercase(java.util.Locale.GERMANY)
    private fun sec(v: Float) = if (v == 0f) "–" else "ca. ${dp.num(v, 0)} s"

    private fun chart(c: Canvas) {
        val p = dp.p; path.reset(); var open = false; var any = false
        pts.forEachIndexed { i, v -> val x = gx + gw * i / (n - 1)
            if (v.isNaN()) open = false else { if (open) path.lineTo(x, yOf(v)) else path.moveTo(x, yOf(v)); open = true; any = true } }
        p.style = Paint.Style.STROKE; p.strokeWidth = 3f; p.strokeJoin = Paint.Join.ROUND; p.color = ACC; c.drawPath(path, p)
        p.style = Paint.Style.FILL
        pts.lastOrNull()?.takeIf { !it.isNaN() }?.let { p.color = Dc.WHITE; c.drawCircle(gx + gw, yOf(it), 6f, p) }
        if (!any) dp.text(c, "Noch keine Messung", gx + gw / 2, gb - gh / 2, 22f, Dc.DIM)
        dp.text(c, "vor ${time(secs.toLong())}", gx, 360f, 14f, Dc.DIM, Paint.Align.LEFT); dp.text(c, "jetzt", gx + gw, 360f, 14f, Dc.DIM, Paint.Align.RIGHT)
    }

    private fun numbers(): List<Pair<String, String>> {
        val pts = this.pts.filter { !it.isNaN() }
        if (isGps) return listOf("KLEINSTER", "GRÖSSTER", "DURCHSCHNITT").zip(if (pts.isEmpty()) listOf("–", "–", "–") else listOf(show(pts.min()), show(pts.max()), show(pts.average().toFloat())))
        if (pts.size < 2) return listOf("KLEINSTER", "GRÖSSTER", "DURCHSCHNITT", "GELB ODER ROT", "JE MINUTE").map { it to "–" }
        val raw = this.pts
        val out = pts.count { val z = dial.colorOf(it); z == Dc.YELLOW || z == Dc.RED }
        val back = (60f / secs * (n - 1)).toInt().coerceIn(1, n - 1)
        val ch = (raw[n - 1] - raw[n - 1 - back]) * def.mul * 60f / (back.toFloat() * secs / (n - 1))
        val cs = dp.num(ch, def.dec).let { if (it[0] != '−' && it.any { x -> x in '1'..'9' }) "+$it" else it }
        return listOf("KLEINSTER" to show(pts.min()), "GRÖSSTER" to show(pts.max()), "DURCHSCHNITT" to show(pts.average().toFloat()),
            "GELB ODER ROT" to if (def.zones.isEmpty()) "–" else time(out.toLong() * secs / n), "JE MINUTE" to cs)
    }
    private fun speedNumbers(): List<Pair<String, String>> { val l = SpeedLog.now
        return listOf("HÖCHSTTEMPO" to "${dp.num(l.top, 0)} km/h", "Ø IN FAHRT" to "${dp.num(l.average, 0)} km/h", "STRECKE" to "${dp.num((l.meters / 1000).toFloat(), 1)} km",
            "FAHRZEIT" to time(l.driveMs / 1000), "STANDZEIT" to time(l.standMs / 1000)) }
}
