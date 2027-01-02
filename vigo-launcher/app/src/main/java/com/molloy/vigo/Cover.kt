package com.molloy.vigo

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.view.View
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/** Cover für die runde Anzeige aufbereiten: schwarze Balken weg, weichgezeichneter Hintergrund. */
object CoverArt {
    /** Vorschaubilder kommen oft als Breitbild mit schwarzen Balken oben und unten: den Bildteil herausschneiden. */
    fun trim(b: Bitmap): Bitmap {
        val w = b.width; val h = b.height
        if (w < 32 || h < 32) return b
        fun dark(y: Int): Boolean {
            for (i in 0 until 24) {
                val c = b.getPixel((w - 1) * i / 23, y)
                if ((c shr 16 and 255) > 24 || (c shr 8 and 255) > 24 || (c and 255) > 24) return false
            }
            return true
        }
        var t = 0; while (t < h / 3 && dark(t)) t++
        var u = 0; while (u < h / 3 && dark(h - 1 - u)) u++
        // Nur gleich hohe Balken auf beiden Seiten sind Balken, sonst ist es ein dunkles Bild
        if (t < h / 20 || u < h / 20 || abs(t - u) > h / 25 || t >= h / 3) return b
        return Bitmap.createBitmap(b, 0, t, w, h - t - u)
    }

    /** Kleines, weichgezeichnetes und abgedunkeltes Bild; wird beim Zeichnen auf Vollbild gezogen. */
    fun blur(b: Bitmap): Bitmap {
        val w = 80; val h = 45
        val s = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(s).drawBitmap(b, crop(b, w.toFloat() / h), Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
        val px = IntArray(w * h); s.getPixels(px, 0, w, 0, 0, w, h)
        repeat(3) { pass(px, w, h, 1, w, 3); pass(px, h, w, w, 1, 3) }
        for (i in px.indices) { val c = px[i]
            fun d(sh: Int) = (c shr sh and 255) * 45 / 100
            px[i] = 0xFF000000.toInt() or (d(16) shl 16) or (d(8) shl 8) or d(0) }
        s.setPixels(px, 0, w, 0, 0, w, h)
        return s
    }

    /** Mittlerer Ausschnitt mit dem Seitenverhältnis [ratio]. */
    fun crop(b: Bitmap, ratio: Float): Rect {
        val w = b.width; val h = b.height
        return if (w > h * ratio) { val n = (h * ratio).toInt().coerceAtLeast(1); Rect((w - n) / 2, 0, (w - n) / 2 + n, h) }
        else { val n = (w / ratio).toInt().coerceAtLeast(1); Rect(0, (h - n) / 2, w, (h - n) / 2 + n) }
    }

    private fun pass(px: IntArray, len: Int, lines: Int, step: Int, next: Int, r: Int) {
        val row = IntArray(len)
        for (l in 0 until lines) {
            for (i in 0 until len) {
                var a = 0; var g = 0; var b = 0
                for (k in -r..r) { val c = px[l * next + (i + k).coerceIn(0, len - 1) * step]; a += c shr 16 and 255; g += c shr 8 and 255; b += c and 255 }
                val n = 2 * r + 1
                row[i] = 0xFF000000.toInt() or (a / n shl 16) or (g / n shl 8) or b / n
            }
            for (i in 0 until len) px[l * next + i * step] = row[i]
        }
    }
}

/** Rundes Cover mit Zeitring, gezeichnet für Player und Bildschirmschoner. */
class CoverDisc(ctx: Context, private val filter: ColorFilter? = null) {
    private val disc = ctx.getDrawable(R.drawable.ic_disc)!!.mutate()
    private val img = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).also { it.colorFilter = filter }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    private var art: Bitmap? = null
    private var shader: BitmapShader? = null
    private val m = Matrix()

    /** [b] schon ohne Balken (CoverArt.trim). */
    fun set(b: Bitmap?) { if (b === art) return; art = b; shader = b?.let { BitmapShader(it, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) } }

    fun cover(c: Canvas, cx: Float, cy: Float, rad: Float, icon: Int) {
        val b = art; val s = shader
        if (b != null && s != null) {
            val k = 2 * rad / minOf(b.width, b.height)
            m.setScale(k, k); m.postTranslate(cx - b.width * k / 2, cy - b.height * k / 2)
            s.setLocalMatrix(m); img.shader = s
            c.drawCircle(cx, cy, rad, img)
        } else {
            p.style = Paint.Style.FILL; p.color = 0xFF0A0A0E.toInt(); c.drawCircle(cx, cy, rad, p)
            val q = (rad * 0.42f).toInt()
            disc.setTint(icon); disc.setBounds(cx.toInt() - q, cy.toInt() - q, cx.toInt() + q, cy.toInt() + q); disc.draw(c)
        }
    }

