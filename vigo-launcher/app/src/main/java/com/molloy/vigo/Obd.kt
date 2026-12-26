package com.molloy.vigo

import kotlin.math.sin

/**
 * Quelle der Motorwerte. Solange kein OBD-Adapter angeschlossen und geprüft ist, liefert sie
 * nur Beispielwerte ([live] = false); die Seiten kennzeichnen das sichtbar.
 * Die echte Abfrage (USB-Adapter, K-Line) und ihr Speicher kommen später an dieselbe Stelle.
 */
object Obd {
    val live = false
    /** Dauer der (Beispiel-)Fahrt in Sekunden. */
    const val TRIP = 42 * 60
    private fun now() = android.os.SystemClock.elapsedRealtime() / 1000.0
    fun get(key: String): Float = demo(key, now())

    /** [n] Werte über die letzten [sec] Sekunden, ältester zuerst. */
    fun series(key: String, sec: Int, n: Int): FloatArray { val t = now(); return FloatArray(n) { demo(key, t - sec.toDouble() * (n - 1 - it) / (n - 1)) } }

    // Fehlerspeicher – Beispiele, bis der Adapter liest
    val stored = listOf("P0299")
    val pending = listOf("P0110")
    const val frameCode = "P0299"
    val frame = listOf("Drehzahl" to "2450 U/min", "Tempo" to "86 km/h", "Motorlast" to "71 %", "Kühlmittel" to "88 °C", "Ansaugluft" to "46 °C", "Ladedruck" to "0,42 bar", "Raildruck" to "980 bar", "Gaspedal" to "64 %")
    val status = listOf("Motorlampe" to "an", "Gespeicherte Codes" to "1", "Vorläufige Codes" to "1", "Strecke seit dem letzten Löschen" to "1240 km", "Motorlaufzeit" to "42 min")

    private fun demo(key: String, t: Double): Float {
        fun s(period: Double) = sin(t * 6.283185 / period).toFloat()
        // schnelle Bewegung (Gas geben) mit langsamer Schwankung (Strecke)
        fun w(mid: Float, amp: Float) = mid + amp * (0.7f * s(14.0) + 0.3f * s(410.0))
        return when (key) {
            "rpm" -> w(2150f, 350f)
            "cons" -> w(8.4f, 1.6f)
            "avg" -> 8.9f + 0.1f * s(800.0)
            "avgTank" -> 9.3f
            "used" -> 4.2f * ((t % TRIP) / TRIP).toFloat()
            "cost" -> 135f * ((t % TRIP) / TRIP).toFloat()
            "tank" -> 2.5f - 0.1f * s(9000.0)
            "boost" -> w(0.85f, 0.2f)
            "cool" -> 92f + 5f * s(900.0)
            "atf" -> 78f + 6f * s(1300.0)
            "rail" -> w(800f, 120f)
            "railSoll" -> w(850f, 120f)
            "bat" -> 13.9f + 0.15f * s(300.0)
            "load" -> w(42f, 9f)
            "inj" -> w(24.5f, 5f)
            "maf" -> w(52f, 10f)
            "iat" -> 44f + 4f * s(700.0)
            "pedal" -> w(31f, 8f)
            "egr" -> 18f + 6f * s(120.0)
            "vnt" -> w(46f, 6f)
            "alt" -> 48f + 7f * s(200.0)
            "zyl1" -> -0.8f + 0.2f * s(500.0)
            "zyl2" -> 1.4f + 0.2f * s(600.0)
            "zyl3" -> 5.1f + 0.1f * s(700.0)
            "zyl4" -> -1.9f + 0.2f * s(800.0)
            else -> 0f
        }
    }
}
