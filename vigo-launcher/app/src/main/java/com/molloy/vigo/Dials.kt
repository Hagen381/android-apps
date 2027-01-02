package com.molloy.vigo

import android.app.Activity
import android.content.Context
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.*

/**
 * Analoger Stil „Sport“ (Wunsch Hagen 23.12.2026): schwarze Zifferblätter, Chromringe, weiße Skalen, rote Zeiger.
 * Gezeichnet wird in einem gedachten Feld von 1280 × 720 Punkten.
 */
object Dc {
    const val RED = 0xFFE2131B.toInt()
    const val RED_HI = 0xFFFF3A3F.toInt()
    const val GREEN = 0xFF35A853.toInt()
    const val YELLOW = 0xFFF2B632.toInt()
    const val WHITE = 0xFFFFFFFF.toInt()
    const val SUB = 0xFFC9C9C9.toInt()
    const val DIM = 0xFFB0B0B0.toInt()
}

class Zone(val from: Float, val to: Float, val color: Int)

/** Skala mit ungleichen Schritten: Die Werte [m] stehen in gleichem Abstand, dazwischen wird geradlinig geteilt. */
class Marks(vararg val m: Float) {
    private val n = m.size - 1
    fun f(v: Float): Float { if (v.isNaN()) return v; if (v <= m[0]) return 0f; if (v >= m[n]) return 1f; var i = 0; while (v >= m[i + 1]) i++; return (i + (v - m[i]) / (m[i + 1] - m[i])) / n }
    fun at(q: Float): Float { val x = q.coerceIn(0f, 1f) * n; val i = x.toInt().coerceAtMost(n - 1); return m[i] + (m[i + 1] - m[i]) * (x - i) }
    fun ticks(sub: Int) = n * sub
}

/** Eine Rundanzeige: Lage, Skala und Farbbereiche. */
class Dial(
    val x: Float, val y: Float, val r: Float,
    val min: Float, val max: Float, val step: Float, val sub: Int,
    val zones: List<Zone> = emptyList(),
    val labels: List<String>? = null,
    val div: Float = 1f, val dec: Int = 0,
    val a0: Float = 135f, val sweep: Float = 270f,
    val fs: Float = 0.13f, val rt: Float = 0.68f, val bezel: Float = 0.055f,
    val leds: Int = 0, val ri: Float = 0.55f, val dark: Boolean = false, val marks: Marks? = null,
) {
    val f = r - r * bezel
    fun angle(v: Float) = a0 + sweep * (marks?.f(v) ?: ((v - min) / (max - min)).coerceIn(0f, 1f))
    /** Zahl der Teilstriche und Wert des Teilstrichs [i]. */
    val ticks get() = marks?.ticks(sub) ?: ((max - min) / step * sub).roundToInt()
    fun tick(i: Int) = marks?.at(i.toFloat() / ticks) ?: (min + i * step / sub)
    fun colorOf(v: Float): Int = zones.firstOrNull { v >= it.from && v < it.to }?.color ?: 0

    // LED-Ring (Led.kt): einmal berechnet, damit pro Bild nichts gerechnet werden muss
    var ledZones: List<Zone> = zones
    /** Eigene Farbbereiche für die schwache Unterlegung in Schwarz-Weiß. */
    var wash: List<Zone>? = null
    val ledW: Float by lazy { minOf(r * 0.0351f, (Math.toRadians(sweep.toDouble()) * r * 0.95 / maxOf(leds - 1, 1) * 0.62).toFloat()) }
    private val ledCols by lazy { IntArray(leds) { LedPainter.led(ledZones, marks?.at(it / (leds - 1f)) ?: (min + (max - min) * it / (leds - 1))) } }
    fun ledColor(i: Int) = ledCols[i]
    private fun ring(a: Float, b: Float): FloatArray {
        val q = FloatArray(leds * 4)
        for (i in 0 until leds) {
            val w = Math.toRadians((a0 + sweep * i / (leds - 1)).toDouble()); val c = cos(w).toFloat(); val s = sin(w).toFloat()
            q[i * 4] = x + a * r * c; q[i * 4 + 1] = y + a * r * s; q[i * 4 + 2] = x + b * r * c; q[i * 4 + 3] = y + b * r * s
        }
        return q
    }
    val ledLines by lazy { ring(0.928f, 0.977f) }
    val ledGlow by lazy { ring(0.914f, 0.991f) }
    val ledCore by lazy { ring(0.940f, 0.966f) }
    private fun hand(w: Float) = Path().apply { val i = f * ri - 2f; moveTo(i, -f * 0.022f * w); lineTo(f * 0.965f, -f * 0.008f * w); lineTo(f * 0.965f, f * 0.008f * w); lineTo(i, f * 0.022f * w); close() }
    val needlePath by lazy { hand(1f) }
    val glowPath by lazy { hand(2.4f) }
}

