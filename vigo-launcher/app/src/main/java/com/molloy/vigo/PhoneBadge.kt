package com.molloy.vigo

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/** Farbe der Handytemperatur: gleiche Stufen wie die Hitzewarnung des Vigo-Connectors (ab 42 °C gelb, ab 45 °C rot). */
fun heatColor(level: Int, normal: Int) = when { level >= 2 -> 0xFFFF5A4A.toInt(); level == 1 -> Sport.YELLOW; else -> normal }

/** Leuchtend blau: Handy wird geladen (in beiden Farbschemas gleich). */
const val CHARGE_BLUE = 0xFF1EA7FF.toInt()

/** Akku-Antwort der Brücke „51“ oder „51 L“ (lädt) → Prozent (-1 = unbekannt) und Laden ja/nein */
fun parseAkku(s: String): Pair<Int, Boolean> {
    val p = s.trim().split(" ")
    return (p[0].toIntOrNull()?.takeIf { it in 0..100 } ?: -1) to (p.getOrNull(1) == "L")
}

/** Handysymbol: beim Laden mit Blitz und leuchtend blau, sonst in [normal]. */
fun android.widget.ImageView.showPhone(charging: Boolean, normal: Int) {
    setImageResource(if (charging) R.drawable.ic_smartphone_charge else R.drawable.ic_smartphone)
    setColorFilter(if (charging) CHARGE_BLUE else normal)
}

/**
 * Verbundenes Handy oben rechts auf jeder Seite: Name, darunter Ladestand und Temperatur des Akkus.
 * [tall] = schmale Form ohne Namen für die Knopfleiste im Mirror. Aktualisiert sich selbst, solange die Seite sichtbar ist.
 */
class PhoneBadge(ctx: Context, private val color: Int = Sport.PALE, private val tall: Boolean = false) : LinearLayout(ctx) {
    private val ic = ctx.icon(R.drawable.ic_smartphone, color, if (tall) 22 else 26)
    private val name: TextView = ctx.sportLabel("", 14f, color, ctx.exo(true))
    private val bat: TextView = ctx.sportLabel("", 17f, color, ctx.exo(true))
    private val temp: TextView = ctx.sportLabel("", 17f, color, ctx.exo(true))
    private val sym = BatteryIcon(ctx)

    init {
        contentDescription = "Verbundenes Handy"
        if (tall) {
            orientation = VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            addView(ic)
            addView(bat, LayoutParams(-2, -2).apply { topMargin = ctx.dp(6) })
            addView(temp, LayoutParams(-2, -2).apply { topMargin = ctx.dp(4) })
        } else {
            orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL or Gravity.END
            addView(ic)
            val col = LinearLayout(ctx).apply { orientation = VERTICAL }
            col.addView(name)
            col.addView(LinearLayout(ctx).apply {
                orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                addView(sym, LayoutParams(ctx.dp(24), ctx.dp(12)).apply { rightMargin = ctx.dp(5) })
                addView(bat)
                addView(temp, LayoutParams(-2, -2).apply { leftMargin = ctx.dp(12) })
            }, LayoutParams(-2, -2).apply { topMargin = ctx.dp(3) })
            addView(col, LayoutParams(-2, -2).apply { leftMargin = ctx.dp(6) })
        }
        refresh()
    }

    fun refresh() {
        val n = PhoneInfo.shownName()
        val b = PhoneInfo.shownBattery(); val t = PhoneInfo.temp()
        name.text = n?.substringBefore(" von ") ?: "Kein Handy"
        val c = if (n != null) color else Sport.OFF
        name.setTextColor(c); ic.showPhone(PhoneInfo.charging(), c)
        sym.level = b; sym.visibility = if (b >= 0) View.VISIBLE else View.GONE
        bat.visibility = if (b >= 0) View.VISIBLE else View.GONE
        bat.text = "$b %"; if (b >= 0) bat.setTextColor(batColor(b))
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
