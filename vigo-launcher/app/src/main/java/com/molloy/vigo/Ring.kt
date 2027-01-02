package com.molloy.vigo

import android.app.Activity
import android.content.Context
import android.graphics.*
import android.os.SystemClock
import android.widget.FrameLayout
import kotlin.math.*

/**
 * Stil „Lichtbogen“ (Entwurf L3, Wunsch Hagen 01.01.2027) für Tacho, Telemetrie und Motor: Zahnrad mit Zifferblatt in der Mitte,
 * Leuchtbögen links und rechts, Tafeln, die sich an den Kreis schmiegen.
 * Aufwendiges (Zahnrad, Zifferblatt, Ziffern, Tafeln) wird einmal als Bild gezeichnet; je Bild laufen nur Bilder und gerade Linien,
 * weil das Radio Kurven jedes Mal auf dem Prozessor ausrechnen müsste.
 */
object Rc {
    val M get() = if (Theme.mono) 0xFFE0E0E0.toInt() else if (Theme.blue) 0xFF2A6BFF.toInt() else 0xFFFF2233.toInt()
    const val CY = 0xFF46BEFF.toInt()
    const val GRU = 0xFF5CFF7A.toInt()
    const val GEL = 0xFFFFBE28.toInt()
    const val HOT = 0xFFFF3C28.toInt()
    const val BLA = 0xFF5AAAFF.toInt()
    const val GREY = 0xFF96ACD7.toInt()
    /** Beschriftungen: hell, damit sie auch in der Sonne lesbar sind. */
    const val SUB = 0xFFE6EAF2.toInt()
    val VIO get() = mix(M, 0xFFBE5AFF.toInt(), 0.5f)
    fun mix(a: Int, b: Int, t: Float) = LedPainter.mix(a, b, t)
    fun al(c: Int, a: Int) = (c and 0x00FFFFFF) or (a shl 24)
    /** Bläuliche Grautöne werden in Schwarz-Weiß neutral. */
    fun grey(c: Int) = if (!Theme.mono) c else (c shr 8 and 255).let { Color.rgb(it, it, it) }
    /** Farbige Beschriftung; in Schwarz-Weiß neutral. */
    fun txt(c: Int) = if (Theme.mono) SUB else c
    /** Leuchtendes Segment: in Schwarz-Weiß hellgrau mit einem Hauch der Farbe, nur Rot bleibt kräftig. */
    fun lit(c: Int) = if (!Theme.mono) c else mix(0xFFCFCFCF.toInt(), c, if (c == HOT) 0.75f else 0.13f)
    fun turbo(q: Float) = if (q > 0.93f) HOT else if (q > 0.8f) GEL else CY
    fun gas(q: Float) = mix(0xFF3CDC6E.toInt(), 0xFFBEFF78.toInt(), q)
    fun rpm(q: Float) = if (q > 0.86f) HOT else if (q > 0.5f) GEL else GRU
    /** Anteil auf der Verbrauchsskala: bis zur Mitte (10 l) grün, dann über Gelb (30 l) nach Rot (50 l). */
    fun cons(q: Float) = if (q <= 0.5f) GRU else if (q <= 0.75f) mix(GRU, GEL, (q - 0.5f) / 0.25f) else mix(GEL, HOT, (q - 0.75f) / 0.25f)
}

private val ADD = PorterDuffXfermode(PorterDuff.Mode.ADD)
private fun cosD(a: Float) = cos(Math.toRadians(a.toDouble())).toFloat()
private fun sinD(a: Float) = sin(Math.toRadians(a.toDouble())).toFloat()
/** Winkel eines Anteils 0…1 auf allen Zifferblättern. */
private fun ang(f: Float) = 135f + 270f * f.coerceIn(0f, 1f)
private fun alu(y0: Float, y1: Float) = LinearGradient(0f, y0, 0f, y1, intArrayOf(0xFFE6EBF3.toInt(), 0xFFAAB3C2.toInt(), 0xFF6D7687.toInt(), 0xFF444C5B.toInt(), 0xFF2B313D.toInt()), floatArrayOf(0f, 0.15f, 0.5f, 0.85f, 1f), Shader.TileMode.CLAMP)
private fun poly(vararg v: Float) = Path().apply { moveTo(v[0], v[1]); for (i in 2 until v.size step 2) lineTo(v[i], v[i + 1]); close() }

/** Verchromte Ziffern mit Leuchtrand; jedes Zeichen wird einmal gezeichnet und danach nur noch kopiert. */
class ChromeDigits(ctx: Context, private val size: Float, private val glow: Int) {
    private val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = ctx.orbitron(true); textSkewX = -0.2f; textSize = size }
    private val bp = Paint(Paint.FILTER_BITMAP_FLAG)
    private val pad = ceil(size * 0.3f); private val asc = ceil(size * 1.02f)
    private val chars = HashMap<Char, Bitmap>()
    private fun bmp(ch: Char) = chars.getOrPut(ch) {
        val s = ch.toString(); val b = Bitmap.createBitmap((tp.measureText(s) + 2 * pad).toInt() + 1, (asc + pad).toInt(), Bitmap.Config.ARGB_8888); val c = Canvas(b)
        if (Theme.mono) { tp.color = 0xFFF4F4F4.toInt(); c.drawText(s, pad, asc, tp); return@getOrPut b }
        tp.shader = null; tp.color = Rc.al(glow, 0xB8); tp.maskFilter = BlurMaskFilter(size * 0.13f, BlurMaskFilter.Blur.NORMAL); c.drawText(s, pad, asc, tp); tp.maskFilter = null
        tp.color = Color.WHITE; tp.shader = LinearGradient(0f, asc - size * 0.72f, 0f, asc, intArrayOf(-1, 0xFFE6ECF7.toInt(), 0xFFB4C0D4.toInt(), -1), floatArrayOf(0f, 0.5f, 0.53f, 1f), Shader.TileMode.CLAMP); c.drawText(s, pad, asc, tp); tp.shader = null
        b
    }
    fun width(s: String): Float { var w = 0f; for (ch in s) w += bmp(ch).width - 1 - 2 * pad; return w }
    /** [tint] färbt das Chrom, z. B. gelb für Beispielwerte. */
    fun draw(c: Canvas, s: String, x: Float, y: Float, al: Paint.Align = Paint.Align.CENTER, tint: ColorFilter? = null, maxW: Float = 0f) {
        val w = width(s); val k = if (maxW > 0f && w > maxW) maxW / w else 1f
        var l = when (al) { Paint.Align.LEFT -> x; Paint.Align.RIGHT -> x - w * k; else -> x - w * k / 2 }
        bp.colorFilter = tint
        if (k != 1f) { c.save(); c.scale(k, k, l, y) } else l = l.roundToInt().toFloat()
        for (ch in s) { val b = bmp(ch); c.drawBitmap(b, l - pad, y - asc, bp); l += b.width - 1 - 2 * pad }
        if (k != 1f) c.restore()
    }
}

