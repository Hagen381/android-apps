package com.molloy.vigo

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Bundle
import android.os.Handler
import android.os.Looper

/** Bewegte Motorseite (Entwurf L3): Drehzahl und Gang in der Mitte, Turbo und Gaspedal als Leuchtbögen, Verläufe der letzten 8 Sekunden. */
class MotorActivity : Activity() {
    private lateinit var page: MotorPage
    private val h = Handler(Looper.getMainLooper())
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        page = MotorPage(this)
        val root = pageRoot(page)
        place(root, whiteHome(), 24, 12, 60, 46); placeTabs(root, 3); placeBadge(root)
        page.placeTaps(this, root, "rpm") { openDetail(it) }
        setContentView(root)
    }
    override fun onResume() { super.onResume(); Obd.fast = true; page.start(); h.post(tick) }
    override fun onPause() { super.onPause(); Obd.fast = false; page.play = false; h.removeCallbacks(tick) }
    private val tick = object : Runnable { override fun run() { page.check(); h.postDelayed(this, 1000) } }
}

class MotorPage(ctx: Context) : RingPage(ctx) {
    override val scale = Scale(0f, 5000f, 1000f, 10, 1000f, 4300f, zones = LedPainter.RPM)
    private val arcBoost = Bogen(cy, 128f, 232f, 44) { Rc.turbo(it) }
    private val arcPedal = Bogen(cy, 52f, -52f, 44) { Rc.gas(it) }
    private val gang = ChromeDigits(ctx, 84f, Rc.M)
    private val temps = listOf("cool" to Balken("cool", "Kühlmittel", 1002f, 522f, 236f, 40f, 120f), "atf" to Balken("atf", "Getriebeöl", 1002f, 565f, 236f, 30f, 130f),
        "iat" to Balken("iat", "Ansaugluft", 1002f, 608f, 236f, 20f, 90f), "fuelT" to Balken("fuelT", "Diesel", 1002f, 651f, 236f, 20f, 90f))

    /** Große Zahl mit Verlauf darunter. */
    private inner class Feld(val key: String, val unit: String, val x: Float, val y: Float, size: Float, col: Int, val txt: (Float) -> String, kx: Float, ky: Float, kw: Float, kh: Float, f: (Float) -> Float) {
        val digits = ChromeDigits(context, size, col); val curve = Kurve(kx, ky, kw, kh, col, f); val past = Recent()
        fun base(c: Canvas) { dp.text(c, unit, x, y + 27, 19f, Rc.SUB); curve.base(c) }
        fun live(c: Canvas) { val q = v(key); past.add(now, q); curve.live(c, past); digits.draw(c, txt(q), x, y, maxW = 196f) }
    }
    private fun n(d: Int) = { q: Float -> dp.num(q, d) }
    private val kmh = Feld("kmh", "km/h", 160f, 174f, 74f, Rc.M, n(0), 40f, 212f, 272f, 64f) { it / 120f }
    private val lph = Feld("lph", "l/h", 170f, 384f, 44f, Rc.GEL, n(1), 40f, 420f, 240f, 42f) { it / 35f }
    private val boost = Feld("boost", "bar", 160f, 576f, 62f, Rc.CY, n(2), 40f, 614f, 288f, 76f) { it / 1.3f }
    private val pedal = Feld("pedal", "%", 1120f, 174f, 74f, Rc.GRU, n(0), 968f, 212f, 272f, 64f) { it / 100f }
    private val load = Feld("load", "%", 1110f, 384f, 46f, Rc.VIO, n(0), 1000f, 420f, 240f, 42f) { it / 100f }
    private val felder = listOf(kmh, lph, boost, pedal, load)
    private val keys = felder.map { it.key } + "rpm" + temps.map { it.first }

    fun start() { for (f in felder) f.past.seed(now - 100, 7900, Obd.series(f.key, 8, 41)); onFrame(); play = true }
    /** Werte bei jedem Bild holen; ein neuer Messwert wird bis zum nächsten weich angefahren. */
    public override fun onFrame() { for (k in keys) value(k, Obd.get(k)) }
    fun check() { for (k in keys) Alarms.check(context, Gauges.of(k), Obd.get(k), Obd.live) }

    override val taps = listOf(Tap("ac", "Klimaanlage", 496, 652, 288, 62), Tap("kmh", "Tempo", 30, 82, 300, 202), Tap("lph", "Verbrauch", 30, 308, 266, 160), Tap("boost", "Turbo", 30, 492, 300, 208), Tap("pedal", "Gaspedal", 950, 82, 300, 202), Tap("load", "Motorlast", 984, 308, 266, 160)) +
        temps.mapIndexed { i, (k, _) -> Tap(k, k, 990, 498 + i * 43, 258, 42) }

    override fun drawFace(c: Canvas) { dp.text(c, "U/min ›", 640f, cy + 143f, 17f, Rc.SUB) }
    override fun drawHub(c: Canvas) { dp.text(c, "GANG", 640f, cy - 38f, 16f, Rc.SUB) }
    override fun drawBase(c: Canvas) {
        ground(c)
        dp.text(c, if (Obd.live) Obd.label else "Nur Beispielwerte", 1040f, 42f, 17f, if (Obd.live) Dc.SUB else Dc.YELLOW, Paint.Align.RIGHT)
        tafel(c, -1, 76f, 290f, Rc.M, "Tempo"); tafel(c, -1, 302f, 474f, Rc.GEL, "Verbrauch"); tafel(c, -1, 486f, 706f, Rc.CY, "Turbo")
        tafel(c, 1, 76f, 290f, Rc.GRU, "Gaspedal"); tafel(c, 1, 302f, 474f, Rc.VIO, "Motorlast"); tafel(c, 1, 486f, 706f, Rc.GREY, "")
        arcBoost.base(c); arcPedal.base(c)
        for (f in felder) f.base(c)
        for ((_, b) in temps) b.base(c)
        dp.text(c, "Kurven: letzte 8 Sekunden", 1002f, 697f, 15f, 0xFFB4BDCD.toInt(), Paint.Align.LEFT)
    }
    override fun drawLive(c: Canvas) {
        val t = now; val r = v("rpm"); val b = v("boost")
        mitte(c, r, r / 4500f, b / 1.1f, if (r > 3800f) Rc.HOT else Rc.M)
        gang.draw(c, Obd.gear(), 637f, cy + 36f)
        led.num(c, dp.tens(r), 638f, cy + 120f, 26f)
        for (f in felder) f.live(c)
        arcBoost.live(c, b / 1.5f, boost.past.peak(t, 5000) / 1.5f, glow); arcPedal.live(c, v("pedal") / 100f, pedal.past.peak(t, 5000) / 100f, glow)
        gaenge(c, 104f); klima(c)
        for ((k, q) in temps) q.live(c, v(k))
    }
    /** Nur für die Bildtests: Verlauf vorab füllen. */
    fun sample() { for (f in felder) f.past.add(now, Obd.get(f.key)) }
}
