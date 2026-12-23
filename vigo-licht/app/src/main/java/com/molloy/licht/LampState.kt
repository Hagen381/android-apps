package com.molloy.licht

/** Eingestellter Zustand einer Leiste. Die Steuergeräte melden nichts zurück: es ist der zuletzt gesendete Stand. */
data class LampState(val on: Boolean, val color: Int, val bright: Int, val mode: Int, val speed: Int) {
    fun text(sep: String = ",") = listOf(if (on) "1" else "0", String.format(java.util.Locale.ROOT, "%06X", color), "$bright", "$mode", "$speed").joinToString(sep)

    /** Zustand nach einem Befehl (on, off, color, bright, mode, speed). */
    fun after(cmd: String, a: Int = 0, b: Int = 0, c: Int = 0): LampState = when (cmd) {
        "on" -> copy(on = true)
        "off" -> copy(on = false)
        "color" -> copy(on = true, color = (a shl 16) or (b shl 8) or c, mode = -1)
        "bright" -> copy(bright = a.coerceIn(0, 100))
        "mode" -> copy(on = true, mode = a.coerceIn(0, 28))
        "speed" -> copy(speed = a.coerceIn(0, 100))
        else -> this
    }

    /** Sieht am Auto gleich aus: bei Effekten zählt die gemerkte Farbe nicht, bei fester Farbe das Tempo nicht. */
    fun looksLike(o: LampState) = on == o.on && bright == o.bright && mode == o.mode && (if (mode in 0..28) speed == o.speed else color == o.color)

    /** Farben für die Anzeige: eine bei fester Farbe, mehrere bei bunten Effekten. */
    fun colors(): List<Int> = when (mode) {
        7, 9 -> BASE.take(3)
        8, 10, 21 -> BASE
        in 11..17 -> listOf(BASE[mode - 11])
        in 22..28 -> listOf(BASE[mode - 22])
        18 -> listOf(BASE[0], BASE[1]); 19 -> listOf(BASE[0], BASE[2]); 20 -> listOf(BASE[1], BASE[2])
        else -> listOf(color)
    }

    /** Kurz in Worten, z. B. „Rot“, „Pulsieren Blau“, „aus“. */
    fun words(): String = if (!on) "aus" else when (mode) {
        7 -> "Sprung 3"; 8 -> "Sprung 7"; 9 -> "Fließend 3"; 10 -> "Fließend 7"
        in 11..17 -> "Pulsieren " + colorName(BASE[mode - 11])
        18 -> "Rot ↔ Grün"; 19 -> "Rot ↔ Blau"; 20 -> "Grün ↔ Blau"; 21 -> "Blitzen bunt"
        in 22..28 -> "Blitzen " + colorName(BASE[mode - 22])
        ALT -> "Wechselspiel " + colorName(color)
        in 0..Int.MAX_VALUE -> "Effekt"
        else -> colorName(color)
    }
    fun detail(): String = if (!on) "" else "Helligkeit $bright %" + if (mode in 0..28) " · Tempo $speed %" else ""

    companion object {
        /** Kennung für das Wechselspiel der App (kein Effekt der Steuergeräte). */
        const val ALT = 199
        private val BASE = listOf(0xFF0000, 0x00FF00, 0x0000FF, 0xFFFF00, 0x00FFFF, 0xFF00FF, 0xFFFFFF)
        private val NAMES = listOf(0xFF0000 to "Rot", 0xFF4000 to "Rotorange", 0xFF9000 to "Orange", 0xFFE000 to "Gelb", 0xFFFF00 to "Gelb", 0x00FF00 to "Grün",
            0x00FFA0 to "Türkis", 0x00FFFF to "Cyan", 0x0060FF to "Hellblau", 0x0000FF to "Blau", 0x7000FF to "Violett", 0xFF00FF to "Magenta", 0xFF00C0 to "Pink",
            0xFFB060 to "Warmweiß", 0xFFFFFF to "Weiß")

        fun colorName(c: Int): String = NAMES.minByOrNull { (n, _) ->
            var s = 0
            for (sh in listOf(16, 8, 0)) { val d = (n shr sh and 255) - (c shr sh and 255); s += d * d }
            s
        }!!.second

        fun parse(p: List<String>): LampState? {
            if (p.size < 5) return null
            return LampState(p[0].trim() == "1", p[1].trim().toIntOrNull(16) ?: return null, p[2].trim().toIntOrNull() ?: return null,
                p[3].trim().toIntOrNull() ?: return null, p[4].trim().toIntOrNull() ?: return null)
        }

        /** „A=1/1/FF0000/100/-1/50“ aus der Antwort: verbunden und Zustand der Leiste [name]. */
        fun zone(answer: String, name: String): Pair<Boolean, LampState>? {
            val f = answer.split(",").map { it.trim() }.firstOrNull { it.startsWith("$name=") }?.substring(name.length + 1)?.split("/") ?: return null
            return parse(f.drop(1))?.let { (f[0] == "1") to it }
        }
    }
}

/** Reihenfolge der Rückwärtsgang-Meldungen (Nummer = Laufzeit des Radios in ms). */
object RevOrder {
    /** true = schon ausgeführt oder von einer neueren Meldung überholt. Viel kleinere Nummer = Radio neu gestartet, gilt also. */
    fun skip(id: Long, last: Long) = id == last || (id < last && last - id < 60_000)
}