/** Zeichenwerkzeug für beide Seiten. */
class DialPainter(ctx: Context) {
    private val semi = ctx.exo(true)
    val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = semi }
    private val path = Path()
    private fun rad(a: Float) = Math.toRadians(a.toDouble())

    fun text(c: Canvas, s: String, x: Float, y: Float, size: Float, color: Int, al: Paint.Align = Paint.Align.CENTER, bold: Boolean = false, maxW: Float = 0f) {
        tp.textAlign = al; tp.color = color; tp.isFakeBoldText = bold; tp.textSize = size
        if (maxW > 0f) { val w = tp.measureText(s); if (w > maxW) tp.textSize = size * maxW / w }
        c.drawText(s, x, y, tp)
    }
    fun width(s: String, size: Float): Float { tp.textSize = size; tp.isFakeBoldText = false; return tp.measureText(s) }

    /** Text auf höchstens zwei Zeilen; was nicht passt, wird gekürzt. */
    fun twoLines(c: Canvas, s: String, x: Float, y: Float, size: Float, color: Int, maxW: Float) {
        val words = s.split(' '); var a = ""; var i = 0
        while (i < words.size && (a.isEmpty() || width("$a ${words[i]}", size) <= maxW)) { a = (a + " " + words[i]).trim(); i++ }
        text(c, a, x, y, size, color, Paint.Align.LEFT, maxW = maxW)
        var b = words.drop(i).joinToString(" ")
        if (b.isEmpty()) return
        if (width(b, size) > maxW) { while (b.length > 1 && width("$b…", size) > maxW) b = b.dropLast(1); b = b.trim() + "…" }
        text(c, b, x, y + size * 1.2f, size, color, Paint.Align.LEFT)
    }

    /** Mittiger Text auf höchstens zwei Zeilen; der Umbruch wird nur bei geändertem Text neu berechnet. */
    fun center2(c: Canvas, s: String, x: Float, y: Float, size: Float, color: Int, maxW: Float) {
        if (s != cKey) {
            val words = s.split(' '); var a = ""; var i = 0
            while (i < words.size && (a.isEmpty() || width("$a ${words[i]}", size) <= maxW)) { a = (a + " " + words[i]).trim(); i++ }
            var b = words.drop(i).joinToString(" ")
            if (width(b, size) > maxW) { while (b.length > 1 && width("$b…", size) > maxW) b = b.dropLast(1); b = b.trim() + "…" }
            cKey = s; cA = a; cB = b
        }
        text(c, cA, x, y, size, color, maxW = maxW); if (cB.isNotEmpty()) text(c, cB, x, y + size * 1.25f, size, color)
    }
    private var cKey: String? = null; private var cA = ""; private var cB = ""

    /** Fließtext mit Umbruch. */
    fun para(c: Canvas, s: String, x: Float, y: Float, size: Float, color: Int, maxW: Float, lines: Int) {
        var a = ""; var k = 0
        for (w in s.split(' ')) {
            if (a.isNotEmpty() && width("$a $w", size) > maxW) { text(c, a, x, y + k * size * 1.45f, size, color, Paint.Align.LEFT); a = w; if (++k >= lines) return }
            else a = if (a.isEmpty()) w else "$a $w"
        }
        text(c, a, x, y + k * size * 1.45f, size, color, Paint.Align.LEFT)
    }

    fun box(c: Canvas, x: Float, y: Float, w: Float, h: Float, top: Int = 0xE01E1E21.toInt(), bottom: Int = 0xEB080809.toInt(), line: Int = 0xFF5C5C60.toInt()) {
        val r = RectF(x, y, x + w, y + h)
        p.style = Paint.Style.FILL
        p.shader = LinearGradient(0f, y, 0f, y + h, top, bottom, Shader.TileMode.CLAMP)
        c.drawRoundRect(r, 12f, 12f, p); p.shader = null
        p.style = Paint.Style.STROKE; p.strokeWidth = 1.5f; p.color = line
        c.drawRoundRect(r, 12f, 12f, p); p.style = Paint.Style.FILL
    }

    /** Zifferblatt mit Chromring, Skala und Glas – nur für die feste Ebene (Bitmap). */
    fun face(c: Canvas, d: Dial) {
        val x = d.x; val y = d.y; val r = d.r; val f = d.f; val w = r - f
        p.style = Paint.Style.FILL
        p.color = 0xD0000000.toInt(); p.maskFilter = BlurMaskFilter(r * 0.12f, BlurMaskFilter.Blur.NORMAL)
        c.drawCircle(x, y + r * 0.05f, r, p); p.maskFilter = null
        p.color = Color.BLACK
        p.shader = SweepGradient(x, y, intArrayOf(0xFFFFFFFF.toInt(), 0xFF777777.toInt(), 0xFFE8E8E8.toInt(), 0xFF444444.toInt(), 0xFFDDDDDD.toInt(), 0xFF666666.toInt(), 0xFFFFFFFF.toInt()), null)
            .apply { setLocalMatrix(Matrix().apply { setRotate(-60f, x, y) }) }
        c.drawCircle(x, y, r, p); p.shader = null
        p.color = 0x8C000000.toInt(); c.drawCircle(x, y, r - w * 0.62f, p)
        p.color = Color.BLACK; c.drawCircle(x, y, f, p)
        p.shader = RadialGradient(x, y - f * 0.2f, f * 1.15f, 0xFF262629.toInt(), 0xFF060607.toInt(), Shader.TileMode.CLAMP)
        c.drawCircle(x, y, f, p); p.shader = null
        // Farbbereiche
        p.style = Paint.Style.STROKE; p.strokeWidth = f * 0.05f
        val o = RectF(x - f * 0.93f, y - f * 0.93f, x + f * 0.93f, y + f * 0.93f)
        for (z in d.zones) { p.color = z.color; val a = d.angle(z.from); c.drawArc(o, a, d.angle(z.to) - a, false, p) }
        // Skala
        val n = d.ticks
        for (i in 0..n) {
            val v = d.tick(i)
            val a = rad(d.angle(v)); val major = i % d.sub == 0
            val half = !major && d.sub % 2 == 0 && i % (d.sub / 2) == 0
            val hot = d.zones.lastOrNull()?.let { it.color == Dc.RED && d.zones.size == 1 && v >= it.from - 0.001f && v <= it.to + 0.001f } ?: false
            val ro = f * 0.95f; val ri = f * (if (major) 0.82f else if (half) 0.86f else 0.895f)
            p.strokeWidth = f * (if (major) 0.022f else 0.009f)
            p.color = if (hot) Dc.RED_HI else if (major) Dc.WHITE else 0xFFCFCFCF.toInt()
            c.drawLine(x + ro * cos(a).toFloat(), y + ro * sin(a).toFloat(), x + ri * cos(a).toFloat(), y + ri * sin(a).toFloat(), p)
            if (major) {
                val s = d.labels?.getOrNull(i / d.sub) ?: num(v / d.div, if (v == 0f) 0 else d.dec)
                if (s.isNotEmpty()) text(c, s, x + d.rt * f * cos(a).toFloat(), y + d.rt * f * sin(a).toFloat() + d.fs * f * 0.36f, d.fs * f, if (hot) Dc.RED_HI else Dc.WHITE)
            }
        }
        // Glasreflex
        p.style = Paint.Style.FILL
        c.save(); path.reset(); path.addCircle(x, y, f, Path.Direction.CW); c.clipPath(path)
        p.shader = LinearGradient(0f, y - f, 0f, y, 0x21FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP)
        c.rotate(-14f, x, y)
        c.drawOval(RectF(x - f * 1.2f, y - f * 1.24f, x + f * 0.9f, y), p); p.shader = null
        c.restore()
    }

    /** Roter Zeiger mit versetztem Schatten (ohne Weichzeichner, damit das Radio flüssig bleibt). */
    fun needle(c: Canvas, d: Dial, v: Float) {
        val f = d.f; val a = d.angle(v); val l = f * 0.86f; val b = f * 0.22f; val w = max(f * 0.028f, 1.8f)
        p.style = Paint.Style.FILL
        for (k in 0..2) {
            c.save()
            if (k == 0) c.translate(f * 0.02f, f * 0.035f)
            c.translate(d.x, d.y); c.rotate(a)
            path.reset()
            val lo = if (k == 2) 0f else -1f
            path.moveTo(-b, w * 1.3f * lo); path.lineTo(l * 0.96f, w * 0.28f * lo); path.lineTo(l, 0f)
            path.lineTo(l * 0.96f, w * 0.28f); path.lineTo(-b, w * 1.3f); path.close()
            p.color = when (k) { 0 -> 0x80000000.toInt(); 1 -> 0xFFFF3036.toInt(); else -> 0xFFB80C12.toInt() }
            c.drawPath(path, p); c.restore()
        }
        p.color = 0xFF0C0C0C.toInt(); c.drawCircle(d.x, d.y, f * 0.095f, p)
        p.color = 0xFF2E2E30.toInt(); c.drawCircle(d.x - f * 0.012f, d.y - f * 0.016f, f * 0.07f, p)
        p.color = 0xFF48484A.toInt(); c.drawCircle(d.x - f * 0.025f, d.y - f * 0.03f, f * 0.03f, p)
    }

    /** Mechanisches Zählwerk; die letzte Rolle ist rot (Zehntel). */
    fun drum(c: Canvas, x: Float, y: Float, s: String, h: Float) {
        val w = h * 0.68f; val x0 = x - w * s.length / 2
        p.style = Paint.Style.FILL; p.color = Color.BLACK; c.drawRect(x0 - 3, y - 3, x0 + w * s.length + 3, y + h + 3, p)
        s.forEachIndexed { i, ch ->
            p.color = if (i == s.length - 1) 0xFFC3161C.toInt() else 0xFF1A1A1A.toInt()
            c.drawRect(x0 + i * w + 0.7f, y, x0 + (i + 1) * w - 0.7f, y + h, p)
            text(c, ch.toString(), x0 + i * w + w / 2, y + h * 0.79f, h * 0.8f, 0xFFF4F4F0.toInt())
        }
        p.shader = LinearGradient(0f, y, 0f, y + h, intArrayOf(0xB0000000.toInt(), 0x12FFFFFF, 0x0EFFFFFF, 0xB8000000.toInt()), floatArrayOf(0f, 0.3f, 0.6f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(x0, y, x0 + w * s.length, y + h, p); p.shader = null
    }

    /** Drehzahl auf Zehner gerundet. */
    fun tens(v: Float) = if (v.isNaN()) "–" else "${v.toInt() / 10 * 10}"
    fun num(v: Float, dec: Int): String = if (v.isNaN()) "–" else String.format(java.util.Locale.GERMANY, "%.${dec}f", v).let { if (it.trimStart('-').all { ch -> ch == '0' || ch == ',' }) it.trimStart('-') else it }.replace('-', '−')
}

/** Seite mit fester Ebene (einmal als Bild gezeichnet) und beweglicher Ebene (Zeiger, Zahlen). */
abstract class DialPage(ctx: Context) : View(ctx) {
    protected val dp = DialPainter(ctx)
    private var base: Bitmap? = null
    /** Feste Ebene neu zeichnen (anderes Manometer). */
    fun redrawBase() { base?.recycle(); base = null; invalidate() }
    protected val led = LedPainter(ctx, dp)
    /** LED-Seiten malen ihren Hintergrund selbst (Karbon statt Toyota-Bild). */
    protected open val carbon = false
    protected abstract fun drawBase(c: Canvas)
    protected abstract fun drawLive(c: Canvas)

    /** Gedachtes Feld, in dem gezeichnet wird. */
    protected open val fieldW = 1280f
    protected open val fieldH = 720f
    private fun virtual(c: Canvas) { c.scale(width / fieldW, height / fieldH) }

    private var rev = Obd.rev
    override fun onDraw(c: Canvas) {
        if (width == 0 || height == 0) return
        if (rev != Obd.rev) { rev = Obd.rev; base?.recycle(); base = null }   // Adapter gesteckt oder gezogen, Codes gelesen
        val b = base?.takeIf { it.width == width && it.height == height } ?: Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
            base?.recycle(); base = it
            val bc = Canvas(it)
            if (!carbon) {
                GrillBg(context, 0.5f, true).apply { setBounds(0, 0, width, height) }.draw(bc)
                bc.drawColor(0x40000000)   // Toyota-Bild ganz dezent
            }
            virtual(bc); drawBase(bc)
        }
        c.drawBitmap(b, 0f, 0f, null)
        c.save(); virtual(c); drawLive(c); c.restore()
    }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); base?.recycle(); base = null }

    /** Zeiger laufen weich auf den neuen Wert zu; Bildabstand [frameMs]. */
    private val target = HashMap<String, Float>()
    private val shown = HashMap<String, Float>()
    private var running = false
    protected open val frameMs = 40L
    /** Gerade Bewegung bis zum nächsten Messwert statt schnellem Nachlaufen: wirkt bei einem Wert je Sekunde ruhiger. */
    protected open val ramp = false
    /** Läuft ständig weiter (drehendes Zahnrad); nur solange die Seite zu sehen ist. */
    var play = false
        set(x) { field = x; if (x) wake() }
    /** Vor jedem Bild, solange die Seite läuft. */
    protected open fun onFrame() {}
    private class Ramp(var from: Float, var to: Float, var t0: Long, var ms: Long)
    private val ramps = HashMap<String, Ramp>()
    private fun wake() { if (!running) { running = true; postDelayed(step, frameMs) } }
    fun value(key: String, v: Float) {
        if (ramp) {
            val t = android.os.SystemClock.elapsedRealtime(); val r = ramps[key]
            if (r == null) { ramps[key] = Ramp(v, v, t, 1); shown[key] = v }
            else if (r.to != v) { r.ms = (t - r.t0).coerceIn(50, 700); r.from = shown[key] ?: v; if (r.from.isNaN() || v.isNaN()) { r.from = v; shown[key] = v }; r.to = v; r.t0 = t }
        } else { target[key] = v; if (key !in shown) shown[key] = v }
        wake()
    }
    protected fun v(key: String) = shown[key] ?: 0f
    private val step = object : Runnable {
        override fun run() {
            var more = play
            if (play) onFrame()
            if (ramp) { val now = android.os.SystemClock.elapsedRealtime()
                for ((k, r) in ramps) { val f = (now - r.t0).toFloat() / r.ms; if (f < 1f) { shown[k] = r.from + (r.to - r.from) * f; more = true } else shown[k] = r.to } }
            for ((k, t) in target) {
                val s = shown[k] ?: t; val diff = t - s
                if (abs(diff) > max(abs(t) * 0.002f, 0.004f)) { shown[k] = s + diff * 0.22f; more = true } else shown[k] = t
            }
            invalidate()
            running = more
            if (more && isAttachedToWindow) postDelayed(this, frameMs) else running = false
        }
    }
}