    /** [f] = Anteil gespielt, kleiner 0 = Länge unbekannt (nur Spur). */
    fun ring(c: Canvas, cx: Float, cy: Float, rad: Float, w: Float, f: Float, color: Int, track: Int, bright: Boolean) {
        p.style = Paint.Style.STROKE; p.strokeWidth = w; p.color = track
        c.drawCircle(cx, cy, rad, p)
        if (f < 0f) return
        val a = 360f * f.coerceIn(0f, 1f)
        r.set(cx - rad, cy - rad, cx + rad, cy + rad)
        p.strokeCap = Paint.Cap.ROUND
        // Schatten zeichnet Android 8 hier nicht, deshalb Leuchten aus breiteren, durchsichtigen Strichen
        if (bright) for ((k, al) in listOf(3.2f to 0x18, 2.3f to 0x2A, 1.6f to 0x44)) { p.strokeWidth = w * k; p.color = (color and 0xFFFFFF) or (al shl 24); c.drawArc(r, -90f, a, false, p) }
        p.strokeWidth = w; p.color = color; c.drawArc(r, -90f, a, false, p)
        p.strokeCap = Paint.Cap.BUTT
        if (bright) {
            val t = Math.toRadians(a - 90.0)
            p.style = Paint.Style.FILL; p.color = Col.WHITE
            c.drawCircle(cx + rad * cos(t).toFloat(), cy + rad * sin(t).toFloat(), w * 1.15f, p)
        }
    }
}

/** Großes rundes Cover mit leuchtendem Zeitring. */
class CoverRingView(ctx: Context) : View(ctx) {
    private val d = CoverDisc(ctx)
    var fraction = -1f
        set(v) { if (v != field) { field = v; invalidate() } }
    fun set(b: Bitmap?) { d.set(b); invalidate() }
    override fun onDraw(c: Canvas) {
        val k = minOf(width, height) / 600f; val x = width / 2f; val y = height / 2f
        d.cover(c, x, y, 260 * k, Sport.RED)
        d.ring(c, x, y, 282 * k, 12 * k, fraction, Sport.RED, 0x2EFFFFFF, true)
    }
}

/** Vollbild-Hintergrund aus dem Cover, weich und dunkel; ohne Cover fast schwarz. */
class CoverBackdrop(ctx: Context) : View(ctx) {
    private val p = Paint(Paint.FILTER_BITMAP_FLAG)
    private val to = Rect()
    private var b: Bitmap? = null
    init { setBackgroundColor(0xFF06060C.toInt()) }
    fun set(blurred: Bitmap?) { b = blurred; invalidate() }
    override fun onDraw(c: Canvas) { b?.let { to.set(0, 0, width, height); c.drawBitmap(it, null, to, p) } }
}

/** Runde oder rundum abgerundete Knopffläche; [main] = leuchtende Haupttaste mit [glow] Pixeln Lichthof. */
class RoundBg(ctx: Context, private val main: Boolean = false, private val glow: Float = 0f) : Drawable() {
    private val d = ctx.resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    override fun draw(c: Canvas) {
        val b = bounds; val x = b.exactCenterX(); val y = b.exactCenterY()
        p.style = Paint.Style.FILL
        if (main && Theme.mono) {
            val i = minOf(b.width(), b.height()) / 2f - glow
            p.shader = RadialGradient(x, y - i * 0.4f, i * 1.5f, 0xFF6A6A6A.toInt(), 0xFF262626.toInt(), Shader.TileMode.CLAMP); c.drawCircle(x, y, i, p); p.shader = null
            p.style = Paint.Style.STROKE; p.strokeWidth = 2 * d; p.color = 0xFFD0D0D0.toInt(); c.drawCircle(x, y, i - d, p)
        } else if (main) {
            val o = minOf(b.width(), b.height()) / 2f; val i = o - glow
            p.shader = RadialGradient(x, y, max(o, 1f), intArrayOf(tc(0x99FF3A24.toInt()), tc(0x99FF3A24.toInt()), tc(0x00FF3A24)), floatArrayOf(0f, i / o, 1f), Shader.TileMode.CLAMP)
            c.drawCircle(x, y, o, p)
            p.shader = RadialGradient(x, y - i * 0.4f, i * 1.5f, tc(0xFFFF5A46.toInt()), tc(0xFFC01C0C.toInt()), Shader.TileMode.CLAMP)
            c.drawCircle(x, y, i, p); p.shader = null
            p.style = Paint.Style.STROKE; p.strokeWidth = 2 * d; p.color = tc(0xFFFF9E92.toInt()); c.drawCircle(x, y, i - d, p)
        } else {
            r.set(b.left + d, b.top + d, b.right - d, b.bottom - d); val q = r.height() / 2
            p.color = 0x9E060A14.toInt(); c.drawRoundRect(r, q, q, p)
            p.style = Paint.Style.STROKE; p.strokeWidth = 2 * d; p.color = tc(0x8CFFB0A4.toInt()); c.drawRoundRect(r, q, q, p)
        }
    }
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(cf: ColorFilter?) {}
    @Deprecated("") override fun getOpacity() = PixelFormat.TRANSLUCENT
}
