package com.molloy.vigo

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import kotlin.math.abs

/** Motor-Telemetrie im Stil „Lichtbogen“ (L3). Farbgrenzen sind bis auf die Einspritzkorrektur Platzhalter. */
class TelemetryActivity : Activity() {
    private lateinit var page: TelemetryPage
    private val h = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        page = TelemetryPage(this)
        val root = pageRoot(page)
        place(root, whiteHome(), 24, 12, 60, 46)
        placeTabs(root, 1)
        placeBadge(root)
        page.placeTaps(this, root, "rail") { if (it == "codes") startActivity(android.content.Intent(this, FaultActivity::class.java)) else openDetail(it) }
        tapBox(root, 800, 12, 256, 46, "OBD-Adapter") { startActivity(android.content.Intent(this, ObdActivity::class.java)) }
        setContentView(root)
    }
    override fun onResume() { super.onResume(); h.post(tick) }
    override fun onPause() { super.onPause(); h.removeCallbacks(tick); page.play = false }
    private val tick = object : Runnable {
        override fun run() { page.refresh(); page.play = Obd.get("rpm") > 0f; h.postDelayed(this, 1000) }
    }
}

/** Raildruck in der Mitte, Motorlast und Turbosteuerung als Bögen, rundherum alle übrigen Motorwerte. */
class TelemetryPage(ctx: Context) : RingPage(ctx) {
    override val frameMs = 50L
    override val cy = 378f
    override val scale = Scale(0f, 1800f, 300f, 6)
    override val hubR = 84f
    override val dialFs = 18f
    override val dialLr = 0.625f
    private val left = Paint.Align.LEFT; private val right = Paint.Align.RIGHT
    private val arcLoad = Bogen(cy, 128f, 232f, 44) { Rc.gas(it) }
    /** Ladedruck bis 1,6 bar wie die Uhr daneben: gelb ab 1,2, rot ab 1,4 bar. */
    private val arcBoost = Bogen(cy, 52f, -52f, 44) { if (it >= 0.875f) Rc.HOT else if (it >= 0.75f) Rc.GEL else Rc.CY }
    private val batU = uhr(224f, 383f, 68f, Scale(10f, 16f, 1f, 2, red = 15.2f, low = 11.8f, labels = listOf("10", "", "12", "", "14", "", "16")))
    private val boostU = uhr(1056f, 383f, 68f, Scale(0f, 1.6f, 0.4f, 4, red = 1.4f))
    private val railD = ChromeDigits(ctx, 46f, Rc.M); private val batD = ChromeDigits(ctx, 38f, Rc.GRU); private val boostD = ChromeDigits(ctx, 38f, Rc.CY)
    private val temps = listOf("cool" to Balken("cool", "Kühlmittel", 44f, 112f, 264f, 40f, 120f), "atf" to Balken("atf", "Getriebeöl", 44f, 160f, 264f, 30f, 130f),
        "iat" to Balken("iat", "Ansaugluft", 44f, 208f, 264f, 20f, 90f), "fuelT" to Balken("fuelT", "Diesel", 44f, 256f, 264f, 20f, 90f))
    private val zyl = (1..4).map { "zyl$it" }
    private val strip = listOf(Triple("load", "Motorlast", "%"), Triple("rpm", "Drehzahl", "U/min"), Triple("alt", "Lichtmaschine", "%"), Triple("", "Motor läuft seit", ""), Triple("", "Luftdruck außen", ""), Triple("vnt", "Turbosteuerung", "%"))
    private val rows = listOf(Triple("inj", "Einspritzmenge", "mm³"), Triple("maf", "Luftmasse", "g/s"), Triple("pedal", "Gaspedal", "%"))
    private val order = zyl + listOf("boost", "cool", "atf", "rail", "bat", "load", "inj", "maf", "iat", "pedal", "fuelT", "vnt", "alt")
    private val hLoad = Recent(); private val hBoost = Recent()

    fun refresh() { for (k in order) { val x = Obd.get(k); value(k, x); Alarms.check(context, Gauges.of(k), x, Obd.live) }; value("railSoll", Obd.get("railSoll")); value("rpm", Obd.get("rpm")) }

