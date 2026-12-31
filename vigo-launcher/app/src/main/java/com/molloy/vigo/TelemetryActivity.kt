package com.molloy.vigo

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import kotlin.math.abs

/** Motor-Telemetrie im LED-Stil wie der Tacho. Farbgrenzen sind bis auf die Einspritzkorrektur Platzhalter. */
class TelemetryActivity : Activity() {
    private lateinit var page: TelemetryPage
    private val h = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        page = TelemetryPage(this)
        val root = pageRoot(page)
        place(root, whiteHome(), 24, 12, 60, 46)
        placeTabs(root, 1) { if (it == 2) startActivity(android.content.Intent(this, TankActivity::class.java)); finish(); overridePendingTransition(0, 0) }
        placeBadge(root)
        page.taps { d, key, title -> dialTap(root, d, title) { openDetail(key) } }
        val faults = android.view.View(this).apply {
            background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x80FFFFFF.toInt()), null,
                android.graphics.drawable.GradientDrawable().apply { cornerRadius = dpf(12f); setColor(android.graphics.Color.WHITE) })
            contentDescription = "Fehlercodes"; isClickable = true
            setOnClickListener { postDelayed({ if (!isFinishing) startActivity(android.content.Intent(this@TelemetryActivity, FaultActivity::class.java)) }, 120) }
        }
        place(root, faults, 728, 460, 258, 170)
        tapBox(root, 800, 12, 256, 46, "OBD-Adapter") { startActivity(android.content.Intent(this, ObdActivity::class.java)) }
        setContentView(root)
    }
    override fun onResume() { super.onResume(); h.post(tick) }
    override fun onPause() { super.onPause(); h.removeCallbacks(tick) }
    private val tick = object : Runnable {
        override fun run() { page.refresh(); h.postDelayed(this, 1000) }
    }
}

class TelemetryPage(ctx: Context) : DialPage(ctx) {
    // 17 Zeiger: weniger Bilder pro Sekunde, damit das Radio Luft hat
    override val frameMs = 80L
    override val carbon = true
    private class G(val key: String, val title: String, val unit: String, val dec: Int, val d: Dial)
    private val gr = Dc.GREEN; private val ye = Dc.YELLOW; private val rd = Dc.RED

    private fun big(i: Int, key: String, title: String? = null, div: Float = 1f): G { val g = Gauges.of(key)
        return G(key, title ?: g.title, g.unit, g.dec, ledDial(136f + i * 252f, 160f, 98f, g, 0.14f, 0.745f, 0.53f, 40, div = div)) }
    private fun small(i: Int, key: String, title: String, sub: Int): G { val g = Gauges.of(key)
        return G(key, title, g.unit, g.dec, ledDial(103f + i * 153.4f, 354f, 66f, g, 0.18f, 0.74f, 0.52f, 30, step = g.max / 2, sub = sub)) }

    private val gTop = listOf(big(0, "boost"), big(1, "cool"), big(2, "atf"), big(3, "rail", "RAILDRUCK × 100", 100f), big(4, "bat"))
    private val gMid = listOf(small(0, "load", "Motorlast", 5), small(1, "inj", "Einspritzmenge", 4), small(2, "maf", "Luftmasse", 7), small(3, "iat", "Ansaugluft", 5),
        small(4, "pedal", "Gaspedal", 5), small(5, "egr", "AGR-Ventil", 5), small(6, "vnt", "Turbosteuerung", 5), small(7, "alt", "Lichtmaschine", 5))
    /** Einspritzkorrektur: üblich ±3,0, zulässig ±4,9 mm³ (Werkstatthandbuch 1KD-FTV). */
    private val zyl = (1..4).map { n -> G("zyl$n", "$n", "", 1, ledDial(148f + (n - 1) * 168f, 558f, 62f, Gauges.of("zyl$n"), 0.19f, 0.73f, 0.54f, 31, step = 6f, sub = 6, labels = listOf("−6", "0", "+6"))) }

    fun taps(f: (Dial, String, String) -> Unit) { for (g in gTop + gMid + zyl) f(g.d, g.key, Gauges.of(g.key).title) }

    fun refresh() { for (g in gTop + gMid + zyl) { val x = Obd.get(g.key); value(g.key, x); Alarms.check(context, Gauges.of(g.key), x, Obd.live) }; value("railSoll", Obd.get("railSoll")); value("rpm", Obd.get("rpm")) }

    override fun drawBase(c: Canvas) {
        val left = Paint.Align.LEFT
        led.background(c, gTop.map { it.d }, 0x30)
        var x = 540f
        for ((s, k) in listOf("normal" to gr, "beobachten" to ye, "schlecht" to rd)) {
            dp.p.style = Paint.Style.FILL; dp.p.color = k; c.drawCircle(x, 37f, 7f, dp.p)
            dp.text(c, s, x + 14f, 43f, 18f, 0xFFDDDDDD.toInt(), left); x += dp.width(s, 18f) + 40f
        }
        dp.text(c, Obd.label, 1052f, 43f, 18f, if (Obd.live) Dc.SUB else Dc.YELLOW, Paint.Align.RIGHT)
        for (g in gTop) { led.face(c, g.d); if (g.key != "rail") dp.text(c, g.title, g.d.x, 278f, 16f, Dc.WHITE) }
        for (g in gMid) { led.face(c, g.d); dp.text(c, g.title, g.d.x, 443f, 17f, Dc.WHITE) }
        led.box(c, 26f, 460f, 690f, 170f); dp.text(c, "EINSPRITZKORREKTUR JE ZYLINDER (mm³)", 46f, 484f, 15f, Dc.DIM, left)
        for (g in zyl) { led.face(c, g.d); dp.text(c, "ZYL", g.d.x - 82f, 550f, 13f, Dc.DIM); led.num(c, g.title, g.d.x - 82f, 577f, 24f) }
        led.box(c, 728f, 460f, 258f, 170f); dp.text(c, "FEHLERCODES", 748f, 484f, 15f, Dc.DIM, left)
        dp.text(c, codesText().first, 748f, 536f, 30f, Dc.WHITE, left, maxW = 220f)
        dp.text(c, codesText().second, 748f, 574f, 17f, 0xFFDDDDDD.toInt(), left)
        dp.text(c, "Menü öffnen ›", 748f, 610f, 18f, Dc.WHITE, left)
        led.box(c, 998f, 460f, 256f, 170f)
        listOf("Drehzahl", "Motor läuft seit", "Klimaanlage", "Luftdruck außen").forEachIndexed { i, s ->
            val y = 494f + i * 39f
            dp.text(c, s, 1016f, y, 16f, Dc.DIM, left)
            if (i == 2) dp.text(c, if (Obd.live) "–" else "an", 1238f, y, 18f, Dc.WHITE, Paint.Align.RIGHT)
            if (i < 3) { dp.p.color = 0x24FFFFFF; c.drawRect(1016f, y + 13f, 1238f, y + 14f, dp.p) }
        }
    }

