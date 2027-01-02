package com.molloy.vigo

import android.content.Context
import android.graphics.*
import kotlin.math.*

/** Leitfarbe der LED-Seiten, folgt dem Farbschema Rot/Blau. */
val ACC: Int get() = tc(0xFFFF1F2A.toInt())

private const val LG = 0xFF25E05A.toInt()
private const val LY = 0xFFFFD400.toInt()
private const val LR = 0xFFFF2D2D.toInt()
private const val LW = 0xFFDDE6EE.toInt()

/** Rundinstrument mit LED-Ring: [r] = Außenkante des Rings, das Zifferblatt ist kleiner. */
fun ledDial(x: Float, y: Float, r: Float, g: GaugeDef, fs: Float, rt: Float = 0.735f, ri: Float = 0.55f, leds: Int = 40, step: Float = g.step, sub: Int = g.sub, div: Float = g.div, labels: List<String>? = g.labels) =
    Dial(x, y, r, g.min, g.max, step, sub, g.zones, labels, div, g.labelDec, a0 = 140f, sweep = 260f, fs = fs, rt = rt, bezel = 0.1374f, leds = leds, ri = ri, marks = g.marks)

/** Kleine dunkle Uhr ohne LED-Ring, sitzt unten in einem großen Instrument. */
fun subDial(x: Float, y: Float, r: Float, g: GaugeDef, fs: Float, labels: List<String>? = g.labels) =
    Dial(x, y, r, g.min, g.max, g.step, g.sub, g.zones, labels, g.div, g.labelDec, a0 = 140f, sweep = 260f, fs = fs, rt = 0.70f, bezel = 0.066f, ri = 0.46f, dark = true, marks = g.marks)

/**
 * Stil „LED-Ring“ (Entwurf 31C, Wunsch Hagen 26.12.2026): helle Zifferblätter, Ring aus Leuchtpunkten,
 * Lichtschweif hinter dem Zeiger. Alles Aufwendige liegt in der festen Ebene; pro Bild werden nur
 * Schweif, Leuchtpunkte und Zeiger gezeichnet.
 */