    private fun sx(i: Int) = 24f + 1232f / 6 * (i + 0.5f)
    override val taps = temps.mapIndexed { i, (k, _) -> Tap(k, k, 32, 86 + i * 48, 290, 47) } + Tap("bat", "Batterie", 30, 302, 266, 160) + Tap("codes", "Fehlercodes", 30, 480, 290, 154) +
        zyl.mapIndexed { i, k -> Tap(k, k, 966, 124 + i * 39, 284, 38) } + Tap("boost", "Ladedruck", 984, 302, 266, 160) + rows.mapIndexed { i, r -> Tap(r.first, r.second, 958, 484 + i * 49, 290, 47) } +
        strip.withIndex().filter { it.value.first.isNotEmpty() }.map { (i, s) -> Tap(s.first, s.second, (24 + 1232 / 6f * i).toInt() + 4, 652, 197, 58) }

    override fun drawFace(c: Canvas) { dp.text(c, "Raildruck ›", 640f, cy + 112f, 15f, Rc.SUB) }
    override fun drawHub(c: Canvas) { dp.text(c, "bar", 640f, cy + 42f, 17f, Rc.SUB) }
    override fun drawBase(c: Canvas) {
        ground(c)
        dp.text(c, Obd.label, 1052f, 43f, 18f, if (Obd.live) Dc.SUB else Dc.YELLOW, right)
        tafel(c, -1, 76f, 286f, Rc.GREY, ""); tafel(c, -1, 298f, 466f, Rc.GRU, "Batterie"); tafel(c, -1, 478f, 640f, Rc.GEL, "Fehlercodes")
        tafel(c, 1, 76f, 286f, Rc.VIO, ""); tafel(c, 1, 298f, 466f, Rc.CY, "Ladedruck"); tafel(c, 1, 478f, 640f, Rc.GREY, "")
        arcLoad.base(c); arcBoost.base(c); dp.text(c, "Motorlast", 505f, 643f, 16f, Rc.GRU); dp.text(c, "Ladedruck", 775f, 643f, 16f, Rc.CY); batU.face(c); boostU.face(c)
        for ((_, b) in temps) b.base(c)
        dp.text(c, "Volt", 92f, 416f, 16f, Rc.SUB); dp.text(c, "bar", 1188f, 416f, 16f, Rc.SUB)
        dp.text(c, codesText().first, 44f, 556f, 28f, Dc.WHITE, left, maxW = 270f); dp.text(c, codesText().second, 44f, 586f, 17f, Rc.SUB, left); dp.text(c, "Menü öffnen ›", 44f, 620f, 18f, Dc.WHITE, left)
        // Einspritzkorrektur: üblich ±3,0, zulässig ±4,9 mm³ (Werkstatthandbuch 1KD-FTV)
        dp.text(c, "Einspritzkorrektur mm³", 1236f, 108f, 18f, Rc.SUB, right)
        for (i in 0..3) { val y = 148f + i * 39
            dp.text(c, "Zyl ${i + 1} ›", 972f, y + 5, 17f, Rc.SUB, left)
            dp.p.style = Paint.Style.FILL
            for ((w, k) in listOf(6f to Rc.HOT, 4.9f to Rc.GEL, 3f to Rc.GRU)) { dp.p.color = Rc.mix(0xFF0A0D14.toInt(), k, 0.28f); c.drawRect(ZX - w * ZK, y - 6, ZX + w * ZK, y + 6, dp.p) }
            dp.p.color = 0xB0FFFFFF.toInt(); c.drawRect(ZX - 1, y - 10, ZX + 1, y + 10, dp.p) }
        rows.forEachIndexed { i, r -> rowTitle(c, r.second, 966f, 514f + i * 49); if (i > 0) rowLine(c, 966f, 1236f, 481f + i * 49) }
        led.box(c, 24f, 652f, 1232f, 58f, 12f)
        strip.forEachIndexed { i, s -> dp.text(c, s.second + if (s.first.isEmpty()) "" else " ›", sx(i), 674f, 16f, if (i == 0) Rc.GRU else Rc.SUB); if (i > 0) { dp.p.color = Rc.al(Rc.M, 0xC0); c.drawRect(24f + 1232f / 6 * i, 660f, 26f + 1232f / 6 * i, 702f, dp.p) } }
    }

