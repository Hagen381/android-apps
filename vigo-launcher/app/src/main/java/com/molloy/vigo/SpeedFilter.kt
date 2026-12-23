package com.molloy.vigo

import kotlin.math.abs

/**
 * Hält GPS-Ausreißer vom Tacho fern. Ein Wert, der ohne Weiteres möglich ist, gilt sofort.
 * Sprünge, Losfahren aus dem Stand und die ersten Werte nach einer Lücke müssen sich erst
 * durch mehrere passende Messungen hintereinander bestätigen.
 */
class SpeedFilter {
    private var out = 0f        // angezeigtes Tempo
    private var cand = -1f      // noch unbestätigter Wert
    private var hits = 0
    private var last = 0L
    private var count = 0       // Messungen seit der ersten Ortung oder der letzten Lücke

    /** [kmh] Rohwert, [t] Zeit der Messung in ms, [acc] Genauigkeit in Metern. Liefert das Tempo für die Anzeige. */
    fun add(kmh: Float, t: Long, acc: Float): Float {
        val v = if (kmh < 3f) 0f else kmh
        val dt = ((t - last) / 1000f).coerceIn(0.2f, 5f)
        if (last == 0L || t - last > 5000 || t < last) { out = 0f; clear(); count = 0 }
        last = t; count++
        if (v == 0f && out < 12f) return take(0f)
        // Ein Pkw beschleunigt höchstens etwa 18 km/h und bremst höchstens etwa 45 km/h pro Sekunde
        if (out > 0f && v - out <= 18f * dt + 4f && out - v <= 45f * dt + 6f) return take(v)
        hits = if (cand >= 0f && abs(v - cand) <= 15f * dt + 5f) hits + 1 else 1
        cand = v
        // Losfahren soll schnell erscheinen; kurz nach der ersten Ortung und bei schlechtem Empfang strenger
        val need = if (acc > 30f) 5 else if (out == 0f && v <= 12f && count > 10) 2 else 3
        return if (hits >= need) take(v) else out
    }

    private fun take(v: Float): Float { out = v; clear(); return v }
    private fun clear() { cand = -1f; hits = 0 }
}