/** Knopf über der gezeichneten Seite (Lage im gedachten Feld 1280 × 720). */
fun Activity.pageRoot(page: DialPage): FrameLayout = SwipeFrame(this).apply { setBackgroundColor(Color.BLACK); addView(page, FrameLayout.LayoutParams(-1, -1)) }

fun Activity.place(root: FrameLayout, v: View, x: Int, y: Int, w: Int, h: Int) {
    val m = resources.displayMetrics
    val sx = m.widthPixels / 1280f; val sy = m.heightPixels / 720f
    root.addView(v, FrameLayout.LayoutParams((w * sx).toInt(), (h * sy).toInt()).apply { leftMargin = (x * sx).toInt(); topMargin = (y * sy).toInt() })
}

private fun Context.sportPlate() = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xE02A2A2E.toInt(), 0xEB0C0C0D.toInt())).apply {
    cornerRadius = dpf(12f); setStroke(dp(1), 0xFF77777B.toInt())
}

/** Knopfhintergrund; [on] = eingeschaltet (rot). */
fun Context.plate(on: Boolean): GradientDrawable = if (!on) sportPlate() else GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, if (Theme.mono) intArrayOf(0xFF6A6A6A.toInt(), 0xFF383838.toInt()) else intArrayOf(tc(0xFFD8141C.toInt()), tc(0xFF96090F.toInt()))).apply {
    cornerRadius = dpf(12f); setStroke(dp(1), Color.WHITE)
}

