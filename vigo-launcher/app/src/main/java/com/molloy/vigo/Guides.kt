package com.molloy.vigo

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs

/** Einstellungen der Hilfslinien. Punkte als Anteil der Bildschirmbreite/-höhe. */
class GuideCfg(ctx: Context) {
    private val sp = ctx.getSharedPreferences("guides", Context.MODE_PRIVATE)
    var enabled: Boolean
        get() = sp.getBoolean("enabled", true)
        set(v) = sp.edit().putBoolean("enabled", v).apply()
    var calibrateNext: Boolean
        get() = sp.getBoolean("calibNext", false)
        set(v) = sp.edit().putBoolean("calibNext", v).apply()
    var widthCm: Int
        get() = sp.getInt("widthCm", 167)
        set(v) = sp.edit().putInt("widthCm", v).apply()
    val calibrated: Boolean get() = sp.contains("p0x")

    /** Reihenfolge: links 1 m, rechts 1 m, links 2 m, rechts 2 m. */
    fun points(): Array<PointF> {
        val def = arrayOf(PointF(0.33f, 0.66f), PointF(0.70f, 0.66f), PointF(0.40f, 0.50f), PointF(0.62f, 0.50f))
        return Array(4) { i -> PointF(sp.getFloat("p${i}x", def[i].x), sp.getFloat("p${i}y", def[i].y)) }
    }

    fun savePoints(p: Array<PointF>) {
        val e = sp.edit()
        p.forEachIndexed { i, pt -> e.putFloat("p${i}x", pt.x).putFloat("p${i}y", pt.y) }
        e.apply()
    }

    fun reset() {
        val e = sp.edit()
        for (i in 0..3) e.remove("p${i}x").remove("p${i}y")
        e.apply()
    }
}

/** Projektive Abbildung Boden (Meter) → Bildschirm (Pixel) aus 4 Punktpaaren. */
object Homography {
    fun solve(src: Array<PointF>, dst: Array<PointF>): DoubleArray? {
        val a = Array(8) { DoubleArray(9) }
        for (i in 0..3) {
            val x = src[i].x.toDouble(); val y = src[i].y.toDouble()
            val u = dst[i].x.toDouble(); val v = dst[i].y.toDouble()
            a[2 * i] = doubleArrayOf(x, y, 1.0, 0.0, 0.0, 0.0, -u * x, -u * y, u)
            a[2 * i + 1] = doubleArrayOf(0.0, 0.0, 0.0, x, y, 1.0, -v * x, -v * y, v)
        }
        for (col in 0 until 8) {
            var piv = col
            for (r in col + 1 until 8) if (abs(a[r][col]) > abs(a[piv][col])) piv = r
            if (abs(a[piv][col]) < 1e-12) return null
            val tmp = a[col]; a[col] = a[piv]; a[piv] = tmp
            for (r in 0 until 8) if (r != col) {
                val f = a[r][col] / a[col][col]
                for (k in col..8) a[r][k] -= f * a[col][k]
            }
        }
        return DoubleArray(8) { a[it][8] / a[it][it] }
    }

    fun map(h: DoubleArray, x: Float, y: Float): PointF? {
        val w = h[6] * x + h[7] * y + 1.0
        if (w <= 1e-6) return null
        return PointF(((h[0] * x + h[1] * y + h[2]) / w).toFloat(), ((h[3] * x + h[4] * y + h[5]) / w).toFloat())
    }
}

/** Zeichnet die festen Hilfslinien (Fahrzeugbreite, 0,5 / 1 / 2 m). */
class GuideView(ctx: Context, private val cfg: GuideCfg, var preview: Array<PointF>? = null) : View(ctx) {
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; color = 0x99000000.toInt()
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = context.dpf(28f) }
    private val textBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x99000000.toInt() }

    private val red = 0xFFE24B4A.toInt()
    private val yellow = 0xFFEF9F27.toInt()
    private val green = 0xFF97C459.toInt()

    override fun onDraw(c: Canvas) {
        val pts = (preview ?: cfg.points()).map { PointF(it.x * width, it.y * height) }.toTypedArray()
        val w = cfg.widthCm / 100f
        val ground = arrayOf(PointF(0f, 1f), PointF(w, 1f), PointF(0f, 2f), PointF(w, 2f))
        val h = Homography.solve(ground, pts) ?: return

        val segs = listOf(Triple(0.15f, 0.5f, red), Triple(0.5f, 1f, yellow), Triple(1f, 2f, green))
        for (x in listOf(0f, w)) for ((y0, y1, col) in segs) {
            val sw = when (col) { red -> 9f; yellow -> 8f; else -> 7f }
            seg(c, h, x, y0, x, y1, col, sw)
        }
        val tick = 0.25f
        for ((y, col, txt) in listOf(Triple(0.5f, red, "0,5 m"), Triple(1f, yellow, "1 m"), Triple(2f, green, "2 m"))) {
            val sw = when (col) { red -> 8f; yellow -> 7f; else -> 6f }
            seg(c, h, 0f, y, tick, y, col, sw)
            seg(c, h, w - tick, y, w, y, col, sw)
            // Beschriftung neben der linken Linie (die ist immer im Bild)
            val p = Homography.map(h, 0f, y) ?: continue
            text.color = col
            val tw = text.measureText(txt)
            val tx = p.x - tw - context.dpf(16f); val ty = p.y + context.dpf(10f)
            if (tx > 0 && ty > 0 && ty < height) {
                c.drawRoundRect(RectF(tx - 8, ty - text.textSize, tx + tw + 8, ty + 10), 8f, 8f, textBg)
                c.drawText(txt, tx, ty, text)
            }
        }
    }

    private fun seg(c: Canvas, h: DoubleArray, x0: Float, y0: Float, x1: Float, y1: Float, col: Int, swDp: Float) {
        val a = Homography.map(h, x0, y0) ?: return
        val b = Homography.map(h, x1, y1) ?: return
        shadow.strokeWidth = context.dpf(swDp + 4f)
        c.drawLine(a.x, a.y, b.x, b.y, shadow)
        line.color = col; line.strokeWidth = context.dpf(swDp)
        c.drawLine(a.x, a.y, b.x, b.y, line)
    }
}