    private fun col(k: String) = when (Gauges.colorOf(k, zone(k), v(k))) { Dc.YELLOW -> Rc.GEL; Dc.RED -> 0xFFFF6A5A.toInt(); else -> Dc.WHITE }
    private val zones = HashMap<String, Dial>()
    private fun zone(k: String) = zones.getOrPut(k) { Gauges.of(k).dial(0f, 0f, 50f, 0.1f, 0.7f, 0.1f) }
    private val filters = HashMap<Int, android.graphics.ColorFilter>()
    private fun tint(k: String) = col(k).let { if (it == Dc.WHITE) null else filters.getOrPut(it) { android.graphics.LightingColorFilter(it and 0xFFFFFF, 0) } }

    override fun drawLive(c: Canvas) {
        val t = now; val load = v("load"); val boost = v("boost"); val rail = v("rail"); val soll = v("railSoll"); hLoad.add(t, load); hBoost.add(t, boost)
        mitte(c, rail, v("rpm") / 4500f, load / 90f)
        // Sollwert als helle Marke am Rand des Zifferblatts
        if (!soll.isNaN()) { c.save(); c.translate(640f, cy); c.rotate(135f + 270f * scale.f(soll)); dp.p.style = Paint.Style.FILL; dp.p.color = Rc.CY; c.drawPath(mark, dp.p); c.restore() }
        railD.draw(c, if (rail.isNaN()) "–" else "${(rail / 10).toInt() * 10}", 637f, cy + 16f, maxW = 146f)
        dp.text(c, "Soll", 640f, cy + 134f, 14f, Rc.CY); led.num(c, if (soll.isNaN()) "–" else "${(soll / 10).toInt() * 10}", 638f, cy + 158f, 22f, Rc.mix(Rc.CY, Dc.WHITE, 0.5f))
        arcLoad.live(c, load / 100f, hLoad.peak(t, 5000) / 100f, glow); arcBoost.live(c, boost / 1.6f, hBoost.peak(t, 5000) / 1.6f, glow)
        gaenge(c, 100f)
        for ((k, b) in temps) b.live(c, v(k))
        batU.live(c, v("bat"), if (col("bat") == Dc.WHITE) Rc.GRU else col("bat")); batD.draw(c, dp.num(v("bat"), 1), 92f, 392f, tint = tint("bat"), maxW = 112f)
        boostU.live(c, v("boost"), if (col("boost") == Dc.WHITE) Rc.CY else col("boost")); boostD.draw(c, dp.num(v("boost"), 2), 1188f, 392f, tint = tint("boost"), maxW = 112f)
        zyl.forEachIndexed { i, k -> val x = v(k); val y = 148f + i * 39; if (!x.isNaN()) {
            val q = when (Gauges.colorOf(k, zone(k), x)) { Dc.YELLOW -> Rc.GEL; Dc.RED -> Rc.HOT; else -> Rc.GRU }; val e = ZX + x.coerceIn(-6f, 6f) * ZK
            dp.p.style = Paint.Style.FILL; dp.p.color = q; c.drawRect(minOf(ZX, e), y - 6, maxOf(ZX, e), y + 6, dp.p); glow.draw(c, e, y, 15f, q, 0.9f) }
            led.num(c, (if (x > 0) "+" else "") + dp.num(x, 1), 1236f, y + 7, 20f, col(k), right) }
        rows.forEachIndexed { i, r -> rowVal(c, dp.num(v(r.first), if (r.first == "inj") 1 else 0), r.third, 1236f, 515f + i * 49, Dc.WHITE) }
        val w = firstWarning(context, dp, order) { v(it) }
        if (w == null) strip.forEachIndexed { i, s -> val q = when (i) { 1 -> dp.tens(v("rpm")); 3 -> Obd.runtime(); 4 -> Obd.pressure(); else -> dp.num(v(s.first), 0) }
            dp.text(c, if (s.third.isEmpty() || q == "–") q else "$q ${s.third}", sx(i), 701f, 21f, Dc.WHITE, bold = true) }
        else {
            dp.box(c, 24f, 652f, 1232f, 58f, 0xFFD8141C.toInt(), 0xFF96090F.toInt(), Dc.WHITE)
            dp.text(c, "!", 54f, 694f, 36f, Dc.WHITE, bold = true)
            dp.text(c, if (Obd.live) w else "Beispiel: $w", 82f, 689f, 23f, Dc.WHITE, left, maxW = 1150f)
        }
    }
    private val mark = android.graphics.Path().apply { moveTo(147f, 0f); lineTo(166f, -7f); lineTo(166f, 7f); close() }
    private companion object { const val ZX = 1108f; const val ZK = 10.4f }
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