/** Hauptknopf einer Seite: in Schwarz-Weiß hell mit schwarzer Schrift, sonst in der Themenfarbe. */
fun TextView.main() { background = context.plate(true); if (Theme.mono) { (background as GradientDrawable).setColors(intArrayOf(0xFFF2F2F2.toInt(), 0xFFD2D2D2.toInt())); setTextColor(Color.BLACK) } }

/** Handyanzeige oben rechts auf den gezeichneten Seiten. */
fun Activity.placeBadge(root: FrameLayout) = place(root, PhoneBadge(this, Color.WHITE), 1064, 12, 190, 46)

fun Activity.whiteHome(): ImageView = ImageView(this).apply {
    setImageResource(R.drawable.ic_home); setColorFilter(Color.WHITE); scaleType = ImageView.ScaleType.FIT_CENTER
    val q = dp(9); setPadding(q, q, q, q); background = sportPlate(); contentDescription = "Startbildschirm"
    isClickable = true; setOnClickListener { goHome() }
}

private fun Activity.goHome() {
    startActivity(android.content.Intent(this, MainActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP))
    finish()
}

fun Activity.plateButton(s: String, onClick: () -> Unit): TextView = TextView(this).apply {
    text = s; textSize = 17f; typeface = exo(true); setTextColor(Color.WHITE); gravity = Gravity.CENTER; setSingleLine(true)
    background = sportPlate(); isClickable = true; setOnClickListener { onClick() }
}