    private fun live(c: Canvas, g: G, size: Float, vy: Float, us: Float) {
        val v = v(g.key); val d = g.d
        val col = when (d.colorOf(v)) { ye -> ye; rd -> Dc.RED_HI; else -> Dc.WHITE }
        led.live(c, d, v)
        var s = dp.num(v, g.dec); if (g.unit.isEmpty() && v > 0) s = "+$s"
        led.num(c, s, d.x - 1f, d.y + d.f * vy, d.f * size, col, maxW = d.f * d.ri * 1.78f)
        if (g.unit.isNotEmpty()) dp.text(c, g.unit, d.x, d.y + d.f * (vy + 0.22f), d.f * us, Dc.SUB)
    }

    override fun drawLive(c: Canvas) {
        // Sollwert Raildruck als blaue Marke am Rand
        val rail = gTop[3].d
        if (!v("railSoll").isNaN()) { c.save(); c.translate(rail.x, rail.y); c.rotate(rail.angle(v("railSoll")))
        dp.p.style = Paint.Style.FILL; dp.p.color = 0xFF1466FF.toInt()
        c.drawPath(mark.apply { reset(); moveTo(rail.f * 0.84f, 0f); lineTo(rail.f * 0.99f, -rail.f * 0.06f); lineTo(rail.f * 0.99f, rail.f * 0.06f); close() }, dp.p)
        c.restore() }
        for (g in gTop) live(c, g, 0.31f, 0.07f, 0.15f)
        dp.text(c, "RAILDRUCK × 100 · SOLL ${dp.num(v("railSoll"), 0)}", rail.x, 278f, 16f, Dc.WHITE)
        for (g in gMid) live(c, g, 0.30f, 0.07f, 0.2f)
        for (g in zyl) live(c, g, 0.30f, 0.11f, 0f)
        dp.text(c, "${dp.tens(v("rpm"))} U/min", 1238f, 494f, 18f, Dc.WHITE, Paint.Align.RIGHT)
        dp.text(c, Obd.runtime(), 1238f, 533f, 18f, Dc.WHITE, Paint.Align.RIGHT); dp.text(c, Obd.pressure(), 1238f, 611f, 18f, Dc.WHITE, Paint.Align.RIGHT)
        firstWarning(context, dp, order) { v(it) }?.let {
            dp.box(c, 26f, 642f, 1228f, 56f, 0xFFD8141C.toInt(), 0xFF96090F.toInt(), Dc.WHITE)
            dp.text(c, "!", 56f, 683f, 36f, Dc.WHITE, bold = true)
            dp.text(c, if (Obd.live) it else "Beispiel: $it", 84f, 678f, 23f, Dc.WHITE, Paint.Align.LEFT, maxW = 1150f)
        }
    }
    private val mark = android.graphics.Path()
    private val order = (zyl + gTop + gMid).map { it.key }
}

/** Kasten „Fehlercodes“: Hauptzeile und Zusatz. */
fun codesText(): Pair<String, String> = if (!Obd.live) "nicht gelesen" to "erst mit OBD-Adapter" else if (!Obd.codesRead) "nicht gelesen" to "Auto antwortet nicht"
    else if (Obd.stored.isEmpty()) "keine" to if (Obd.pending.isEmpty()) "Speicher ist leer" else "${Obd.pending.size} vorläufig" else Obd.stored.first() to if (Obd.stored.size > 1) "und ${Obd.stored.size - 1} weitere" else "gespeichert"

/** Die erste Warnung im Klartext; Grenze und „Bild“ sind auf der Detailseite einstellbar. */
fun firstWarning(ctx: Context, dp: DialPainter, keys: List<String>, v: (String) -> Float): String? {
    for (key in keys) {
        val d = Gauges.of(key); val x = v(key); val a = d.alarm ?: continue
        if (!Alarms.image(ctx, d) || !Alarms.active(ctx, d, x)) continue
        val lim = dp.num(Alarms.limit(ctx, d), d.dec)
        return if (a.abs) "Zylinder ${key.removePrefix("zyl")}: Korrektur ${if (x > 0) "+" else "−"}${dp.num(abs(x), 1)} mm³ außerhalb ±$lim – Einspritzdüse prüfen lassen"
            else "${d.title}: ${dp.num(x, d.dec)} ${d.unit} – Warnung ${if (a.below) "unter" else "über"} $lim ${d.unit}"
    }
    return null
}
