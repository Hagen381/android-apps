package com.molloy.vigo

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/** Farbe der Handytemperatur: gleiche Stufen wie die Hitzewarnung des Vigo-Connectors (ab 42 °C gelb, ab 45 °C rot). */
fun heatColor(level: Int, normal: Int) = when { level >= 2 -> 0xFFFF5A4A.toInt(); level == 1 -> Sport.YELLOW; else -> normal }

/** Leuchtend blau: Handy wird geladen (in beiden Farbschemas gleich). */
const val CHARGE_BLUE = 0xFF1EA7FF.toInt()

/** Farbe von Ring und Prozentzahl: lädt = leuchtend blau, sonst nach Ladestand; [none] = Ladestand unbekannt. */
fun ringColor(level: Int, charging: Boolean, none: Int) = when { charging -> CHARGE_BLUE; level >= 0 -> batColor(level); else -> none }

/** Akku-Antwort der Brücke „51“ oder „51 L“ (lädt) → Prozent (-1 = unbekannt) und Laden ja/nein */
fun parseAkku(s: String): Pair<Int, Boolean> {
    val p = s.trim().split(" ")
    return (p[0].toIntOrNull()?.takeIf { it in 0..100 } ?: -1) to (p.getOrNull(1) == "L")
}

/** Ladestand als Ring um ein Handysymbol; beim Laden leuchtend blau mit Blitz. */
class PhoneRing(ctx: Context) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    private val bolt = Path().apply { moveTo(5.8f, 0f); lineTo(0f, 8.2f); lineTo(3.5f, 8.2f); lineTo(2.4f, 14.6f); lineTo(8.4f, 6f); lineTo(4.9f, 6f); close() }
    private var level = -1; private var charging = false; private var color = 0
    fun set(l: Int, ch: Boolean, c: Int) { if (l != level || ch != charging || c != color) { level = l; charging = ch; color = c; invalidate() } }

    /** Gezeichnet auf einem Raster von 48 × 48. */
    override fun onDraw(c: Canvas) {
        val k = minOf(width, height) / 48f
        c.save(); c.scale(k, k); paintOn(c); c.restore()
    }

    fun paintOn(c: Canvas) {
        c.save()
        p.style = Paint.Style.FILL; p.color = 0x99000000.toInt(); c.drawCircle(24f, 24f, 20f, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = 4f; p.color = 0x33FFFFFF; c.drawCircle(24f, 24f, 20f, p)
        p.color = color
        if (level > 0) { p.strokeCap = Paint.Cap.ROUND; r.set(4f, 4f, 44f, 44f); c.drawArc(r, -90f, 3.6f * level, false, p); p.strokeCap = Paint.Cap.BUTT }
        p.strokeWidth = 2f; r.set(17.5f, 13f, 30.5f, 35f); c.drawRoundRect(r, 2.6f, 2.6f, p)
        p.style = Paint.Style.FILL
        if (charging) { p.color = Color.WHITE; c.translate(19.6f, 16.3f); c.scale(1.05f, 1.05f); c.drawPath(bolt, p) }
        else c.drawRect(21.5f, 30.6f, 26.5f, 32.2f, p)
        c.restore()
    }
}

/** Momentaufnahme des verbundenen Handys für den Bildschirmschoner; [battery] -1 und [temp] 0 = unbekannt. */
data class PhoneState(val name: String, val battery: Int, val temp: Int, val charging: Boolean, val heat: Int) {
    companion object {
        fun now(): PhoneState? = PhoneInfo.shownName()?.let { PhoneState(it, PhoneInfo.shownBattery(), PhoneInfo.temp(), PhoneInfo.charging(), PhoneInfo.heatLevel) }
    }
}

/**
 * Verbundenes Handy oben rechts auf jeder Seite: Ladestand als Ring, daneben der volle Name, darunter Prozent und Temperatur.
 * [tall] = schmale Form ohne Namen für die Knopfleiste im Mirror, [big] = Startbildschirm.
 * Aktualisiert sich selbst, solange die Seite sichtbar ist.
 */
class PhoneBadge(ctx: Context, private val color: Int = Sport.PALE, private val tall: Boolean = false, big: Boolean = false) : LinearLayout(ctx) {
    private val ring = PhoneRing(ctx)
    private val name: TextView = ctx.sportLabel("", if (big) 17f else 14f, color, ctx.exo(true)).apply { includeFontPadding = false }
    private val bat: TextView = ctx.sportLabel("", if (big) 20f else 17f, color, ctx.exo(true)).apply { includeFontPadding = false }
    private val temp: TextView = ctx.sportLabel("", if (big) 20f else 17f, color, ctx.exo(true)).apply { includeFontPadding = false }
    /** Ersatzname, wenn Musik vom Handy läuft, sein Name aber noch nicht bekannt ist. */
    var fallback: String? = null