/** Umschalter der Fahrzeug-Seiten; [sel] = gezeigte Seite, Tippen auf eine andere ruft [onPick] mit ihrer Nummer. */
fun Context.vehicleTabs(sel: Int, onPick: (Int) -> Unit) = segTabs(listOf("Tacho", "Telemetrie", "Tank", "Motor", "Spitzen"), sel, onPick)
fun Context.segTabs(names: List<String>, sel: Int, onPick: (Int) -> Unit): LinearLayout = LinearLayout(this).apply {
    val q = dp(3); setPadding(q, q, q, q); background = sportPlate()
    names.forEachIndexed { i, s ->
        addView(TextView(context).apply {
            text = s; textSize = 17f; typeface = exo(true); gravity = Gravity.CENTER; setSingleLine(true)
            if (i == sel) { setTextColor(if (Theme.mono) Color.BLACK else Color.WHITE); background = plate(true).apply { if (Theme.mono) setColors(intArrayOf(0xFFF2F2F2.toInt(), 0xFFCFCFCF.toInt())); cornerRadius = dpf(9f); setStroke(0, 0) } }
            else { setTextColor(0xFFC8C8CC.toInt()); background = tapArea(9f); isClickable = true; setOnClickListener { onPick(i) } }
        }, LinearLayout.LayoutParams(0, -1, 1f))
    }
}
/**
 * Seitenrahmen, der waagerechtes Wischen erkennt: +1 = nach links gewischt (nächste Seite), -1 = nach rechts.
 * Sobald es ein Wischen ist, bekommt das Feld unter dem Finger einen Abbruch und öffnet sich nicht.
 */