/** Einmessen: 4 Bodenmarkierungen im Kamerabild antippen, dann speichern. */
class CalibView(ctx: Context, private val cfg: GuideCfg, private val onDone: () -> Unit) : View(ctx) {
    private val taps = ArrayList<PointF>()
    private val names = listOf("LINKS bei 1 m", "RECHTS bei 1 m", "LINKS bei 2 m", "RECHTS bei 2 m")
    private val guide = GuideView(ctx, cfg)
    private val banner = Paint().apply { color = 0xCC000000.toInt() }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = context.dpf(30f) }
    private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFCCCCCC.toInt(); textSize = context.dpf(22f) }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF5DCAA5.toInt() }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = context.dpf(3f)
    }
    private val btn = Paint(Paint.ANTI_ALIAS_FLAG)
    private val btnTxt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = context.dpf(30f); textAlign = Paint.Align.CENTER
    }
    private val bSave = RectF(); private val bAgain = RectF(); private val bCancel = RectF()

    override fun onDraw(c: Canvas) {
        val bh = context.dpf(96f)
        if (taps.size == 4) {
            guide.preview = taps.map { PointF(it.x / width, it.y / height) }.toTypedArray()
            guide.layout(0, 0, width, height)
            guide.draw(c)
        }
        c.drawRect(0f, 0f, width.toFloat(), bh, banner)
        val m = context.dpf(24f)
        if (taps.size < 4) {
            c.drawText("Einmessen ${taps.size + 1}/4: Markierung ${names[taps.size]} antippen", m, context.dpf(44f), txt)
            c.drawText("Markierungen liegen in Verlängerung der Fahrzeugkanten, 1 m und 2 m hinter der Stoßstange.",
                m, context.dpf(78f), small)
        } else {
            c.drawText("Passen die Linien? Dann speichern.", m, context.dpf(44f), txt)
            c.drawText("Die farbigen Linien zeigen das Ergebnis.", m, context.dpf(78f), small)
        }
        for ((i, p) in taps.withIndex()) {
            c.drawCircle(p.x, p.y, context.dpf(12f), dot)
            c.drawCircle(p.x, p.y, context.dpf(22f), ring)
            c.drawText("${i + 1}", p.x + context.dpf(26f), p.y - context.dpf(14f), txt)
        }
        // Tasten unten rechts
        val bw = context.dpf(220f); val bhh = context.dpf(76f); val gap = context.dpf(16f)
        val y1 = height - bhh - context.dpf(20f)
        bCancel.set(width - 3 * bw - 2 * gap - m, y1, width - 2 * bw - 2 * gap - m, y1 + bhh)
        bAgain.set(width - 2 * bw - gap - m, y1, width - bw - gap - m, y1 + bhh)
        bSave.set(width - bw - m, y1, width - m, y1 + bhh)
        button(c, bCancel, "Abbrechen", 0xDD444444.toInt())
        if (taps.isNotEmpty()) button(c, bAgain, "Nochmal", 0xDD444444.toInt())
        if (taps.size == 4) button(c, bSave, "Speichern", 0xFF0F6E56.toInt())
    }

    private fun button(c: Canvas, r: RectF, s: String, color: Int) {
        btn.color = color
        c.drawRoundRect(r, context.dpf(18f), context.dpf(18f), btn)
        c.drawText(s, r.centerX(), r.centerY() + context.dpf(10f), btnTxt)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.action != MotionEvent.ACTION_UP) return true
        val x = e.x; val y = e.y
        when {
            bCancel.contains(x, y) -> { cfg.calibrateNext = false; onDone() }
            taps.isNotEmpty() && bAgain.contains(x, y) -> { taps.clear(); invalidate() }
            taps.size == 4 && bSave.contains(x, y) -> {
                cfg.savePoints(taps.map { PointF(it.x / width, it.y / height) }.toTypedArray())
                cfg.calibrateNext = false
                onDone()
            }
            taps.size < 4 && y > context.dpf(96f) -> { taps.add(PointF(x, y)); invalidate() }
        }
        return true
    }
}
