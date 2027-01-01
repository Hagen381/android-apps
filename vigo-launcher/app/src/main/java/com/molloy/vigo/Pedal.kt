package com.molloy.vigo

import android.content.Context
import android.content.SharedPreferences

/**
 * Gaspedal in Prozent des wirklichen Wegs. Der Sensor meldet losgelassen rund 16 % und erreicht auch beim Durchtreten keine 100 %.
 * Ganz durchgetreten sind es beim Vigo 69 % (am 01.01.2027 am Auto abgelesen). Meldet der Sensor später mehr, rückt der Vollanschlag nach.
 */
object Pedal {
    const val REST = 16f
    /** Knapp unter den angezeigten 69 %, damit der Anschlag sicher 100 % ergibt. */
    const val FULL = 68.5f
    @Volatile var full = Float.NaN; private set
    private var last = Float.NaN
    private var sp: SharedPreferences? = null

    fun load(c: Context) { if (sp == null) { sp = c.getSharedPreferences("pedal", Context.MODE_PRIVATE); full = sp!!.getFloat("full", Float.NaN) } }

    /** Zwei gleiche Messungen nacheinander sind nötig, damit ein Ausreißer nichts verstellt. */
    fun learn(raw: Float) {
        val x = minOf(raw, last); last = raw
        if (x.isNaN() || x > 100f) return
        // gleich sichern: das Radio beendet die App beim Ausschalten sofort
        if (x > top()) { full = x; sp?.edit()?.putFloat("full", x)?.commit() }
    }
    private fun top() = if (full.isNaN()) FULL else full
    fun pct(raw: Float) = ((raw - REST) / (top() - REST) * 100f).coerceIn(0f, 100f)
    internal fun reset() { full = Float.NaN; last = Float.NaN }
}
