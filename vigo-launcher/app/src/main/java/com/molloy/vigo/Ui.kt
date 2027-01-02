package com.molloy.vigo

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/** Farben aus den Entwürfen (dunkel, Grün für Navigation, Mint als Akzent). */
object Col {
    const val BG = 0xFF111111.toInt()
    val TILE get() = tc(0x8C140505.toInt())
    val CARD get() = tc(0x8C140505.toInt())
    val NAV get() = tc(0x52FF3C28.toInt())
    val GLOW get() = tc(0x99501010.toInt())
    val ACCENT get() = tc(0xFFFF6B5A.toInt())
    const val TEXT = 0xFFEEEEEE.toInt()
    const val WHITE = 0xFFFFFFFF.toInt()
    const val DIM = 0xFF999999.toInt()
    const val DIM2 = 0xFF777777.toInt()
    const val TRACK = 0xFF333333.toInt()
    val COVER get() = tc(0xFF3A1512.toInt())
    val COVER_ICON get() = tc(0xFFFF6B5A.toInt())
}

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()
fun Context.dpf(v: Float): Float = v * resources.displayMetrics.density

/** Abgerundete Glasfläche; Kacheln bekommen den roten Leuchtrand aus Entwurf H. */
fun Context.rounded(color: Int, radiusDp: Int): GradientDrawable =
    GradientDrawable().apply {
        setColor(color); cornerRadius = dpf(radiusDp.toFloat())
        when (color) {
            Col.NAV -> setStroke(dp(2), tc(0xB3FF7864.toInt()))
            Col.GLOW -> setStroke(dp(3), tc(0xE6FF4A30.toInt()))
            Col.TILE, Col.CARD -> setStroke(dp(1).coerceAtLeast(2), tc(0x66FF5A46))
        }
    }

/** Hintergrund mit Druck-Effekt. */
fun Context.pressable(color: Int, radiusDp: Int): RippleDrawable =
    RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), rounded(color, radiusDp), null)

fun Context.label(s: String, sizeSp: Float, color: Int, light: Boolean = false): TextView =
    TextView(this).apply {
        text = s
        textSize = sizeSp
        setTextColor(color)
        if (light) typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        setSingleLine(true)
        ellipsize = android.text.TextUtils.TruncateAt.END
        includeFontPadding = false
    }

fun Context.icon(res: Int, tint: Int, sizeDp: Int): ImageView =
    ImageView(this).apply {
        setImageResource(res)
        setColorFilter(tint)
        layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
    }

fun View.roundClip(radiusPx: Float) {
    outlineProvider = object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) {
            outline.setRoundRect(0, 0, view.width, view.height, radiusPx)
        }
    }
    clipToOutline = true
}

/** Kachel mit Symbol und Text nebeneinander. */
fun Context.tile(iconRes: Int, text: String, bg: Int, iconTint: Int, onClick: () -> Unit): LinearLayout =
    LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        background = pressable(bg, 22)
        isClickable = true
        setOnClickListener { onClick() }
        addView(icon(iconRes, iconTint, 56))
        if (bg == Col.GLOW) elevation = dpf(10f)
        addView(label(text, 32f, if (bg == Col.NAV) Col.WHITE else Col.TEXT).apply {
            setPadding(dp(18), 0, 0, 0)
        })
    }

/** Rundes Steuer-Symbol (vor, zurück, Pause). */
fun Context.controlButton(iconRes: Int, sizeDp: Int, iconDp: Int, bg: Int?, onClick: () -> Unit): ImageView =
    ImageView(this).apply {
        setImageResource(iconRes)
        setColorFilter(Col.TEXT)
        scaleType = ImageView.ScaleType.FIT_CENTER
        val pad = dp((sizeDp - iconDp) / 2)
        setPadding(pad, pad, pad, pad)
        background = if (bg != null) pressable(bg, sizeDp / 2) else pressable(0x00000000, sizeDp / 2)
        isClickable = true
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
    }