/** Die letzten Sekunden eines Werts, zehnmal je Sekunde festgehalten. */
class Recent(private val n: Int = 96) {
    private val t = LongArray(n); private val v = FloatArray(n) { Float.NaN }
    private var i = 0L
    fun add(now: Long, x: Float) { if (i > 0 && now - t[((i - 1) % n).toInt()] < 100) return; t[(i % n).toInt()] = now; v[(i % n).toInt()] = x; i++ }
    /** Vorgeschichte beim Öffnen der Seite, ältester Wert zuerst. */
    fun seed(now: Long, ms: Long, a: FloatArray) { if (i == 0L) for (k in a.indices) add(now - ms + ms * k / (a.size - 1), a[k]) }
    fun peak(now: Long, ms: Long): Float { var m = Float.NaN; for (k in 1..min(i, n.toLong())) { val j = ((i - k) % n).toInt(); if (now - t[j] > ms) break; if (!v[j].isNaN() && !(m >= v[j])) m = v[j] }; return m }
    /** Füllt [out] mit Werten von vor [ms] bis jetzt, dazwischen gerade verbunden. */
    fun fill(now: Long, ms: Long, out: FloatArray) {
        var k = 1L; val cnt = min(i, n.toLong()); val last = out.size - 1
        for (o in last downTo 0) {
            val at = now - ms * (last - o) / last
            while (k <= cnt && t[((i - k) % n).toInt()] > at) k++
            out[o] = if (k > cnt) Float.NaN else {
                val a = ((i - k) % n).toInt()
                if (k == 1L) { if (at - t[a] > 1500) Float.NaN else v[a] }
                else { val b = ((i - k + 1) % n).toInt(); if (t[b] - t[a] > 1500) Float.NaN else v[a] + (v[b] - v[a]) * ((at - t[a]).toFloat() / max(1L, t[b] - t[a])) }
            }
        }
    }
}

/** Gewölbter Leuchtbogen um die Mitte, von [a0] (leer) bis [a1] (voll), mit Marke für die Spitze der letzten Sekunden. */
class Bogen(private val cy: Float, private val a0: Float, private val a1: Float, private val n: Int, steps: Int = 8, col: (Float) -> Int) {
    private val r0 = 264f; private val r1 = 318f; private val cx = 640f
    private val w = Math.toRadians(abs(a1 - a0) / (n - 1.0)).toFloat() * (r0 + r1) / 2 * 0.74f
    // Farben in wenigen Stufen, damit gleichfarbige Nachbarn zusammen gezeichnet werden
    private val cols = IntArray(n) { col((it / (n - 1f) * steps).roundToInt() / steps.toFloat()) }
    private fun ring(ra: Float, rb: Float) = FloatArray(n * 4).also { q -> for (i in 0 until n) { val a = a0 + (a1 - a0) * i / (n - 1); val c = cosD(a); val s = sinD(a)
        q[i * 4] = cx + ra * c; q[i * 4 + 1] = cy + ra * s; q[i * 4 + 2] = cx + rb * c; q[i * 4 + 3] = cy + rb * s } }
    private val lines = ring(r0, r1); private val mid = ring(r0 + 9, r1 - 9); private val core = ring(r0 + 17, r1 - 17); private val out = ring(r0 - 4, r1 + 4)
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    fun base(c: Canvas) {
        if (Theme.mono) { p.strokeWidth = w; for (i in 0 until n) { p.color = Rc.mix(0xFF121212.toInt(), cols[i], 0.14f); c.drawLines(lines, i * 4, 4, p) }; return }
        val m = (r0 + r1) / 2; val b = min(a0, a1) - 2.5f; val sw = abs(a1 - a0) + 5f
        p.color = 0xDD05070C.toInt(); p.strokeWidth = r1 - r0 + 12; c.drawArc(RectF(cx - m, cy - m, cx + m, cy + m), b, sw, false, p)
        val e = r1 + 7; p.color = 0x26FFFFFF; p.strokeWidth = 1.4f; c.drawArc(RectF(cx - e, cy - e, cx + e, cy + e), b, sw, false, p)
        p.strokeWidth = w; for (i in 0 until n) { p.color = Rc.al(cols[i], 0x22); c.drawLines(lines, i * 4, 4, p) }
    }
    private val edge = FloatArray(16)
    fun live(c: Canvas, f: Float, peak: Float, glow: Glow) {
        if (f.isNaN()) return
        val end = if (f < 0.012f) -1 else (f.coerceAtMost(1f) * (n - 1)).toInt(); var i = 0
        while (i <= end) {
            var j = i; while (j < end && cols[j + 1] == cols[i]) j++
            val cnt = (j - i + 1) * 4
            if (Theme.mono) { p.strokeWidth = w; p.color = Rc.lit(cols[i]); c.drawLines(lines, i * 4, cnt, p); i = j + 1; continue }
            p.strokeWidth = w * 1.75f; p.color = Rc.al(cols[i], 0x40); c.drawLines(out, i * 4, cnt, p)
            p.strokeWidth = w; p.color = cols[i]; c.drawLines(lines, i * 4, cnt, p)
            p.color = Rc.mix(cols[i], Color.WHITE, 0.28f); c.drawLines(mid, i * 4, cnt, p)
            p.color = Rc.mix(cols[i], Color.WHITE, 0.55f); c.drawLines(core, i * 4, cnt, p)
            i = j + 1
        }
        if (end >= 0) { val a = a0 + (a1 - a0) * end / (n - 1); glow.draw(c, cx + 291f * cosD(a), cy + 291f * sinD(a), 36f, cols[end], 0.7f) }
        if (peak > f + 0.02f) {
            val a = a0 + (a1 - a0) * (peak.coerceAtMost(1f) * (n - 1)).roundToInt() / (n - 1); val d = abs(a1 - a0) / (n - 1) * 0.4f
            val x = FloatArray(8); var k = 0
            for ((r, q) in listOf(r0 - 3 to -d, r1 + 5 to -d, r1 + 5 to d, r0 - 3 to d)) { x[k++] = cx + r * cosD(a + q); x[k++] = cy + r * sinD(a + q) }
            for (e in 0..3) { edge[e * 4] = x[e * 2]; edge[e * 4 + 1] = x[e * 2 + 1]; edge[e * 4 + 2] = x[(e * 2 + 2) % 8]; edge[e * 4 + 3] = x[(e * 2 + 3) % 8] }
            p.strokeWidth = 6f; p.color = 0x30FFFFFF; c.drawLines(edge, p); p.strokeWidth = 2.4f; p.color = Color.WHITE; c.drawLines(edge, p)
        }
    }
}

