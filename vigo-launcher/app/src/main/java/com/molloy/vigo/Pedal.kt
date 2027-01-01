package com.molloy.vigo

import android.content.Context
import android.content.SharedPreferences

/**
 * Gaspedal in Prozent des wirklichen Wegs. Der Sensor meldet losgelassen rund 16 % und erreicht auch beim Durchtreten keine 100 %.
 * Den Vollanschlag lernt die App selbst: bei stehendem Motor einmal ganz durchtreten. Ein höherer Wert hebt ihn später weiter an.
 */
object Pedal {
    const val REST = 16f
    /** Annahme, bis einmal durchgetreten wurde. */
    const val GUESS = 80f
    @Volatile var full = Float.NaN; private set
    private var last = Float.NaN
    private var sp: SharedPreferences? = null

    fun load(c: Context) { if (sp == null) { sp = c.getSharedPreferences("pedal", Context.MODE_PRIVATE); full = sp!!.getFloat("full", Float.NaN) } }

    /** Zwei gleiche Messungen nacheinander sind nötig, damit ein Ausreißer nichts verstellt. */
    fun learn(raw: Float, engineOff: Boolean) {
        val x = minOf(raw, last); last = raw
        if (x.isNaN() || x > 100f) return
        val up = if (full.isNaN()) (engineOff && x >= 50f) || x > GUESS else x > full
        // gleich sichern: das Radio beendet die App beim Ausschalten sofort
        if (up) { full = x; sp?.edit()?.putFloat("full", x)?.commit() }
    }
    fun pct(raw: Float) = ((raw - REST) / ((if (full.isNaN()) GUESS else full) - REST) * 100f).coerceIn(0f, 100f)
    internal fun reset() { full = Float.NaN; last = Float.NaN }
}
