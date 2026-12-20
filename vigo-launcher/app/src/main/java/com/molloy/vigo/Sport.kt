package com.molloy.vigo

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** Stil „Sport Digital“ (Entwurf C): Orbitron für Uhr und Kacheln, Exo 2 für Texte, rote Neon-Linien. */
object Sport {
    const val RED = 0xFFFF3A24.toInt()
    const val RED_SOFT = 0xFFFF8F80.toInt()
    const val RED_TEXT = 0xFFFF9E92.toInt()
    const val PALE = 0xFFFFD7D0.toInt()
    const val GREEN = 0xFF5DFF8A.toInt()
    const val YELLOW = 0xFFFFD24A.toInt()
    const val OFF = 0xFF8A6A66.toInt()

    private var cache = HashMap<Int, Typeface>()
    fun font(ctx: Context, res: Int): Typeface =
        cache.getOrPut(res) { try { ctx.resources.getFont(res) } catch (_: Throwable) { Typeface.DEFAULT } }
}

fun Context.orbitron(bold: Boolean = false) = Sport.font(this, if (bold) R.font.orbitron_bold else R.font.orbitron_medium)
fun Context.exo(semi: Boolean = false) = Sport.font(this, if (semi) R.font.exo2_semibold else R.font.exo2_regular)

fun Context.sportLabel(s: String, sizeSp: Float, color: Int, tf: Typeface): TextView =
    label(s, sizeSp, color).apply { typeface = tf }

/**
 * Fläche mit abgeschrägten Ecken (oben links, unten rechts), rotem Verlauf und Neon-Rand.
 * [horizontal] = Verlauf von links nach rechts (Musikkarte), sonst von oben nach unten (Kacheln).
 */
class ChamferBg(private val ctx: Context, private val cutDp: Float, private val horizontal: Boolean) : Drawable() {
    /** Ausgewählt: kräftig rot gefüllt, weißer Rand. */
    var active = false
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val path = Path()

    override fun draw(c: Canvas) {
        val b = bounds
        val d = ctx.resources.displayMetrics.density
        val cut = cutDp * d
        val l = b.left + d; val t = b.top + d; val r = b.right - d; val btm = b.bottom - d
        path.reset()
        path.moveTo(l + cut, t); path.lineTo(r, t); path.lineTo(r, btm - cut)
        path.lineTo(r - cut, btm); path.lineTo(l, btm); path.lineTo(l, t + cut); path.close()
        fill.shader = if (horizontal)
            LinearGradient(l, 0f, r, 0f, intArrayOf(0x38FF2819, 0xA60A0202.toInt(), 0xA60A0202.toInt()),
                floatArrayOf(0f, 0.4f, 1f), Shader.TileMode.CLAMP)
        else LinearGradient(0f, t, 0f, btm, 0x40FF2819, 0xB30A0202.toInt(), Shader.TileMode.CLAMP)
        if (active) fill.shader = LinearGradient(0f, t, 0f, btm, 0xF0FF2A14.toInt(), 0xC0801008.toInt(), Shader.TileMode.CLAMP)
        c.drawPath(path, fill)
        glow.color = 0x40FF2814; glow.strokeWidth = 6 * d
        c.drawPath(path, glow)
        line.color = if (active) 0xFFFFFFFF.toInt() else 0xCCFF3A24.toInt(); line.strokeWidth = (if (active) 2.5f else 1.5f) * d
        c.drawPath(path, line)
    }
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(cf: ColorFilter?) {}
    @Deprecated("") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** Schräger Knopf der oberen Leiste: Parallelogramm, leicht rot, rote Linie unten. */
class SlantBg(private val ctx: Context) : Drawable() {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    override fun draw(c: Canvas) {
        val b = bounds
        val d = ctx.resources.displayMetrics.density
        val s = 12 * d
        path.reset()
        path.moveTo(b.left + s, b.top.toFloat()); path.lineTo(b.right.toFloat(), b.top.toFloat())
        path.lineTo(b.right - s, b.bottom.toFloat()); path.lineTo(b.left.toFloat(), b.bottom.toFloat()); path.close()
        p.color = 0x24FF2819
        c.drawPath(path, p)
        p.color = Sport.RED
        c.drawRect(b.left.toFloat(), b.bottom - 2 * d, b.right - s, b.bottom.toFloat(), p)
    }
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(cf: ColorFilter?) {}
    @Deprecated("") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

fun Context.withRipple(bg: Drawable): RippleDrawable =
    RippleDrawable(ColorStateList.valueOf(0x40FF5A46), bg, null)

/** Knopf der oberen Leiste: Symbol + Text. */
class Pill(ctx: Context, iconRes: Int, text: String, onClick: () -> Unit) : LinearLayout(ctx) {
    val ic: ImageView = ctx.icon(iconRes, Sport.RED, 24)
    val tx: TextView = ctx.sportLabel(text, 19f, Sport.PALE, ctx.exo(true))
    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = ctx.withRipple(SlantBg(ctx))
        setPadding(ctx.dp(22), 0, ctx.dp(24), 0)
        isClickable = true
        setOnClickListener { onClick() }
        addView(ic)
        addView(tx, LayoutParams(-2, -2).apply { leftMargin = ctx.dp(8) })
    }
    fun set(iconRes: Int, text: String, active: Boolean) {
        ic.setImageResource(iconRes)
        ic.setColorFilter(if (active) Sport.RED else Sport.OFF)
        tx.text = text
    }
}

/** Kachel im Stil C: abgeschrägt, Symbol rot, Text in Orbitron. */
fun Context.sportTile(iconRes: Int, text: String, textSp: Float = 21f, iconDp: Int = 40, onClick: () -> Unit): LinearLayout =
    LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        background = withRipple(ChamferBg(this@sportTile, 18f, false))
        isClickable = true
        setOnClickListener { onClick() }
        addView(icon(iconRes, Sport.RED, iconDp))
        addView(sportLabel(text, textSp, Col.WHITE, orbitron(true)).apply {
            letterSpacing = 0.04f
            setPadding(dp(if (textSp < 20f) 10 else 14), 0, 0, 0)
        })
    }