/** Runder Lichtfleck, wird aufaddiert. */
class Glow {
    private val b = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).also {
        val p = Paint(); p.shader = RadialGradient(32f, 32f, 32f, intArrayOf(-1, 0xA0FFFFFF.toInt(), 0x28FFFFFF, 0x00FFFFFF), floatArrayOf(0f, 0.25f, 0.6f, 1f), Shader.TileMode.CLAMP); Canvas(it).drawRect(0f, 0f, 64f, 64f, p) }
    private val p = Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = ADD }
    private val f = HashMap<Int, ColorFilter>(); private val rc = RectF()
    /** In Schwarz-Weiß leuchtet nichts, außer mit [always] (AC-Lampe). */
    fun draw(c: Canvas, x: Float, y: Float, r: Float, col: Int, a: Float, always: Boolean = false) {
        if (Theme.mono && !always) return
        p.colorFilter = f.getOrPut(col) { PorterDuffColorFilter(Rc.mix(col, Color.WHITE, 0.25f), PorterDuff.Mode.SRC_IN) }; p.alpha = (255 * a).toInt(); rc.set(x - r, y - r, x + r, y + r); c.drawBitmap(b, null, rc, p) }
}

/** Skala eines Zifferblatts. */
class Scale(val min: Float, val max: Float, val step: Float, val sub: Int, val div: Float = 1f, val red: Float = Float.MAX_VALUE, val low: Float = -Float.MAX_VALUE, val labels: List<String>? = null, val marks: Marks? = null,
    /** Farbbereiche, nur in Schwarz-Weiß als schwache Unterlegung zu sehen. */
    val zones: List<Zone> = emptyList()) {
    fun f(v: Float) = marks?.f(v) ?: ((v - min) / (max - min)).coerceIn(0f, 1f)
}