    init {
        contentDescription = "Verbundenes Handy"
        val q = ctx.dp(if (big) 48 else 40)
        addView(ring, LayoutParams(q, q))
        if (tall) {
            orientation = VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            addView(bat, LayoutParams(-2, -2).apply { topMargin = ctx.dp(6) })
            addView(temp, LayoutParams(-2, -2).apply { topMargin = ctx.dp(4) })
        } else {
            orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL or Gravity.END
            val col = LinearLayout(ctx).apply { orientation = VERTICAL }
            col.addView(name, LayoutParams(-2, -2))   // sonst nur so breit wie die Prozentzeile
            col.addView(LinearLayout(ctx).apply {
                orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                addView(bat, LayoutParams(-2, -2).apply { rightMargin = ctx.dp(12) })
                addView(temp)
            }, LayoutParams(-2, -2).apply { topMargin = ctx.dp(1) })
            addView(col, LayoutParams(-2, -2).apply { leftMargin = ctx.dp(if (big) 10 else 8) })
        }
        refresh()
    }

    fun refresh() {
        val n = PhoneInfo.shownName() ?: fallback
        val b = if (n != null) PhoneInfo.shownBattery() else -1; val t = PhoneInfo.temp(); val ch = PhoneInfo.charging()
        val c = if (n != null) color else Sport.OFF
        name.text = n ?: "Kein Handy"; name.setTextColor(c)
        val lc = ringColor(b, ch, c)
        ring.set(b, ch, lc)
        bat.visibility = if (b >= 0) View.VISIBLE else View.GONE
        bat.text = "$b %"; bat.setTextColor(lc)
        temp.visibility = if (t > 0) View.VISIBLE else View.GONE
        temp.text = "$t °C"; temp.setTextColor(heatColor(PhoneInfo.heatLevel, color))
    }

    private val tick = object : Runnable {
        override fun run() { if (windowVisibility == View.VISIBLE && isShown) { PhoneInfo.askIfOld(context); refresh() }; postDelayed(this, 5000) }
    }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); removeCallbacks(tick); post(tick) }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); removeCallbacks(tick) }
}

/** Zustand einer Leiste (Motor oder Unterboden): Farbpunkt, Zustand in Worten, Verbindung. Antippen wählt die Leiste aus. */
class ZoneCard(ctx: Context, title: String, onClick: () -> Unit) : LinearLayout(ctx) {
    private val dot = LampDot(ctx)
    private val line = ctx.sportLabel("…", 22f, Sport.PALE, ctx.exo(true))
    private val sub = ctx.sportLabel("", 16f, Sport.RED_TEXT, ctx.exo())
    val bg = ChamferBg(ctx, 16f, true)
    init {
        orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        background = ctx.withRipple(bg); setPadding(ctx.dp(18), 0, ctx.dp(14), 0)
        isClickable = true; setOnClickListener { onClick() }
        addView(dot, LayoutParams(ctx.dp(52), ctx.dp(52)))
        addView(LinearLayout(ctx).apply {
            orientation = VERTICAL
            addView(ctx.sportLabel(title, 14f, Sport.RED_TEXT, ctx.orbitron(true)))
            addView(line, LayoutParams(-1, -2).apply { topMargin = ctx.dp(4) })
            addView(sub, LayoutParams(-1, -2).apply { topMargin = ctx.dp(3) })
        }, LayoutParams(0, -2, 1f).apply { leftMargin = ctx.dp(18) })
    }
    fun show(z: Pair<Boolean, LampState>?, why: String) {
        if (z == null) { dot.set(emptyList(), false); line.text = "unbekannt"; line.setTextColor(Sport.OFF); sub.text = why; return }
        val (ok, s) = z
        dot.set(s.colors(), s.on && ok)
        line.text = if (ok) (if (s.on) "an · ${s.words()}" else "aus") else "nicht verbunden"
        line.setTextColor(if (!ok) 0xFFFF5A4A.toInt() else if (s.on) Col.WHITE else Sport.OFF)
        sub.text = if (ok) s.detail() else "zuletzt: ${s.words()}"
    }
}

/** Runder Farbpunkt; bunte Effekte als Tortenstücke, aus = nur Ring. */
class LampDot(ctx: Context) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    private var cols = emptyList<Int>(); private var on = false
    fun set(c: List<Int>, lit: Boolean) { if (c != cols || lit != on) { cols = c; on = lit; invalidate() } }
    override fun onDraw(c: Canvas) {
        val d = resources.displayMetrics.density; val q = 3 * d
        r.set(q, q, width - q, height - q)
        p.style = Paint.Style.FILL
        if (on) cols.forEachIndexed { i, k -> p.color = 0xFF000000.toInt() or k; val a = 360f / cols.size; c.drawArc(r, -90f + i * a, a, true, p) }
        else { p.color = 0xFF141414.toInt(); c.drawOval(r, p) }
        p.style = Paint.Style.STROKE; p.strokeWidth = 2 * d; p.color = if (on) 0xCCFFFFFF.toInt() else 0x55FFFFFF
        c.drawOval(r, p)
    }
}