/** Schmaler Fortschrittsbalken. */
class ProgressLine(ctx: Context, private val heightDp: Int) : View(ctx) {
    var trackColor = Col.TRACK
    var fillColor = Col.ACCENT
    var fraction = 0f
        set(v) { field = v.coerceIn(0f, 1f); invalidate() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    override fun onMeasure(w: Int, h: Int) {
        setMeasuredDimension(MeasureSpec.getSize(w), context.dp(heightDp))
    }
    override fun onDraw(c: Canvas) {
        val rad = height / 2f
        p.color = trackColor
        r.set(0f, 0f, width.toFloat(), height.toFloat()); c.drawRoundRect(r, rad, rad, p)
        if (fraction > 0f) {
            p.color = fillColor
            r.set(0f, 0f, width * fraction, height.toFloat()); c.drawRoundRect(r, rad, rad, p)
        }
    }
}

fun Context.launchPackage(pkg: String) {
    val i = packageManager.getLaunchIntentForPackage(pkg)
    if (i == null) {
        Toast.makeText(this, "App $pkg nicht gefunden", Toast.LENGTH_LONG).show(); return
    }
    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try { startActivity(i) } catch (e: Exception) {
        Toast.makeText(this, "Start nicht möglich: ${e.message}", Toast.LENGTH_LONG).show()
    }
}

fun fmtTime(ms: Long): String {
    if (ms <= 0) return "0:00"
    val s = ms / 1000
    return "%d:%02d".format(s / 60, s % 60)
}

const val PKG_MAPS = "com.google.android.apps.maps"
const val PKG_PHONE = "com.jancar.bluetooth"
const val PKG_SETTINGS = "com.jancar.settings"
const val PKG_AUDIO = "com.jancar.audiosettings"
const val PKG_BACKCAR = "com.autochips.backcarapp"


/** Hintergrund „Champagner“ (Entwurf A): warmer Verlauf, zwei goldene Linien, großer VIGO-Schriftzug. */
class ChampagneBg(private val ctx: android.content.Context) : android.graphics.drawable.Drawable() {
    private val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    override fun draw(c: android.graphics.Canvas) {
        val w = bounds.width().toFloat(); val h = bounds.height().toFloat()
        c.drawColor(0xFF0C0B09.toInt())
        p.shader = android.graphics.RadialGradient(w * 0.7f, 0f, maxOf(w, h) * 0.75f,
            intArrayOf(0xFF5A4A33.toInt(), tc(0xFF231D15.toInt()), 0xFF0C0B09.toInt()), floatArrayOf(0f, 0.45f, 1f),
            android.graphics.Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, p); p.shader = null
        // Schriftzug
        p.color = 0x12F3DCAE; p.textSize = h * 0.42f; p.isFakeBoldText = true; p.textSkewX = -0.2f
        p.textAlign = android.graphics.Paint.Align.RIGHT
        c.drawText("VIGO", w + h * 0.02f, h * 0.62f, p)
        p.textSkewX = 0f; p.isFakeBoldText = false
        // goldene Schwünge
        p.style = android.graphics.Paint.Style.STROKE
        for ((dy, sw) in listOf(0f to 3f, h * 0.055f to 1.5f)) {
            p.shader = android.graphics.LinearGradient(0f, 0f, w, 0f,
                intArrayOf(0x00F3DCAE, 0x44F3DCAE, 0x00F3DCAE), null, android.graphics.Shader.TileMode.CLAMP)
            p.strokeWidth = sw * ctx.resources.displayMetrics.density
            val path = android.graphics.Path().apply {
                moveTo(-w * 0.04f, h * 0.72f + dy)
                cubicTo(w * 0.23f, h * 0.58f + dy, w * 0.55f, h * 0.89f + dy, w * 1.04f, h * 0.65f + dy)
            }
            c.drawPath(path, p)
        }
        p.shader = null; p.style = android.graphics.Paint.Style.FILL
    }
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(cf: android.graphics.ColorFilter?) {}
    @Deprecated("") override fun getOpacity() = android.graphics.PixelFormat.OPAQUE
}

/**
 * Hintergrund „Rotglut“: Kühlergrill-Foto, abgedunkelt, Ränder dunkler.
 * [emblemX] = wo das Toyota-Zeichen sitzen soll (Anteil der Breite); bei [sport] kräftiger rot
 * und links ein dunkler Verlauf für Uhr und Musik (Aufteilung 3).
 */
class GrillBg(private val ctx: android.content.Context, private val emblemX: Float = 0.5f,
              private val sport: Boolean = false) : android.graphics.drawable.Drawable() {
    companion object { private var bmp: android.graphics.Bitmap? = null; private var bmpLook = -1 }
    private val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG)
    private fun bitmap(): android.graphics.Bitmap? {
        if (bmp == null || bmpLook != Theme.look) bmp = try {
            bmpLook = Theme.look
            android.graphics.BitmapFactory.decodeResource(ctx.resources, if (Theme.mono) R.drawable.schoner else if (Theme.blue) R.drawable.grill_blau else R.drawable.grill,
                android.graphics.BitmapFactory.Options().apply { inPreferredConfig = android.graphics.Bitmap.Config.RGB_565 })
        } catch (_: Throwable) { null }
        return bmp
    }
    override fun draw(c: android.graphics.Canvas) {
        val w = bounds.width().toFloat(); val h = bounds.height().toFloat()
        c.drawColor(0xFF000000.toInt())
        val b = bitmap()
        if (b != null && Theme.mono) {
            // Emblem aus dem Bildschirmschoner, mittig über die ganze Fläche
            val s = maxOf(w / b.width, h / b.height); val dw = b.width * s; val dh = b.height * s
            c.drawBitmap(b, null, android.graphics.RectF((w - dw) / 2, (h - dh) / 2, (w + dw) / 2, (h + dh) / 2), p); return
        }
        if (b != null) {
            // Höhe füllen, Toyota-Zeichen (bei 49 % der Bildbreite) an emblemX
            val zoom = if (sport) 1.06f else 1f
            val s = maxOf(h / b.height, w / b.width) * zoom
            val dw = b.width * s; val dh = b.height * s
            val em = 0.49f   // Lage des Toyota-Zeichens im Foto (blaues Bild ist passend zugeschnitten)
            val left = if (sport) w * emblemX - dw * em else (w * emblemX - dw * em).coerceIn(w - dw, 0f)
            val m = android.graphics.ColorMatrix()
            if (sport) {
                m.setSaturation(1.4f)
                m.postConcat(android.graphics.ColorMatrix().apply { setScale(0.45f, 0.45f, 0.45f, 1f) })
            } else m.setScale(0.5f, 0.5f, 0.5f, 1f)
            p.colorFilter = android.graphics.ColorMatrixColorFilter(m)
            c.drawBitmap(b, null, android.graphics.RectF(left, (h - dh) / 2f, left + dw, (h + dh) / 2f), p)
            p.colorFilter = null
        }
        p.shader = android.graphics.RadialGradient(w * emblemX, h * 0.38f, maxOf(w, h) * 0.75f,
            intArrayOf(0x00000000, 0xB3000000.toInt()), null, android.graphics.Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, p); p.shader = null
        if (sport && emblemX > 0.6f) {
            p.shader = android.graphics.LinearGradient(0f, 0f, w, 0f,
                intArrayOf(0xFF000000.toInt(), 0xFF000000.toInt(), 0x8C000000.toInt(), 0x00000000),
                floatArrayOf(0f, 0.12f, 0.23f, 0.41f), android.graphics.Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, w, h, p); p.shader = null
        }
    }
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(cf: android.graphics.ColorFilter?) {}
    @Deprecated("") override fun getOpacity() = android.graphics.PixelFormat.OPAQUE
}