/** Zeiger, Ziffernblatt und Leuchtring einer runden Anzeige; [r] = Außenkante. Groß in der Mitte oder klein in einer Tafel. */
class Blatt(private val dp: DialPainter, private val led: LedPainter, val x: Float, val y: Float, val r: Float, val s: Scale, private val fs: Float, private val lr: Float, private val tip: Float, private val tail: Float, private val cap: Float) {
    private val n = (r * 0.75f).toInt().coerceIn(60, 136)
    private val w = (1.5 * Math.PI * r * 0.945 / (n - 1)).toFloat()
    private fun ring(a: Float, b: Float) = FloatArray(n * 4).also { q -> for (i in 0 until n) { val g = ang(i / (n - 1f)); q[i * 4] = x + a * cosD(g); q[i * 4 + 1] = y + a * sinD(g); q[i * 4 + 2] = x + b * cosD(g); q[i * 4 + 3] = y + b * sinD(g) } }
    private val t = max(3f, r * 0.024f)
    private val line = ring(r * 0.945f - t / 2, r * 0.945f + t / 2); private val hof = ring(r * 0.945f - t * 1.7f, r * 0.945f + t * 1.7f)
    private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val hard = Paint().apply { style = Paint.Style.STROKE }; private val soft = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    /** Schwarz-Weiß: kleines Instrument mit Chromring, das große bekommt ihn vom Zahnrad-Bild. */
    private fun mono(c: Canvas) {
        p.style = Paint.Style.FILL; p.color = Color.BLACK
        if (r < 120f) { p.shader = Theme.chrome(x, y); c.drawCircle(x, y, r, p); p.shader = null; c.drawCircle(x, y, r * 0.94f, p) }
        val f = r * (if (r < 120f) 0.925f else 0.98f)
        p.shader = RadialGradient(x, y, f, 0xFF161616.toInt(), 0xFF050505.toInt(), Shader.TileMode.CLAMP); c.drawCircle(x, y, f, p); p.shader = null
        val o = RectF(x - r * 0.84f, y - r * 0.84f, x + r * 0.84f, y + r * 0.84f); p.style = Paint.Style.STROKE; p.strokeWidth = r * 0.16f
        if (s.zones.size <= 1) { p.color = Theme.wash(Theme.W_BLUE); c.drawArc(o, 135f, 270f, false, p) }
        for (z in s.zones) { val a = ang(s.f(z.from)); p.color = Theme.wash(Theme.zone(z.color)); c.drawArc(o, a, ang(s.f(z.to)) - a, false, p) }
        p.style = Paint.Style.FILL; p.color = Color.BLACK
    }
    fun face(c: Canvas) {
        p.style = Paint.Style.FILL; p.color = Color.BLACK; p.maskFilter = BlurMaskFilter(r * 0.07f, BlurMaskFilter.Blur.NORMAL); p.alpha = 0xB0; c.drawCircle(x, y + r * 0.02f, r, p); p.maskFilter = null; p.alpha = 255
        if (Theme.mono) mono(c) else { p.shader = alu(y - r, y + r); c.drawCircle(x, y, r, p)
        p.shader = RadialGradient(x, y - r * 0.22f, r * 1.03f, intArrayOf(0xFF181D28.toInt(), 0xFF181D28.toInt(), 0xFF04050A.toInt()), floatArrayOf(0f, 0.11f, 1f), Shader.TileMode.CLAMP); c.drawCircle(x, y, r - max(3f, r * 0.038f), p); p.shader = null }
        val k = s.marks?.ticks(s.sub) ?: ((s.max - s.min) / s.step * s.sub).roundToInt(); p.style = Paint.Style.STROKE
        for (i in 0..k) {
            val v = s.marks?.at(i / k.toFloat()) ?: (s.min + i * s.step / s.sub); val a = ang(i / k.toFloat()); val major = i % s.sub == 0; val half = !major && s.sub % 2 == 0 && i % (s.sub / 2) == 0; val hot = v >= s.red - 0.0001f || v <= s.low + 0.0001f
            p.color = if (hot && !Theme.mono) 0xFFFF3344.toInt() else 0xFFE8EDF5.toInt(); p.strokeWidth = max(1.1f, r * (if (major) 0.027f else if (half) 0.014f else 0.008f))
            val ra = r * 0.915f; val rb = r * (if (major) 0.79f else 0.85f)
            c.drawLine(x + ra * cosD(a), y + ra * sinD(a), x + rb * cosD(a), y + rb * sinD(a), p)
            if (major) { val l = s.labels?.getOrNull(i / s.sub) ?: dp.num(v / s.div, if (v != 0f && s.step / s.div < 1f) 1 else 0); if (l.isNotEmpty()) led.num(c, l, x + lr * r * cosD(a), y + lr * r * sinD(a) + fs * 0.36f, fs, p.color) }
        }
        p.style = Paint.Style.FILL
    }
    private val hand: Bitmap by lazy { val h = max(5f, r * 0.04f); val b = Bitmap.createBitmap(((tip + tail) * r + 12).toInt(), (h * 2 + 12).toInt(), Bitmap.Config.ARGB_8888); val c = Canvas(b); val m = b.height / 2f; val l = 6f; val e = l + (tip + tail) * r
        val q = Paint(Paint.ANTI_ALIAS_FLAG); q.color = 0xB0000000.toInt(); q.maskFilter = BlurMaskFilter(3.5f, BlurMaskFilter.Blur.NORMAL); c.drawPath(poly(l, m - h, e, m - 1.4f, e, m + 1.4f, l, m + h), q); q.maskFilter = null
        q.color = Rc.mix(Rc.M, Color.WHITE, 0.62f); c.drawPath(poly(l, m - h, e, m - 1.4f, e, m, l, m), q); q.color = Rc.mix(Rc.M, Color.WHITE, 0.12f); c.drawPath(poly(l, m, e, m, e, m + 1.4f, l, m + h), q); b }
    /** Leuchtring bis zum Wert und Zeiger; die Nabe deckt den Ansatz ab. */
    fun live(c: Canvas, v: Float, col: Int) {
        if (v.isNaN()) return
        val f = s.f(v); val k = (f * (n - 1)).toInt() + 1
        if (!Theme.mono) { hard.strokeWidth = w * 1.06f; hard.color = Rc.al(col, 0x50); c.drawLines(hof, 0, k * 4, hard); soft.strokeWidth = w * 1.25f; soft.color = Rc.mix(col, Color.WHITE, 0.45f); c.drawLines(line, 0, k * 4, soft) }
        c.save(); c.translate(x, y); c.rotate(ang(f)); c.drawBitmap(hand, -tail * r - 6f, -hand.height / 2f, p); c.restore()
        if (cap > 0f) { p.color = Rc.grey(0xFF9AA3B3.toInt()); c.drawCircle(x, y, cap * r, p); p.color = Rc.grey(0xFF2B313D.toInt()); c.drawCircle(x, y, cap * r * 0.72f, p); p.color = Color.WHITE }
    }
}

/** Grundlage der drei Seiten: Hintergrund, Mitte, Tafeln, Kurven, Werte mit ruhiger Bewegung. */
abstract class RingPage(ctx: Context) : DialPage(ctx) {
    final override val carbon = true
    final override val ramp = true
    override val frameMs = 33L
    protected open val cy = 388f
    private val rad = 338f
    protected val glow = Glow()
    protected val now get() = SystemClock.elapsedRealtime()
    private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val left = Paint.Align.LEFT; private val right = Paint.Align.RIGHT
    protected val yellow: ColorFilter = LightingColorFilter(0xFFD24A, 0)
    /** Beispielwerte gelb, echte Werte weiß. */
    protected fun demo(real: Boolean = Obd.live) = if (real) null else yellow
    protected fun demoCol(real: Boolean = Obd.live) = if (real) Dc.WHITE else Dc.YELLOW