/** Kopf für Unterseiten: Home-Knopf links, Titel in Orbitron. */
fun android.app.Activity.sportHeader(title: String, right: android.view.View?): LinearLayout =
    LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        addView(homeButton { finish() }, LinearLayout.LayoutParams(dp(72), dp(52)))
        addView(sportLabel(title, 28f, Col.WHITE, orbitron(true)).apply {
            letterSpacing = 0.08f
            setShadowLayer(dpf(14f), 0f, 0f, 0xFFFF2A14.toInt())
            setPadding(dp(26), 0, 0, 0)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        if (right != null) addView(right)
    }

/** Großer Knopf mit abgeschrägten Ecken und Orbitron-Schrift. */
fun Context.sportButton(text: String, sizeSp: Float = 22f, onClick: () -> Unit): TextView =
    TextView(this).apply {
        this.text = text; textSize = sizeSp; gravity = Gravity.CENTER
        typeface = orbitron(true); letterSpacing = 0.04f
        setTextColor(Col.WHITE); setSingleLine(true)
        background = withRipple(ChamferBg(this@sportButton, 16f, false))
        isClickable = true; setOnClickListener { onClick() }
    }

/** Rotes Neon für Schieberegler. */
fun android.widget.SeekBar.sporty() {
    progressTintList = ColorStateList.valueOf(Sport.RED)
    progressBackgroundTintList = ColorStateList.valueOf(0x66FF3A24)
    thumbTintList = ColorStateList.valueOf(Col.WHITE)
}

/** Home-Knopf im Sport-Design: abgeschrägt, Neon-Rand, rotes Haus. Führt zum Startbildschirm. */
fun Context.homeButton(onClick: () -> Unit): ImageView =
    ImageView(this).apply {
        setImageResource(R.drawable.ic_home)
        setColorFilter(Sport.RED)
        scaleType = ImageView.ScaleType.FIT_CENTER
        val p = dp(12); setPadding(p, p, p, p)
        background = withRipple(ChamferBg(this@homeButton, 12f, false))
        contentDescription = "Startbildschirm"
        isClickable = true; setOnClickListener { onClick() }
    }
