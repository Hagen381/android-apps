package com.molloy.vigo

import kotlin.math.sin

/**
 * Quelle der Motorwerte. Solange kein OBD-Adapter angeschlossen und geprüft ist, liefert sie
 * nur Beispielwerte ([live] = false); die Seiten kennzeichnen das sichtbar.
 * Die echte Abfrage (USB-Adapter, K-Line) kommt später an dieselbe Stelle.
 */
object Obd {
    val live = false
    fun get(key: String): Float {
        val t = android.os.SystemClock.elapsedRealtime() / 1000f
        fun w(mid: Float, amp: Float, period: Float) = mid + amp * sin(t * 6.283f / period)
        return when (key) {
            "rpm" -> w(2150f, 350f, 14f)
            "cons" -> w(8.4f, 1.6f, 14f)
            "tank" -> 2.5f              // 0 = leer, 4 = voll
            "boost" -> w(0.85f, 0.2f, 14f)
            "cool" -> 97f
            "atf" -> 78f
            "rail" -> w(800f, 120f, 14f)
            "railSoll" -> w(850f, 120f, 14f)
            "bat" -> 13.9f
            "load" -> w(42f, 9f, 14f)
            "inj" -> w(24.5f, 5f, 14f)
            "maf" -> w(52f, 10f, 14f)
            "iat" -> 44f
            "pedal" -> w(31f, 8f, 14f)
            "egr" -> 18f
            "vnt" -> w(46f, 6f, 14f)
            "alt" -> 48f
            "zyl1" -> -0.8f
            "zyl2" -> 1.4f
            "zyl3" -> 5.0f
            "zyl4" -> -1.9f
            else -> 0f
        }
    }
}