    /** Mitte: Skala, Größe der Nabe; die Seite schreibt selbst in die Nabe. */
    protected abstract val scale: Scale
    protected open val hubR = 72f
    protected open val dialFs = 28f
    protected open val dialLr = 0.674f
    private val blatt by lazy { Blatt(dp, led, 640f, cy, 184f, scale, dialFs, dialLr, 0.87f, 0f, 0f) }

    // ---------- feste Ebene ----------
    protected fun ground(c: Canvas, k: Int = 0x8C) {
        if (Theme.mono) { c.drawColor(Color.BLACK); return }
        val t = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888); val g = Canvas(t); val q = Paint(); g.drawColor(0xFF0B0D11.toInt())
        for (o in floatArrayOf(0f, 4f)) { q.shader = LinearGradient(o, o, o + 4, o + 4, 0xFF2A2F39.toInt(), 0xFF12151B.toInt(), Shader.TileMode.CLAMP); g.drawRect(o, o, o + 4, o + 4, q) }
        tile = t
        p.style = Paint.Style.FILL; p.color = Color.BLACK; p.shader = BitmapShader(t, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT); c.drawRect(0f, 0f, 1280f, 720f, p)
        p.shader = RadialGradient(640f, cy, 780f, intArrayOf(Rc.al(Rc.M, k), Rc.al(Rc.M, k), Rc.al(Rc.M, (k * 0.28f).toInt()), 0xD1000000.toInt()), floatArrayOf(0f, 0.077f, 0.54f, 1f), Shader.TileMode.CLAMP); c.drawRect(0f, 0f, 1280f, 720f, p); p.shader = null
    }
    private val BLUE = 0xFF2F9BFF.toInt()
    private var tile: Bitmap? = null
    /** Leuchtlinie mit weichem Hof. */
    protected fun neon(c: Canvas, q: Path, k: Int, w: Float = 1.5f) {
        p.style = Paint.Style.STROKE; p.color = Rc.al(k, 0xA0); p.strokeWidth = w * 3; p.maskFilter = BlurMaskFilter(7f, BlurMaskFilter.Blur.NORMAL); c.drawPath(q, p); p.maskFilter = null
        p.color = Rc.mix(k, Color.WHITE, 0.3f); p.strokeWidth = w; c.drawPath(q, p); p.style = Paint.Style.FILL
    }
    /** Tafel links ([d] = −1) oder rechts (+1), deren Innenkante dem Kreis um die Mitte folgt. */
    protected fun tafel(c: Canvas, d: Int, y0: Float, y1: Float, k: Int, title: String) {
        val x = 640f + d * 616f
        val q = Path().apply { moveTo(x - d * 12, y0); for (i in 0..24) { val y = y0 + (y1 - y0) * i / 24; lineTo(640f + d * max(150f, sqrt(max(0f, rad * rad - (y - cy) * (y - cy)))), y) }; lineTo(x - d * 12, y1); lineTo(x, y1 - 12); lineTo(x, y0 + 12); close() }
        if (Theme.mono) {
            p.style = Paint.Style.FILL; p.color = 0xFF0B0B0B.toInt(); c.drawPath(q, p)
            val u = when (k) { Rc.GRU -> Theme.W_GREEN; Rc.GEL -> Theme.W_YELLOW; Rc.GREY -> 0; else -> Theme.W_BLUE }
            if (u != 0) { p.shader = LinearGradient(0f, y0, 0f, y1, Rc.al(u, 0), Rc.al(u, 0x1C), Shader.TileMode.CLAMP); c.drawPath(q, p); p.shader = null }
            p.style = Paint.Style.STROKE; p.strokeWidth = 1.4f; p.color = 0xFF4E4E4E.toInt(); c.drawPath(q, p); p.style = Paint.Style.FILL
            if (title.isNotEmpty()) dp.text(c, "$title ›", x - d * 20, y0 + 33, 20f, Rc.SUB, if (d < 0) left else right)
            return
        }
        p.style = Paint.Style.FILL; p.color = Color.BLACK
        tile?.let { p.shader = BitmapShader(it, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT); c.drawPath(q, p) }
        p.shader = LinearGradient(0f, y0, 0f, y1, intArrayOf(0xB8141B2A.toInt(), 0xDB05080E.toInt(), 0xEB030408.toInt()), null, Shader.TileMode.CLAMP); c.drawPath(q, p)
        p.shader = LinearGradient(x, 0f, 640f, 0f, intArrayOf(Rc.al(k, 0x36), Rc.al(k, 0), Rc.al(k, 0)), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP); c.drawPath(q, p); p.shader = null
        neon(c, q, k)
        p.color = k; c.drawPath(poly(x, y0 + 18, x, y0 + 46, x - d * 5, y0 + 42, x - d * 5, y0 + 22), p)
        if (title.isNotEmpty()) dp.text(c, "$title ›", x - d * 20, y0 + 33, 20f, Rc.SUB, if (d < 0) left else right)
    }
    /** Zifferblatt, Nabe und Zahnrad liegen als eigene Bilder bereit, weil sich dazwischen etwas bewegt. */
    private class Art(val gear: Bitmap, val halo: Bitmap, val front: Bitmap, val hub: Bitmap)
    private var art: Art? = null
    private fun art() = art ?: Art(gear(), halo(), front(), hub()).also { art = it }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); art = null }
    private fun img(w: Int, f: (Canvas) -> Unit) = Bitmap.createBitmap(w, w, Bitmap.Config.ARGB_8888).also { val c = Canvas(it); c.translate(w / 2f, w / 2f); f(c) }
    private fun gear() = img(504) { c ->
        if (Theme.mono) { p.style = Paint.Style.STROKE; p.strokeWidth = 30f; p.color = Color.BLACK; p.shader = Theme.chrome(0f, 0f); c.drawCircle(0f, 0f, 203f, p); p.shader = null; p.style = Paint.Style.FILL; return@img }
        val n = 72; val r = 236f; val m = r * 2 / n; val d = 2 * Math.PI / n
        val q = Path().apply { fillType = Path.FillType.EVEN_ODD
            for (i in 0 until n) for ((j, t) in listOf(-0.27 to -1.15f, -0.15 to 1f, 0.15 to 1f, 0.27 to -1.15f).withIndex()) { val a = i * d + t.first * d; val e = r + t.second * m; val x = (e * cos(a)).toFloat(); val y = (e * sin(a)).toFloat(); if (i + j == 0) moveTo(x, y) else lineTo(x, y) }
            close()
            for (i in 0 until 8) { val a = i * 45f + 7.5f; arcTo(RectF(-189f, -189f, 189f, 189f), a, 30f, true); arcTo(RectF(-184f, -184f, 184f, 184f), a + 24f, -18f); close() } }
        p.style = Paint.Style.FILL; p.color = 0xB0000000.toInt(); p.maskFilter = BlurMaskFilter(4f, BlurMaskFilter.Blur.NORMAL); c.save(); c.translate(2f, 3f); c.drawPath(q, p); c.restore(); p.maskFilter = null
        val g = { f: Float -> Color.rgb(min(255f, 92 * f).toInt(), min(255f, 101 * f).toInt(), min(255f, 120 * f).toInt()) }
        p.color = Color.WHITE; p.shader = SweepGradient(0f, 0f, intArrayOf(g(1.25f), g(0.6f), g(1.5f), g(0.55f), g(1.2f), g(0.6f), g(1.45f), g(1.25f)), floatArrayOf(0f, 0.12f, 0.28f, 0.45f, 0.62f, 0.78f, 0.9f, 1f)); c.drawPath(q, p); p.shader = null
        p.style = Paint.Style.STROKE; p.color = 0x90000000.toInt(); p.strokeWidth = 1.4f; c.drawPath(q, p); p.color = 0x38FFFFFF; p.strokeWidth = 1.2f; c.drawCircle(0f, 0f, 212f, p); p.color = 0x50000000; c.drawCircle(0f, 0f, 222f, p); p.style = Paint.Style.FILL
        for (i in 0 until 12) { val x = 212f * cosD(i * 30f); val y = 212f * sinD(i * 30f); p.color = Color.WHITE; p.shader = RadialGradient(x - 1.6f, y - 1.6f, 6.6f, 0xFFF0F3F8.toInt(), 0xFF4A5261.toInt(), Shader.TileMode.CLAMP); c.drawCircle(x, y, 5.5f, p); p.shader = null; p.color = 0xFF1A1F29.toInt(); c.drawCircle(x, y, 2.8f, p) }
        // Lauflichter, drehen sich mit
        for (i in 0 until 3) for (j in 0 until 12) { val a = i * 120f - j * 2.3f; glow.draw(c, 198f * cosD(a), 198f * sinD(a), 11f - j * 0.6f, Rc.mix(Rc.M, Color.WHITE, 0.2f), (1 - j / 12f) * 0.6f) }
    }
    /** Lichtkranz hinter dem Zahnrad; halbe Größe genügt, er ist ohnehin weich. */
    private fun halo() = img(280) { c -> c.scale(0.5f, 0.5f); p.style = Paint.Style.STROKE
        for ((w, a) in listOf(34f to 0x28, 20f to 0x46, 7f to 0xB0)) { p.strokeWidth = w; p.color = Rc.al(Rc.mix(Rc.M, Color.WHITE, 0.08f), a); p.maskFilter = BlurMaskFilter(w * 0.3f, BlurMaskFilter.Blur.NORMAL); c.drawCircle(0f, 0f, 250f, p) }
        p.maskFilter = null; p.style = Paint.Style.FILL }
    private fun front() = img(404) { c -> c.translate(-640f, -cy); blatt.face(c); drawFace(c) }
    private fun hub() = img((hubR * 2 + 20).toInt()) { c -> p.style = Paint.Style.FILL; p.color = 0xC0000000.toInt(); p.maskFilter = BlurMaskFilter(5f, BlurMaskFilter.Blur.NORMAL); c.drawCircle(0f, 2f, hubR, p); p.maskFilter = null; p.color = Color.WHITE
        p.shader = if (Theme.mono) Theme.chrome(0f, 0f) else alu(-hubR, hubR); c.drawCircle(0f, 0f, hubR, p); p.shader = null; p.color = if (Theme.mono) 0xFF050505.toInt() else 0xFF06080D.toInt(); c.drawCircle(0f, 0f, hubR - (if (Theme.mono) 3 else 5), p); c.translate(-640f, -cy); drawHub(c) }
    /** Feste Beschriftung auf dem Zifferblatt und in der Nabe. */
    protected open fun drawFace(c: Canvas) {}
    protected open fun drawHub(c: Canvas) {}

    // ---------- bewegliche Ebene ----------
    private var spin = 0f; private var at = 0L
    private val rc = RectF()
    private val bp = Paint(Paint.FILTER_BITMAP_FLAG); private val hp = Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = ADD }
    /** Zahnrad, Zifferblatt, Zeiger, Nabe. [speed] 0…1 = Drehung, [power] 0…1 = Helligkeit des Lichtkranzes. */
    protected fun mitte(c: Canvas, v: Float, speed: Float, power: Float, ring: Int = Rc.M) {
        val a = art(); val t = now; val dt = if (at == 0L) 0L else min(100L, t - at); at = t
        // höchstens ein drittel Zahn je Bild, sonst scheint das Rad rückwärts zu laufen
        if (!speed.isNaN() && !Theme.mono) spin = (spin + min(1.6f, speed.coerceIn(0f, 1f) * 52f * dt / 1000f)) % 360f
        hp.alpha = (255 * (0.45f + 0.55f * (if (power.isNaN()) 0f else power.coerceIn(0f, 1f)))).toInt()
        rc.set(360f, cy - 280f, 920f, cy + 280f); if (!Theme.mono) c.drawBitmap(a.halo, null, rc, hp)
        c.save(); c.translate(640f, cy); c.rotate(spin); c.drawBitmap(a.gear, -252f, -252f, bp); c.restore()
        c.drawBitmap(a.front, 640f - 202f, cy - 202f, null)
        blatt.live(c, v, ring)
        c.drawBitmap(a.hub, 640f - a.hub.width / 2, cy - a.hub.height / 2, null)
    }
    private val gearOn by lazy { Path() }
    /** Gangleiste oben; zeigt vier Gänge, mehr nur, wenn das Auto einmal einen höheren gemeldet hat. */
    protected fun gaenge(c: Canvas, y: Float) {
        val g = Obd.gear(); val n = Obd.gears
        for (i in 1..n) {
            val x = 640f + (i - (n + 1) / 2f) * 44f; val on = g == "$i"
            gearOn.rewind(); gearOn.moveTo(x - 15, y - 13); gearOn.lineTo(x + 19, y - 13); gearOn.lineTo(x + 15, y + 13); gearOn.lineTo(x - 19, y + 13); gearOn.close()
            if (on) glow.draw(c, x, y, 40f, Rc.M, 0.8f)
            p.style = Paint.Style.FILL; p.color = if (on) Rc.mix(Rc.M, Color.WHITE, 0.12f) else Rc.grey(0xFF0B0F18.toInt()); c.drawPath(gearOn, p)
            p.style = Paint.Style.STROKE; p.strokeWidth = 1.4f; p.color = if (on) Color.WHITE else Rc.grey(0xFF3B4250.toInt()); c.drawPath(gearOn, p); p.style = Paint.Style.FILL
            led.num(c, "$i", x - 1, y + 7, 19f, if (on) (if (Theme.mono) Color.BLACK else Color.WHITE) else Rc.grey(0xFF6B7484.toInt()))
        }
    }

    private val acFill = LinearGradient(506f, 0f, 774f, 0f, 0xFF1E6BE0.toInt(), 0xFF8CCBFF.toInt(), Shader.TileMode.CLAMP)
    private val acBox = RectF()
    /** Klimaanlage unten in der Mitte: blaue LED = eingeschaltet, geschätzter Mehrverbrauch, Stärke als Zahl und darunter als breiter Balken. */
    protected fun klima(c: Canvas) {
        val on = Obd.get("acOn"); val q = Obd.get("ac"); val run = on > 0f
        led.num(c, "AC", 506f, 679f, 25f, if (run) Dc.WHITE else Rc.grey(0xFF9AA3B2.toInt()), left)
        if (run) glow.draw(c, 572f, 670f, 24f, BLUE, 1f, true)
        p.style = Paint.Style.FILL; p.color = if (run) BLUE else Rc.grey(0xFF12161D.toInt()); c.drawCircle(572f, 670f, 8f, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = 1.5f; p.color = if (run) 0xFFCFE6FF.toInt() else Rc.grey(0xFF5A6372.toInt()); c.drawCircle(572f, 670f, 8f, p); p.style = Paint.Style.FILL
        if (run && !q.isNaN()) dp.text(c, "ca. ${dp.num(Obd.get("acL"), 1)} l/h", 594f, 677f, 17f, Rc.SUB, left)
        dp.text(c, (if (on.isNaN()) "–" else if (!run) "aus" else if (q.isNaN()) "an" else "${q.roundToInt()} %") + " ›", 774f, 678f, 22f, if (run) demoCol() else Rc.SUB, right)
        // Balken: leer = Kompressor steht, voll = er lief die ganzen zwei Minuten
        acBox.set(506f, 687f, 774f, 705f); p.color = Rc.grey(0xFF141A24.toInt()); c.drawRoundRect(acBox, 5f, 5f, p)
        if (run && !q.isNaN()) { acBox.set(508f, 689f, 508f + 264f * (q / 100f).coerceIn(0.03f, 1f), 703f); p.color = Color.WHITE; p.shader = acFill; c.drawRoundRect(acBox, 3.5f, 3.5f, p); p.shader = null }
        p.color = 0x80000000.toInt(); for (i in 1..9) c.drawRect(506f + 26.8f * i - 1f, 689f, 506f + 26.8f * i + 1f, 703f, p)
        acBox.set(506f, 687f, 774f, 705f); p.style = Paint.Style.STROKE; p.strokeWidth = 1.5f; p.color = if (run) 0xFF7F93AE.toInt().let { Rc.grey(it) } else Rc.grey(0xFF4A5261.toInt()); c.drawRoundRect(acBox, 5f, 5f, p); p.style = Paint.Style.FILL
    }

    /** Verlauf der letzten 8 Sekunden. */
    protected inner class Kurve(private val x: Float, private val y: Float, private val w: Float, private val h: Float, private val k: Int, private val f: (Float) -> Float) {
        private val n = (w / 4).toInt(); private val v = FloatArray(n + 1); private val l = FloatArray(n * 4); private val u = FloatArray(n * 4)
        private val fp = Paint().apply { strokeWidth = 4f; shader = LinearGradient(0f, y, 0f, y + h, Rc.al(k, if (Theme.mono) 0x30 else 0x88), Rc.al(k, 0x08), Shader.TileMode.CLAMP) }
        private val lp = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
        fun base(c: Canvas) { p.style = Paint.Style.FILL; p.color = 0x14FFFFFF; for (i in 0..3) c.drawRect(x, y + h * i / 3, x + w, y + h * i / 3 + 1, p) }
        fun live(c: Canvas, r: Recent) {
            r.fill(now, 8000, v); var m = 0; var z = 0; var ly = 0f; var ok = false
            for (i in 0..n) { val q = v[i]; if (q.isNaN()) { ok = false; continue }
                val yy = y + h - h * f(q).coerceIn(0f, 1f); val xx = x + i * 4f
                if (i < n) { l[m++] = xx + 2; l[m++] = yy; l[m++] = xx + 2; l[m++] = y + h }
                if (ok) { u[z++] = xx - 4; u[z++] = ly; u[z++] = xx; u[z++] = yy }; ly = yy; ok = true }
            c.drawLines(l, 0, m, fp)
            if (!Theme.mono) { lp.strokeCap = Paint.Cap.BUTT; lp.strokeWidth = 9f; lp.color = Rc.al(k, 0x20); c.drawLines(u, 0, z, lp); lp.strokeWidth = 5f; lp.color = Rc.al(k, 0x48); c.drawLines(u, 0, z, lp) }
            lp.strokeCap = Paint.Cap.ROUND; lp.strokeWidth = 2.2f; lp.color = Rc.mix(k, Color.WHITE, if (Theme.mono) 0.8f else 0.5f); c.drawLines(u, 0, z, lp)
            if (ok) glow.draw(c, x + n * 4f, ly, 15f, k, 1f)
        }
    }

    /** Temperaturbalken: blau = noch kalt, dann die Farbbereiche des Instruments. */
    protected inner class Balken(private val key: String, private val title: String, private val x: Float, private val y: Float, private val w: Float, private val lo: Float, private val hi: Float) {
        private val n = (w / 11).toInt(); private val g = Gauges.of(key)
        private val cols = IntArray(n) { val v = lo + (hi - lo) * it / n; val z = g.zones
            if (z.isEmpty()) Rc.CY else when (z.firstOrNull { q -> v >= q.from && v < q.to }?.color) { Dc.GREEN -> Rc.GRU; Dc.YELLOW -> Rc.GEL; Dc.RED -> Rc.HOT; else -> Rc.BLA } }
        private val l = FloatArray(n * 4).also { for (i in 0 until n) { it[i * 4] = x + i * 11 + 4f; it[i * 4 + 1] = y + 8; it[i * 4 + 2] = x + i * 11 + 4f; it[i * 4 + 3] = y + 17 } }
        private val lp = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 7f }
        fun base(c: Canvas) { dp.text(c, "$title ›", x, y, 19f, Rc.SUB, left); for (i in 0 until n) { lp.color = Rc.al(cols[i], 0x2E); c.drawLines(l, i * 4, 4, lp) } }
        fun live(c: Canvas, v: Float) {
            led.num(c, if (v.isNaN()) "–" else "${v.roundToInt()}°", x + w, y + 1, 23f, if (v.isNaN()) Rc.SUB else Rc.mix(cols[(((v - lo) / (hi - lo)).coerceIn(0f, 0.999f) * n).toInt()], Color.WHITE, if (Theme.mono) 0.9f else 0.6f), right)
            if (v.isNaN()) return
            val end = (((v - lo) / (hi - lo)).coerceIn(0f, 1f) * n).roundToInt(); var i = 0
            while (i < end) { var j = i; while (j < end - 1 && cols[j + 1] == cols[i]) j++; lp.color = if (Theme.mono) Rc.lit(cols[i]) else Rc.mix(cols[i], Color.WHITE, 0.15f); c.drawLines(l, i * 4, (j - i + 1) * 4, lp); i = j + 1 }
            if (end > 0) glow.draw(c, x + (end - 1) * 11 + 5, y + 12.5f, 14f, cols[end - 1], 0.8f)
        }
    }

    /** Zeile „Name ›  Wert Einheit“ in einer Tafel. */
    protected fun rowTitle(c: Canvas, s: String, x0: Float, y: Float) = dp.text(c, "$s ›", x0, y, 20f, Rc.SUB, left)
    protected fun rowLine(c: Canvas, x0: Float, x1: Float, y: Float) { p.style = Paint.Style.FILL; p.color = 0x1CFFFFFF; c.drawRect(x0, y, x1, y + 1, p) }
    protected fun rowVal(c: Canvas, s: String, unit: String, x1: Float, y: Float, col: Int) {
        val u = if (unit.isEmpty()) 0f else dp.width(unit, 17f) + 6f
        if (unit.isNotEmpty()) dp.text(c, unit, x1, y, 17f, 0xFFC4CDE0.toInt(), right)
        led.num(c, s, x1 - u, y, 25f, col, right)
    }
    /** Kleine runde Uhr in einer Tafel. */
    protected fun uhr(x: Float, y: Float, r: Float, s: Scale, fs: Float = r * 0.19f) = Blatt(dp, led, x, y, r, s, fs, 0.58f, 0.8f, 0.2f, 0.12f)

    /** Tippflächen der Seite. */
    class Tap(val key: String, val title: String, val x: Int, val y: Int, val w: Int, val h: Int)
    abstract val taps: List<Tap>
    fun placeTaps(a: Activity, root: FrameLayout, center: String, f: (String) -> Unit) {
        a.dialTap(root, Dial(640f, cy, 180f, 0f, 1f, 1f, 1), "Mitte") { f(center) }
        for (t in taps) a.tapBox(root, t.x, t.y, t.w, t.h, t.title) { f(t.key) }
    }
    protected fun hint(c: Canvas) { if (!Obd.live) dp.text(c, "gelb = Beispiel", 596f, 41f, 16f, Dc.YELLOW, left) }
}
