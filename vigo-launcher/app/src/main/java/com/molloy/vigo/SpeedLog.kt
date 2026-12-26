package com.molloy.vigo

/** Fahrtdaten aus dem GPS. Läuft weiter, solange Vigo Start lebt; gezählt wird nur bei geöffneter Tacho-Seite. */
class SpeedLog(private val cap: Int = 10_800) {
    private val ts = LongArray(cap); private val vs = FloatArray(cap)
    private var head = 0; private var size = 0
    var top = 0f; private set
    var meters = 0.0; private set
    var driveMs = 0L; private set
    var standMs = 0L; private set
    /** 0–100 km/h in Sekunden, 0 = noch nicht gemessen. */
    var last100 = 0f; private set
    var best100 = 0f; private set
    private var stopAt = 0L; private var runMax = 0f; private var running = false

    fun reset() { head = 0; size = 0; top = 0f; meters = 0.0; driveMs = 0; standMs = 0; last100 = 0f; best100 = 0f; running = false; stopAt = 0; runMax = 0f }

    /** [v] gefiltertes Tempo, [raw] ungefiltertes Tempo, [m] Strecke seit der letzten Messung, [t] Zeit in ms. */
    fun add(v: Float, raw: Float, m: Double, t: Long) {
        val i = (head - 1 + cap) % cap
        val pt = if (size > 0) ts[i] else 0L; val pv = if (size > 0) vs[i] else 0f
        val dt = t - pt
        val linked = size > 0 && dt in 1..5000
        if (linked) { if (v > 0f) driveMs += dt else standMs += dt }
        if (v > 0f) meters += m
        if (v > top) top = v
        // Beschleunigung: Start ist die letzte Messung im Stand, das Ende wird zwischen zwei Messungen berechnet
        if (!linked) { running = false; stopAt = 0L }
        if (v == 0f && raw < 3f) { stopAt = t; running = false }
        else if (v > 0f) {
            if (pv == 0f && stopAt > 0L && linked) { running = true; runMax = 0f }
            if (running) {
                if (v < runMax - 5f) running = false
                else if (v >= 100f) {
                    val end = if (v > pv && pv < 100f) pt + (dt * (100f - pv) / (v - pv)).toLong() else t
                    last100 = (end - stopAt) / 1000f
                    if (best100 == 0f || last100 < best100) best100 = last100
                    running = false
                }
                runMax = maxOf(runMax, v)
            }
        }
        ts[head] = t; vs[head] = v; head = (head + 1) % cap; if (size < cap) size++
    }

    val average: Float get() = if (driveMs < 1000) 0f else (meters / driveMs * 3600).toFloat()
    fun seconds(now: Long): Int = if (size == 0) 60 else ((now - ts[(head - size + cap) % cap]) / 1000).toInt().coerceAtLeast(60)

    /** [n] Punkte über die letzten [sec] Sekunden; NaN, wo nichts gemessen wurde. */
    fun series(sec: Int, n: Int, now: Long): FloatArray {
        val out = FloatArray(n) { Float.NaN }
        val from = now - sec * 1000L; val w = sec * 1000.0 / (n - 1)
        // Lücken bis zu 5 s überbrücken, längere bleiben leer
        val reach = maxOf(1, Math.ceil(5000 / w).toInt())
        for (k in 0 until size) {
            val i = (head - size + k + cap) % cap
            if (ts[i] < from) continue
            val x = ((ts[i] - from) / w).toInt().coerceIn(0, n - 1)
            for (q in x until minOf(n, x + reach)) out[q] = vs[i]
        }
        return out
    }
    companion object { val now = SpeedLog(); val slope = SpeedLog(7200); val height = SpeedLog(7200) }
}
