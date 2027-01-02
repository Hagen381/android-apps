package com.molloy.navi

import java.io.ByteArrayOutputStream

/**
 * Gleichmäßige Fingerbewegung: Das WLAN liefert die Berührungen stoßweise. Android misst das Tempo aber an der Ankunftszeit,
 * darum rollte eine Liste nach dem Loslassen mal viel zu weit und mal gar nicht. Das Radio schickt die echte Zeit mit,
 * hier wird der ursprüngliche Takt wiederhergestellt.
 */
class TouchTakt {
    private var base = 0L        // kleinster Abstand Ankunft minus Radio-Zeit = schnellster Weg
    private var lag = 0.0        // übliche Verspätung im WLAN (ms)
    private var lastT = 0L; private var lastOut = 0L; private var first = true

    /** Wann die Berührung mit Radio-Zeit [t] weitergegeben wird, wenn sie um [arrival] ankam. */
    fun due(t: Long, arrival: Long): Long {
        val off = arrival - t
        // Neu ansetzen nach Verbindungsaufbau oder Uhrensprung; sonst darf der schnellste Weg langsam nachwandern
        if (first || off < base - 5000 || off > base + 5000 || t < lastT) { base = off; lag = 0.0; lastT = t; lastOut = arrival; first = false; return arrival }
        base = if (off < base) off else base + minOf(off - base, (t - lastT) / 1000)
        val late = (off - base).coerceIn(0, MAX)
        lag = maxOf(late.toDouble(), lag * 0.98)
        // Zielzeit mit Polster; Rückstand nur sanft aufholen, damit die Bewegung nie schneller wird als der Finger
        val want = t + base + lag.toLong()
        val out = maxOf(arrival, want, lastOut + minOf((t - lastT) * 9 / 10, MAX)).coerceAtMost(arrival + MAX)
        lastT = t; lastOut = maxOf(out, lastOut)
        return lastOut
    }

    companion object {
        const val MAX = 120L

        /** Länge des Steuerbefehls am Anfang von [b] (ab [p], [n] Bytes da); 0 = noch unvollständig, -1 = unbekannt. */
        fun length(b: ByteArray, p: Int, n: Int): Int {
            if (n < 1) return 0
            val len = when (b[p].toInt()) { 0 -> 14; 2 -> 32; 10 -> 2; 16 -> if (n < 2) return 0 else 2 + (b[p + 1].toInt() and 0xFF); 21 -> 5; else -> return -1 }
            return if (n >= len) len else 0
        }
        /** Radio-Zeit einer Berührung (steht im sonst leeren Feld „Taste“) oder 0 bei älterer Radio-App. */
        fun time(b: ByteArray, p: Int): Long = (24..27).fold(0L) { a, i -> (a shl 8) or (b[p + i].toLong() and 0xFF) }
        fun clearTime(b: ByteArray, p: Int) { for (i in 24..27) b[p + i] = 0 }
    }

    /** Zerlegt den Datenstrom in ganze Befehle. Bei einem unbekannten Befehl geht ab da alles unverändert durch. */
    class Split(private val out: (ByteArray) -> Unit) {
        private var rest = ByteArray(0); private var raw = false
        fun feed(buf: ByteArray, n: Int) {
            if (raw) { out(buf.copyOf(n)); return }
            val b = ByteArrayOutputStream().apply { write(rest); write(buf, 0, n) }.toByteArray(); var p = 0
            while (p < b.size) {
                val l = length(b, p, b.size - p)
                if (l < 0) { raw = true; out(b.copyOfRange(p, b.size)); rest = ByteArray(0); return }
                if (l == 0) break
                out(b.copyOfRange(p, p + l)); p += l
            }
            rest = b.copyOfRange(p, b.size)
        }
    }
}
