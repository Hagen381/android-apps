package com.molloy.vigo

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import kotlin.math.abs

/** Motor-Telemetrie im analogen Sport-Stil. Farbgrenzen sind bis auf die Einspritzkorrektur Platzhalter. */
class TelemetryActivity : Activity() {
    private lateinit var page: TelemetryPage
    private val h = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        page = TelemetryPage(this)
        val root = pageRoot(page)
        place(root, whiteHome(), 24, 12, 60, 46)
        place(root, plateButton("‹ Tacho") { finish() }, 1132, 12, 124, 46)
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
    private class G(val key: String, val title: String, val unit: String, val dec: Int, val d: Dial)
    private val gr = Dc.GREEN; private val ye = Dc.YELLOW; private val rd = Dc.RED

    private fun big(i: Int, min: Float, max: Float, step: Float, sub: Int, z: List<Zone>, div: Float = 1f, dec: Int = 0) =
        Dial(136f + i * 252f, 172f, 106f, min, max, step, sub, z, div = div, dec = dec, fs = 0.145f, rt = 0.69f, bezel = 0.06f)
    private fun small(i: Int, max: Float, sub: Int, z: List<Zone> = emptyList()) =
        Dial(103f + i * 153.4f, 356f, 68f, 0f, max, max / 2, sub, z, fs = 0.18f, rt = 0.64f, bezel = 0.075f)

    private val gTop = listOf(
        G("boost", "LADEDRUCK", "bar", 2, big(0, 0f, 1.6f, 0.4f, 4, listOf(Zone(0f, 1.2f, gr), Zone(1.2f, 1.4f, ye), Zone(1.4f, 9f, rd)), dec = 1)),
        G("cool", "KÜHLMITTEL", "°C", 0, big(1, 40f, 130f, 15f, 3, listOf(Zone(75f, 95f, gr), Zone(95f, 105f, ye), Zone(105f, 999f, rd)))),
        G("atf", "GETRIEBEÖL", "°C", 0, big(2, 40f, 140f, 20f, 4, listOf(Zone(60f, 100f, gr), Zone(100f, 120f, ye), Zone(120f, 999f, rd)))),
        G("rail", "RAILDRUCK × 100", "bar", 0, big(3, 0f, 1800f, 300f, 3, emptyList(), div = 100f)),
        G("bat", "BATTERIE", "Volt", 1, big(4, 10f, 16f, 1f, 2, listOf(Zone(0f, 11.8f, rd), Zone(11.8f, 13f, ye), Zone(13f, 14.8f, gr), Zone(14.8f, 99f, rd)))),
    )
    private val gMid = listOf(
        G("load", "Motorlast", "%", 0, small(0, 100f, 5)),
        G("inj", "Einspritzmenge", "mm³", 1, small(1, 80f, 4)),
        G("maf", "Luftmasse", "g/s", 0, small(2, 140f, 7)),
        G("iat", "Ansaugluft", "°C", 0, small(3, 100f, 5, listOf(Zone(0f, 60f, gr), Zone(60f, 75f, ye), Zone(75f, 999f, rd)))),
        G("pedal", "Gaspedal", "%", 0, small(4, 100f, 5)),
        G("egr", "AGR-Ventil", "%", 0, small(5, 100f, 5)),
        G("vnt", "Turbosteuerung", "%", 0, small(6, 100f, 5)),
        G("alt", "Lichtmaschine", "%", 0, small(7, 100f, 5, listOf(Zone(0f, 85f, gr), Zone(85f, 101f, ye)))),
    )
    /** Einspritzkorrektur: üblich ±3,0, zulässig ±4,9 mm³ (Werkstatthandbuch 1KD-FTV). */
    private val zyl = (1..4).map { n ->
        G("zyl$n", "$n", "", 1, Dial(148f + (n - 1) * 168f, 560f, 58f, -6f, 6f, 6f, 6,
            listOf(Zone(-99f, -4.9f, rd), Zone(-4.9f, -3f, ye), Zone(-3f, 3.001f, gr), Zone(3.001f, 4.901f, ye), Zone(4.901f, 99f, rd)),
            labels = listOf("−6", "0", "+6"), fs = 0.19f, rt = 0.62f, bezel = 0.075f))
    }

    fun refresh() { for (g in gTop + gMid + zyl) value(g.key, Obd.get(g.key)); value("railSoll", Obd.get("railSoll")); value("rpm", Obd.get("rpm")) }