class SwipeFrame(c: Context) : FrameLayout(c) {
    var onSwipe: ((Int) -> Unit)? = null
    private var x0 = 0f; private var y0 = 0f
    private var watch = false; private var done = false
    override fun dispatchTouchEvent(e: android.view.MotionEvent): Boolean {
        val f = onSwipe ?: return super.dispatchTouchEvent(e)
        when (e.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> { x0 = e.x; y0 = e.y; watch = true; done = false }
            android.view.MotionEvent.ACTION_POINTER_DOWN -> watch = false
            android.view.MotionEvent.ACTION_MOVE, android.view.MotionEvent.ACTION_UP -> if (watch) {
                val dx = e.x - x0; val dy = kotlin.math.abs(e.y - y0)
                if (kotlin.math.abs(dx) > width * 0.08f && kotlin.math.abs(dx) > 1.7f * dy) {
                    watch = false; done = true
                    val stop = android.view.MotionEvent.obtain(e).apply { action = android.view.MotionEvent.ACTION_CANCEL }
                    super.dispatchTouchEvent(stop); stop.recycle()
                    f(if (dx < 0) 1 else -1)
                }
            }
        }
        if (done) return true
        super.dispatchTouchEvent(e); return true
    }
}

/** Lage des Umschalters: neben dem Haus, auf allen Seiten gleich. Wischen blättert reihum durch dieselben Seiten. */
fun Activity.placeTabs(root: FrameLayout, sel: Int) {
    place(root, vehicleTabs(sel) { openTab(sel, it) }, 100, 12, 490, 46)
    var last = 0L
    (root as? SwipeFrame)?.onSwipe = { d ->
        // Bis die neue Seite steht, zählt ein zweites Wischen nicht
        val t = android.os.SystemClock.uptimeMillis()
        if (!isFinishing && (last == 0L || t - last > 700)) { last = t; openTab(sel, (sel + d + 5) % 5, d) }
    }
}
private fun Activity.openTab(sel: Int, i: Int, dir: Int = 0) {
    // Der Tacho bleibt als unterste Seite offen, die anderen wechseln sich darüber ab
    if (i != 0) startActivity(android.content.Intent(this, arrayOf(TachoActivity::class.java, TelemetryActivity::class.java, TankActivity::class.java, MotorActivity::class.java, PeakActivity::class.java)[i]).addFlags(android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP))
    if (sel != 0) finish()
    when (dir) { 1 -> overridePendingTransition(R.anim.in_right, R.anim.out_left); -1 -> overridePendingTransition(R.anim.in_left, R.anim.out_right); else -> overridePendingTransition(0, 0) }
}

/** Knopf ohne Kasten für die LED-Seiten. */
fun Activity.flatButton(s: String, onClick: () -> Unit): TextView = plateButton(s, onClick).apply { background = tapArea(12f) }
/** Unsichtbare Fläche, die beim Antippen aufleuchtet. */
fun Context.tapArea(radius: Float) = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x80FFFFFF.toInt()), null, GradientDrawable().apply { cornerRadius = dpf(radius); setColor(Color.WHITE) })
fun Activity.tapBox(root: FrameLayout, x: Int, y: Int, w: Int, h: Int, title: String, onClick: () -> Unit) =
    place(root, View(this).apply { background = tapArea(12f); contentDescription = title; isClickable = true; setOnClickListener { postDelayed({ if (!isFinishing) onClick() }, 120) } }, x, y, w, h)