class LedPainter(ctx: Context, private val dp: DialPainter) {
    private val p = dp.p
    private val np = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = ctx.orbitron(true); textSkewX = -0.2f }
    private val lp = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.BUTT }
    private val add = PorterDuffXfermode(PorterDuff.Mode.ADD)
    private fun rad(a: Float) = Math.toRadians(a.toDouble())
    private fun al(c: Int, a: Int) = (c and 0x00FFFFFF) or (a shl 24)

    /** Zahl in der Rennschrift; [glow] = Leuchten dahinter. */
    fun num(c: Canvas, s: String, x: Float, y: Float, size: Float, color: Int = Dc.WHITE, align: Paint.Align = Paint.Align.CENTER, maxW: Float = 0f, glow: Boolean = false) {
        np.textAlign = align; np.color = color; np.textSize = size
        if (maxW > 0f) { val w = np.measureText(s); if (w > maxW) np.textSize = size * maxW / w }
        if (glow && !Theme.mono) np.setShadowLayer(size * 0.22f, 0f, 0f, ACC) else np.clearShadowLayer()
        c.drawText(s, x, y, np)
    }
    fun width(s: String, size: Float): Float { np.textSize = size; return np.measureText(s) }

    /** Zahl mit kleiner Einheit dahinter, zusammen mittig. */
    fun numUnit(c: Canvas, s: String, u: String, x: Float, y: Float, size: Float, color: Int) {
        val a = width(s, size); val b = dp.width(u, size * 0.56f); val x0 = x - (a + b + 6f) / 2
        num(c, s, x0, y, size, color, Paint.Align.LEFT); dp.text(c, u, x0 + a + 6f, y, size * 0.56f, ACC, Paint.Align.LEFT)
    }

    /** Wie [numUnit], aber links- oder rechtsbündig an [x]. */
    fun numSide(c: Canvas, s: String, u: String, x: Float, y: Float, size: Float, right: Boolean = false, color: Int = Dc.WHITE, unit: Float = size * 0.56f, glow: Boolean = false) {
        val a = width(s, size); val b = dp.width(u, unit); val x0 = if (right) x - a - b - 7f else x
        num(c, s, x0, y, size, color, Paint.Align.LEFT, glow = glow); dp.text(c, u, x0 + a + 7f, y, unit, ACC, Paint.Align.LEFT)
    }

    // ---------- feste Ebene ----------

    /** Karbon mit farbigem Lichtschein hinter den großen Instrumenten. */
    fun background(c: Canvas, lights: List<Dial>, strength: Int = 0x59, w: Float = 1280f) {
        if (Theme.mono) { c.drawColor(Color.BLACK); return }
        val t = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888); val k = Canvas(t); val q = Paint()
        for (y in 0..1) for (x in 0..1) {
            val on = (x + y) % 2 == 1; val l = x * 8f; val o = y * 8f
            q.color = if (on) 0xFF15171A.toInt() else 0xFF0B0C0E.toInt(); k.drawRect(l, o, l + 8, o + 8, q)
            q.color = if (on) 0x0DFFFFFF else 0x05FFFFFF
            if (on) k.drawRect(l, o, l + 8, o + 3, q) else k.drawRect(l, o, l + 4, o + 8, q)
        }
        p.style = Paint.Style.FILL; p.color = Color.BLACK
        p.shader = BitmapShader(t, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT); c.drawRect(0f, 0f, w, 720f, p)
        p.shader = RadialGradient(w / 2, 330f, 800f, intArrayOf(0x1A000000, 0x1A000000, 0xE0000000.toInt()), floatArrayOf(0f, 0.19f, 1f), Shader.TileMode.CLAMP); c.drawRect(0f, 0f, w, 720f, p)
        for (d in lights) { p.shader = RadialGradient(d.x, d.y, d.r * 1.9f, intArrayOf(al(ACC, strength), al(ACC, strength), al(ACC, 0)), floatArrayOf(0f, 0.39f, 1f), Shader.TileMode.CLAMP); c.drawRect(0f, 0f, w, 720f, p) }
        p.shader = null
    }

    private fun silver(c: Canvas, x: Float, y: Float, r: Float, rot: Float) {
        p.style = Paint.Style.FILL; p.color = Color.BLACK
        p.shader = SweepGradient(x, y, intArrayOf(0xFFFDFEFE.toInt(), 0xFF6D747B.toInt(), 0xFFD3D8DC.toInt(), 0xFF3A3F45.toInt(), 0xFFAEB5BB.toInt(), 0xFF585F66.toInt(), 0xFFFDFEFE.toInt()), null)
            .apply { setLocalMatrix(Matrix().apply { setRotate(rot, x, y) }) }
        c.drawCircle(x, y, r, p); p.shader = null
    }
    private fun shadow(c: Canvas, x: Float, y: Float, r: Float, blur: Float) {
        p.style = Paint.Style.FILL; p.color = al(0, 0xE0); p.maskFilter = BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL); c.drawCircle(x, y, r, p); p.maskFilter = null
    }

    /** Schwarz-Weiß: Farbbereiche als breites, ganz schwaches Band hinter der Skala. */
    private fun wash(c: Canvas, d: Dial) {
        val f = d.f; val m = f * 0.885f; val o = RectF(d.x - m, d.y - m, d.x + m, d.y + m); val z = d.wash ?: d.ledZones.ifEmpty { d.zones }
        p.style = Paint.Style.STROKE; p.strokeWidth = f * 0.2f
        if (z.size <= 1) { p.color = Theme.wash(Theme.W_BLUE); c.drawArc(o, d.a0, d.sweep, false, p) }
        for (q in z) { p.color = Theme.wash(Theme.zone(q.color)); val a = d.angle(q.from); c.drawArc(o, a, d.angle(q.to) - a, false, p) }
        p.style = Paint.Style.FILL
    }

    fun face(c: Canvas, d: Dial) {
        val x = d.x; val y = d.y; val f = d.f; val k = f / 226f; val ri = f * d.ri
        shadow(c, x, y + d.r * 0.03f, d.r, d.r * 0.09f)
        val dark = d.dark || Theme.mono
        if (Theme.mono) {
            p.style = Paint.Style.FILL; p.color = Color.BLACK; p.shader = Theme.chrome(x, y); c.drawCircle(x, y, d.r * 0.985f, p); p.shader = null
            p.color = 0xFF000000.toInt(); c.drawCircle(x, y, f * 1.02f, p)
        } else if (d.leds > 0) {
            p.style = Paint.Style.FILL; p.color = Color.BLACK
            p.shader = RadialGradient(x, y, d.r, intArrayOf(0xFF000000.toInt(), 0xFF000000.toInt(), 0xFF1A1D20.toInt()), floatArrayOf(0f, 0.86f, 1f), Shader.TileMode.CLAMP)
            c.drawCircle(x, y, d.r, p); p.shader = null
            // ausgeschaltete Leuchtpunkte, leicht in ihrer Farbe getönt
            lp.strokeWidth = d.ledW
            for (i in 0 until d.leds) { lp.color = mix(0xFF22252A.toInt(), d.ledColor(i), if (d.ledZones.isEmpty()) 0f else 0.22f); c.drawLines(d.ledLines, i * 4, 4, lp) }
            silver(c, x, y, 236f * k, -75f)
            p.color = 0xFF050607.toInt(); c.drawCircle(x, y, 229f * k, p)
        } else {
            silver(c, x, y, d.r, -75f)
            p.style = Paint.Style.STROKE; p.strokeWidth = d.r * 0.03f; p.color = ACC; c.drawCircle(x, y, d.r * 0.95f, p)
        }
        // Blatt
        p.style = Paint.Style.FILL; p.color = Color.WHITE
        p.shader = RadialGradient(x, y, f, if (Theme.mono) 0xFF161616.toInt() else if (d.dark) 0xFF2A2D32.toInt() else 0xFFFFFFFF.toInt(), if (Theme.mono) 0xFF050505.toInt() else if (d.dark) 0xFF0C0D0F.toInt() else 0xFFEEF3F7.toInt(), Shader.TileMode.CLAMP)
        c.drawCircle(x, y, f, p)
        if (Theme.mono) { p.shader = null; wash(c, d) }
        val vg = if (Theme.mono) 0 else if (d.dark) 0x80 else 0x40
        p.shader = RadialGradient(x, y, f, intArrayOf(al(0, vg), al(0, vg), al(0, vg / 5), 0), floatArrayOf(0f, d.ri, d.ri + (1 - d.ri) * 0.45f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(x, y, f, p); p.shader = null
        // Farbbereiche Gelb und Rot am Rand der Skala
        p.style = Paint.Style.STROKE; p.strokeWidth = f * 0.04f
        val o = f * 0.965f; val z0 = RectF(x - o, y - o, x + o, y + o)
        if (!Theme.mono) for (z in d.zones) if (z.color == Dc.RED || z.color == Dc.YELLOW) {
            p.color = if (z.color == Dc.RED) 0xFFE5202A.toInt() else 0xFFF0B400.toInt()
            val a = d.angle(z.from); c.drawArc(z0, a, d.angle(z.to) - a, false, p)
        }
        // Skala
        val ink = if (dark) Dc.WHITE else 0xFF101214.toInt(); val fine = if (dark) 0x99FFFFFF.toInt() else 0xA6101214.toInt()
        val hotC = if (Theme.mono) Dc.WHITE else if (d.dark) 0xFFFF4A50.toInt() else 0xFFE00F1A.toInt()
        val n = d.ticks
        for (i in 0..n) {
            val v = d.tick(i); val a = rad(d.angle(v)); val major = i % d.sub == 0
            val half = !major && d.sub % 2 == 0 && i % (d.sub / 2) == 0
            val hot = d.zones.lastOrNull()?.let { it.color == Dc.RED && it.from > d.min && v >= it.from - 0.001f } ?: false
            val r1 = f * 0.985f; val r2 = r1 - f * (if (major) 0.105f else if (half) 0.07f else 0.045f)
            p.strokeWidth = max(f * (if (major) 0.03f else 0.009f), 1.2f); p.color = if (major || half) ink else fine
            c.drawLine(x + r1 * cos(a).toFloat(), y + r1 * sin(a).toFloat(), x + r2 * cos(a).toFloat(), y + r2 * sin(a).toFloat(), p)
            if (major) {
                val s = d.labels?.getOrNull(i / d.sub) ?: dp.num(v / d.div, if (v == 0f) 0 else d.dec)
                if (s.isNotEmpty()) num(c, s, x + d.rt * f * cos(a).toFloat(), y + d.rt * f * sin(a).toFloat() + d.fs * f * 0.36f, d.fs * f, if (hot) hotC else ink)
            }
        }
        // Mittelscheibe
        shadow(c, x, y, ri, f * 0.05f)
        silver(c, x, y, ri, 105f)
        p.color = Color.BLACK
        p.shader = RadialGradient(x, y - ri * 0.5f, ri * 1.35f, if (dark) 0xFF111111.toInt() else 0xFF23262A.toInt(), 0xFF050607.toInt(), Shader.TileMode.CLAMP)
        c.drawCircle(x, y, ri - max(1.2f, 2.2f * k), p); p.shader = null
        // Lichthof um das helle Blatt
        if (!dark) {
            val rg = f * 1.28f; p.xfermode = add; p.color = Color.WHITE
            p.shader = RadialGradient(x, y, rg, intArrayOf(0, 0, 0x1AFFFFFF, 0), floatArrayOf(0f, 0.43f, 0.69f, 1f), Shader.TileMode.CLAMP)
            c.drawCircle(x, y, rg, p); p.shader = null; p.xfermode = null
        }
    }

    /** Kasten mit abgeschrägten Ecken und Leuchtrand. */
    fun box(c: Canvas, x: Float, y: Float, w: Float, h: Float, cut: Float = 14f) {
        val q = Path().apply { moveTo(x + cut, y); lineTo(x + w - cut, y); lineTo(x + w, y + cut); lineTo(x + w, y + h - cut); lineTo(x + w - cut, y + h); lineTo(x + cut, y + h); lineTo(x, y + h - cut); lineTo(x, y + cut); close() }
        if (Theme.mono) { p.style = Paint.Style.FILL; p.color = 0xFF0B0B0B.toInt(); c.drawPath(q, p); p.style = Paint.Style.STROKE; p.strokeWidth = 1.4f; p.color = 0xFF4E4E4E.toInt(); c.drawPath(q, p); p.style = Paint.Style.FILL; return }
        p.style = Paint.Style.STROKE; p.strokeWidth = 6f; p.color = al(ACC, 0xB0); p.maskFilter = BlurMaskFilter(9f, BlurMaskFilter.Blur.NORMAL); c.drawPath(q, p); p.maskFilter = null
        p.style = Paint.Style.FILL; p.color = Color.BLACK; p.shader = LinearGradient(0f, y, 0f, y + h, 0xFF15181B.toInt(), 0xFF050607.toInt(), Shader.TileMode.CLAMP); c.drawPath(q, p); p.shader = null
        p.style = Paint.Style.STROKE; p.strokeWidth = 2f; p.color = ACC; c.drawPath(q, p); p.style = Paint.Style.FILL
    }
    /** Waagerechte Linie, die zu den Seiten ausläuft. */
    fun fade(c: Canvas, x0: Float, x1: Float, y: Float) {
        p.style = Paint.Style.FILL; p.color = Color.WHITE; p.shader = LinearGradient(x0, 0f, x1, 0f, intArrayOf(al(ACC, 0), ACC, al(ACC, 0)), null, Shader.TileMode.CLAMP); c.drawRect(x0, y, x1, y + 2f, p); p.shader = null
    }
    /** Untere Leiste mit Leuchtkante; [n] Felder, schräge Trenner. */
    fun strip(c: Canvas, n: Int) {
        p.style = Paint.Style.FILL; p.color = 0xDB040506.toInt(); c.drawRect(0f, 614f, 1280f, 720f, p)
        if (Theme.mono) { p.color = 0xFF4E4E4E.toInt(); c.drawRect(0f, 613f, 1280f, 614.5f, p) }
        else { p.color = ACC; p.maskFilter = BlurMaskFilter(9f, BlurMaskFilter.Blur.NORMAL); c.drawRect(0f, 611f, 1280f, 616f, p); p.maskFilter = null; c.drawRect(0f, 612f, 1280f, 615f, p) }
        for (i in 1 until n) { val x = 30f + 1220f / n * i; c.drawPath(Path().apply { moveTo(x + 2, 632f); lineTo(x + 5, 632f); lineTo(x - 2, 682f); lineTo(x - 5, 682f); close() }, p) }
    }

    // ---------- bewegliche Ebene ----------

    private val tailLight = tail(0xFFFFFFFF.toInt(), mix(0xFFFFFFFF.toInt(), ACC, 0.38f), ACC)
    private val tailDark = tail(0xFF000000.toInt(), mix(0xFF000000.toInt(), ACC, 0.32f), mix(0xFF000000.toInt(), ACC, 0.8f))
    private fun tail(a: Int, b: Int, e: Int) = SweepGradient(0f, 0f, intArrayOf(a, a, b, e), floatArrayOf(0f, 0.45f, 0.86f, 1f))
    private val tp = Paint().apply { style = Paint.Style.STROKE }
    private val multiply = PorterDuffXfermode(PorterDuff.Mode.MULTIPLY)
    private val rc = RectF()

    fun live(c: Canvas, d: Dial, v: Float) {
        if (v.isNaN()) return   // kein Wert: kein Zeiger
        if (Theme.mono) { c.save(); c.translate(d.x, d.y); c.rotate(d.angle(v)); p.style = Paint.Style.FILL; p.color = 0x90000000.toInt(); c.drawPath(d.glowPath, p); p.color = Dc.WHITE; c.drawPath(d.needlePath, p); c.restore(); return }
        val f = d.f; val ri = f * d.ri
        val zero = d.angle(if (d.min < 0f) 0f else d.min); val a = d.angle(v); val back = a < zero; val span = abs(a - zero)
        c.save(); c.translate(d.x, d.y); c.rotate(a); if (back) c.scale(1f, -1f)
        // Schweif: auf hellem Blatt malnehmen, auf dunklem dazuzählen – so bleiben die Ziffern lesbar
        if (span > 0.5f) {
            val m = (f + ri) / 2; rc.set(-m, -m, m, m)
            tp.strokeWidth = f - ri; tp.shader = if (d.dark) tailDark else tailLight; tp.xfermode = if (d.dark) add else multiply
            c.drawArc(rc, -span, span, false, tp)
        }
        p.style = Paint.Style.FILL; p.color = al(ACC, 0x55); c.drawPath(d.glowPath, p); p.color = ACC; c.drawPath(d.needlePath, p)
        c.restore()
        // Leuchtpunkte vom Nullpunkt bis zum Wert
        if (d.leds > 0) {
            val n = d.leds - 1; val t0 = (min(a, zero) - d.a0) / d.sweep * n; val t1 = (max(a, zero) - d.a0) / d.sweep * n
            var i = ceil(t0 - 0.001f).toInt().coerceAtLeast(0); val end = floor(t1 + 0.001f).toInt().coerceAtMost(n)
            while (i <= end) {
                val col = d.ledColor(i); var j = i
                while (j < end && d.ledColor(j + 1) == col) j++
                val cnt = (j - i + 1) * 4
                lp.strokeWidth = d.ledW * 1.5f; lp.color = al(col, 0x50); c.drawLines(d.ledGlow, i * 4, cnt, lp)
                lp.strokeWidth = d.ledW; lp.color = col; c.drawLines(d.ledLines, i * 4, cnt, lp)
                lp.strokeWidth = d.ledW * 0.4f; lp.color = 0xB0FFFFFF.toInt(); c.drawLines(d.ledCore, i * 4, cnt, lp)
                i = j + 1
            }
        }
    }
    companion object {
        fun mix(a: Int, b: Int, t: Float) = Color.rgb((Color.red(a) + (Color.red(b) - Color.red(a)) * t).toInt(), (Color.green(a) + (Color.green(b) - Color.green(a)) * t).toInt(), (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).toInt())
        /** LED-Farbe eines Messwerts nach seinen Farbbereichen; ohne Bereiche die Leitfarbe. */
        fun led(zones: List<Zone>, v: Float): Int = if (zones.isEmpty()) ACC else when (zones.firstOrNull { v >= it.from && v < it.to }?.color) { Dc.GREEN -> LG; Dc.YELLOW -> LY; Dc.RED -> LR; else -> LW }
        val RPM = listOf(Zone(0f, 2500f, Dc.GREEN), Zone(2500f, 4300f, Dc.YELLOW), Zone(4300f, 9999f, Dc.RED))
    }
}

/** Kleiner Hilux auf der Fahrbahn; Neigung zur Deutlichkeit doppelt so steil gezeichnet. */
class SlopeArt {
    private val bmp: Bitmap by lazy { truck() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val road = Path()
    private val rc = RectF()
    fun draw(c: Canvas, x: Float, y: Float, w: Float, h: Float, pct: Float, tw: Float) {
        val a = (atan(pct / 100.0) * 2).toFloat(); val mx = x + w / 2; val my = y + h * 0.72f; val q = tan(a) * w / 2
        c.save(); c.clipRect(x, y, x + w, y + h)
        road.reset(); road.moveTo(x, my + q); road.lineTo(x + w, my - q); road.lineTo(x + w, y + h + 60); road.lineTo(x, y + h + 60); road.close()
        p.style = Paint.Style.FILL; p.color = 0x24808080; c.drawPath(road, p)
        p.strokeWidth = 1.5f; p.color = 0x55FFFFFF; c.drawLine(x, my, x + w, my, p)
        p.strokeWidth = 2.2f; p.color = ACC; c.drawLine(x, my + q, x + w, my - q, p)
        c.translate(mx, my - 1); c.rotate(-Math.toDegrees(a.toDouble()).toFloat()); val k = tw / 220f
        rc.set(-110f * k, -80f * k, 110f * k, 0f); p.color = Color.WHITE; c.drawBitmap(bmp, null, rc, p); c.restore()
    }

    /** Hilux Vigo Double Cab von der Seite, fährt nach rechts. */
    private fun truck(): Bitmap {
        val b = Bitmap.createBitmap(220, 80, Bitmap.Config.ARGB_8888); val g = Canvas(b); g.translate(110f, 80f)
        val q = Paint(Paint.ANTI_ALIAS_FLAG); q.color = 0xFF0C0C0C.toInt(); g.drawRect(-92f, -24f, 93f, -13f, q)
        val body = Path().apply {
            moveTo(-104f, -21f); lineTo(-105f, -46f); quadTo(-105f, -49f, -101f, -49f); lineTo(-40f, -50f); lineTo(-33f, -68f); quadTo(-31f, -72f, -25f, -73f); quadTo(-2f, -76f, 14f, -73f); quadTo(19f, -72f, 23f, -69f); lineTo(49f, -51f)
            lineTo(56f, -51.5f); lineTo(60f, -55f); lineTo(73f, -53.5f); lineTo(75f, -50.5f); lineTo(92f, -48.5f); quadTo(101f, -47f, 103f, -41f); lineTo(104.5f, -31f); lineTo(107f, -29f); lineTo(107f, -20f); quadTo(105f, -14f, 99f, -13.5f)
            lineTo(88.5f, -13.5f); arcTo(RectF(49.5f, -34.5f, 88.5f, 4.5f), 4f, -192f); lineTo(49f, -11.5f); lineTo(-34f, -11.5f); arcTo(RectF(-73.5f, -34.5f, -34.5f, 4.5f), 8f, -192f); lineTo(-98f, -16f); close() }
        q.shader = LinearGradient(0f, -76f, 0f, -10f, intArrayOf(0xFFEFE6D2.toInt(), 0xFFC9B995.toInt(), 0xFF8D7D5C.toInt()), null, Shader.TileMode.CLAMP); g.drawPath(body, q); q.shader = null
        q.color = 0xFF14181C.toInt()
        g.drawPath(Path().apply { moveTo(-32f, -51.5f); lineTo(-26.5f, -66f); quadTo(-25f, -69f, -21f, -69f); lineTo(-7f, -70f); lineTo(-7f, -51.5f); close(); moveTo(-3f, -51.5f); lineTo(-3f, -70f); lineTo(11f, -69.3f); quadTo(15f, -69f, 18f, -66.5f); lineTo(38f, -51.5f); close() }, q)
        q.style = Paint.Style.STROKE; q.strokeWidth = 1.2f; q.color = 0x66000000
        g.drawPath(Path().apply { moveTo(-40f, -50f); lineTo(-37f, -13f); moveTo(-5f, -51f); lineTo(-5f, -13f); moveTo(40f, -50f); quadTo(46f, -36f, 44f, -13f); moveTo(-104f, -38f); lineTo(98f, -38f) }, q)
        q.style = Paint.Style.FILL; q.color = 0xFFEEEEEE.toInt(); g.drawRect(-16f, -44f, -8f, -41.4f, q); g.drawRect(19f, -44f, 27f, -41.4f, q); g.drawRoundRect(33f, -57f, 41f, -50f, 2f, 2f, q)
        q.color = 0xFF0C0C0C.toInt(); g.drawRect(-32f, -12.5f, 47f, -9.5f, q)
        q.color = 0xFFFFF6C8.toInt(); g.drawPath(Path().apply { moveTo(86f, -46f); lineTo(98f, -45.5f); quadTo(102f, -43f, 103.3f, -36f); lineTo(93f, -37f); close() }, q)
        q.color = 0xFFE2131B.toInt(); g.drawRect(-105f, -47f, -100f, -32f, q)
        for (w in floatArrayOf(-54f, 69f)) {
            q.color = 0xFF0C0C0C.toInt(); g.drawCircle(w, -15f, 15f, q); q.color = 0xFF7A6F60.toInt(); g.drawCircle(w, -15f, 9.5f, q); q.color = 0xFF0C0C0C.toInt(); q.strokeWidth = 2f
            for (i in 0..5) { val z = i * Math.PI / 3; g.drawLine(w + 2 * cos(z).toFloat(), -15 + 2 * sin(z).toFloat(), w + 9 * cos(z).toFloat(), -15 + 9 * sin(z).toFloat(), q) }
        }
        return b
    }
}