    override fun drawBase(c: Canvas) {
        val left = Paint.Align.LEFT
        dp.text(c, "MOTOR TELEMETRIE", 102f, 45f, 25f, Dc.WHITE, left, true)
        var x = 396f
        for ((s, k) in listOf("normal" to gr, "beobachten" to ye, "schlecht" to rd)) {
            dp.p.style = Paint.Style.FILL; dp.p.color = k; c.drawCircle(x, 37f, 7f, dp.p)
            dp.text(c, s, x + 14f, 43f, 18f, 0xFFDDDDDD.toInt(), left); x += dp.width(s, 18f) + 40f
        }
        dp.text(c, if (Obd.live) "OBD ● verbunden" else "Nur Beispielwerte – kein OBD", 1112f, 43f, 18f, if (Obd.live) Dc.SUB else Dc.YELLOW, Paint.Align.RIGHT)
        for (g in gTop) { dp.face(c, g.d); dp.text(c, g.title, g.d.x, g.d.y + g.d.f * 0.36f, 10.5f, Dc.SUB) }
        for (g in gMid) { dp.face(c, g.d); dp.text(c, g.title, g.d.x, 446f, 17f, Dc.WHITE) }
        dp.box(c, 26f, 460f, 690f, 170f); dp.text(c, "EINSPRITZKORREKTUR JE ZYLINDER (mm³)", 46f, 484f, 15f, Dc.DIM, left)
        for (g in zyl) { dp.face(c, g.d); dp.text(c, "ZYL", g.d.x - 77f, 554f, 13f, Dc.DIM); dp.text(c, g.title, g.d.x - 77f, 580f, 26f, Dc.WHITE) }
        dp.box(c, 728f, 460f, 258f, 170f); dp.text(c, "FEHLERCODES", 748f, 484f, 15f, Dc.DIM, left)
        dp.text(c, "nicht gelesen", 748f, 536f, 30f, Dc.WHITE, left)
        dp.text(c, "erst mit OBD-Adapter", 748f, 574f, 17f, 0xFFDDDDDD.toInt(), left)
        dp.box(c, 998f, 460f, 256f, 170f)
        listOf("Drehzahl", "Motor läuft seit", "Klimaanlage", "Luftdruck außen").forEachIndexed { i, s ->
            val y = 494f + i * 39f
            dp.text(c, s, 1016f, y, 16f, Dc.DIM, left)
            if (i > 0) dp.text(c, listOf("", "42 min", "an", "1008 hPa")[i], 1238f, y, 18f, Dc.WHITE, Paint.Align.RIGHT)
            if (i < 3) { dp.p.color = 0x24FFFFFF; c.drawRect(1016f, y + 13f, 1238f, y + 14f, dp.p) }
        }
    }

    private fun live(c: Canvas, g: G, size: Float, vy: Float, us: Float) {
        val v = v(g.key); val d = g.d
        val col = when (d.colorOf(v)) { ye -> ye; rd -> Dc.RED_HI; else -> Dc.WHITE }
        dp.needle(c, d, v)
        var s = dp.num(v, g.dec); if (g.unit.isEmpty() && v > 0) s = "+$s"
        dp.text(c, s, d.x, d.y + d.f * vy, d.f * size, col, bold = true)
        if (g.unit.isNotEmpty()) dp.text(c, if (g.key == "rail") "bar · Soll ${dp.num(v("railSoll"), 0)}" else g.unit, d.x, d.y + d.f * (vy + 0.18f), d.f * us, Dc.SUB)
    }

    override fun drawLive(c: Canvas) {
        // Sollwert Raildruck als weiße Marke am Rand
        val rail = gTop[3].d
        c.save(); c.translate(rail.x, rail.y); c.rotate(rail.angle(v("railSoll")))
        dp.p.style = Paint.Style.FILL; dp.p.color = Dc.WHITE
        c.drawPath(mark.apply { reset(); moveTo(rail.f * 0.84f, 0f); lineTo(rail.f * 0.99f, -rail.f * 0.06f); lineTo(rail.f * 0.99f, rail.f * 0.06f); close() }, dp.p)
        c.restore()
        for (g in gTop) live(c, g, 0.25f, 0.63f, 0.125f)
        for (g in gMid) live(c, g, 0.3f, 0.58f, 0.17f)
        for (g in zyl) live(c, g, 0.3f, 0.72f, 0f)
        dp.text(c, "${v("rpm").toInt() / 10 * 10} U/min", 1238f, 494f, 18f, Dc.WHITE, Paint.Align.RIGHT)
        warning()?.let {
            dp.box(c, 26f, 642f, 1228f, 56f, 0xFFD8141C.toInt(), 0xFF96090F.toInt(), Dc.WHITE)
            dp.text(c, "!", 56f, 683f, 36f, Dc.WHITE, bold = true)
            dp.text(c, if (Obd.live) it else "Beispiel: $it", 84f, 678f, 23f, Dc.WHITE, Paint.Align.LEFT, maxW = 1150f)
        }
    }
    private val mark = android.graphics.Path()

    /** Der erste schlechte Wert im Klartext. */
    private fun warning(): String? {
        zyl.firstOrNull { it.d.colorOf(v(it.key)) == rd }?.let { val x = v(it.key)
            return "Zylinder ${it.title}: Korrektur ${if (x > 0) "+" else "−"}${dp.num(abs(x), 1)} mm³ außerhalb ±4,9 – Einspritzdüse prüfen lassen" }
        (gTop + gMid).firstOrNull { it.d.colorOf(v(it.key)) == rd }?.let { return "${it.title}: ${dp.num(v(it.key), it.dec)} ${it.unit} – außerhalb des Bereichs" }
        return null
    }
}
