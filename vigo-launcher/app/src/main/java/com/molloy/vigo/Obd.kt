package com.molloy.vigo

import android.os.SystemClock
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.sin

/**
 * Quelle der Motorwerte. Ohne Adapter liefert sie nur Beispielwerte ([live] = false); die Seiten kennzeichnen das sichtbar.
 * Mit Adapter gibt es keine Beispiele mehr: Was das Auto nicht liefert, ist NaN und erscheint als Strich.
 */
object Obd : ObdSink {
    const val OFF = 0; const val ADAPTER = 1; const val ECU = 2
    @Volatile var state = OFF; private set
    /** Zählt bei jeder Änderung von Zustand oder Fehlercodes hoch. */
    @Volatile var rev = 0; private set
    val live get() = state != OFF
    val label get() = when (state) { ECU -> "OBD ● verbunden"; ADAPTER -> "OBD ○ kein Signal"; else -> "Nur Beispielwerte" }

    private const val FRESH = 30_000L
    private val SLOW = setOf("baro", "kmMil", "kmClear")
    private const val STEP = 2000L
    private const val SLOTS = 5400        // drei Stunden
    private class Val(val t: Long, val v: Float)
    private val vals = ConcurrentHashMap<String, Val>()
    private val hist = HashMap<String, FloatArray>()
    private var slot = -1L
    private var t0 = 0L
    private var level = AcLevel()
    /** Preis je Liter der letzten Tankung. */
    @Volatile var price = Float.NaN
    /** So viele Gänge zeigt die Gangleiste: vier, mehr nur, wenn das Auto einen höheren meldet (auf der ersten Fahrt kamen 1 bis 4). */
    @Volatile var gears = 4; private set
    /** Die Seite „Motor“ ist offen: Drehzahl, Ladedruck und Gaspedal öfter abfragen. */
    @Volatile var fast = false

    private fun ms() = SystemClock.elapsedRealtime()
    private fun now() = ms() / 1000.0
    /** Dauer der (Beispiel-)Fahrt in Sekunden. */
    const val TRIP = 42 * 60
    val seconds get() = if (!live) TRIP else ((ms() - t0) / 1000).toInt().coerceIn(60, (SLOTS * STEP / 1000).toInt())

    @Synchronized fun link(s: Int) {
        if (s == state) return
        if (state == OFF) { t0 = ms(); level = AcLevel(); hist.clear(); slot = -1 }
        if (s != ECU) { vals.clear(); codesRead = false; pendingRead = false; storedNow = emptyList(); pendingNow = emptyList(); lamp = null; frameNow = "" to emptyMap() }
        state = s; rev++
    }

    @Synchronized override fun put(key: String, v: Float) {
        val t = ms()
        if (key == "ac") {
            val run = (recent("rpm", 10_000) ?: 0f) > 300f; Klima.add(v > 0f, run); level.add(t, v > 0f, run)
            val x = level.pct(t); raw("acOn", level.on(t), t); raw("ac", x, t); raw("acL", x / 100 * Klima.COMP, t); return
        }
        if (key == "pedal") { raw(key, Pedal.pct(v), t); return }
        raw(key, v, t)
        when (key) {
            // Ladedruck = Druck im Ansaugrohr minus Luftdruck draußen
            "gear" -> if (v in 5f..6f) gears = maxOf(gears, v.toInt())
            "map" -> raw("boost", ((v - (fresh("baro").takeIf { !it.isNaN() } ?: 101f)) / 100f).coerceAtLeast(0f), t)
            "rpm" -> fresh("inj").takeIf { !it.isNaN() }?.let { q ->
                val kmh = fresh("kmh"); Sprit.add(t, q, v, kmh); val trip = Sprit.trip
                raw("cons", trip.per100(q, v, kmh), t); raw("lph", trip.perHour(q, v), t); raw("avg", trip.average, t); raw("avgTank", Sprit.tank.average, t); raw("used", trip.liters.toFloat(), t); raw("cost", trip.liters.toFloat() * price, t)
            }
        }
    }
    private fun raw(key: String, v: Float, t: Long) {
        vals[key] = Val(t, v)
        if (live && !v.isNaN() && key in Peaks.keys && (recent("rpm", 10_000) ?: 0f) > 300f) Peaks.add(key, v, recent("kmh", 10_000) ?: Float.NaN, System.currentTimeMillis())
        val s = t / STEP
        if (slot < 0) slot = s
        // übersprungene Zeit bleibt leer
        if (s > slot) { for (a in hist.values) for (i in maxOf(slot + 1, s - SLOTS + 1)..s) a[(i % SLOTS).toInt()] = Float.NaN; slot = s }
        hist.getOrPut(key) { FloatArray(SLOTS) { Float.NaN } }[(s % SLOTS).toInt()] = v
    }
    private fun fresh(key: String): Float = vals[key]?.takeIf { ms() - it.t < if (key in SLOW) 600_000L else FRESH }?.v ?: Float.NaN

    fun get(key: String): Float = if (live) fresh(key) else demo(key, now())

    /** [n] Werte über die letzten [sec] Sekunden, ältester zuerst; NaN = nichts gemessen. */
    @Synchronized fun series(key: String, sec: Int, n: Int): FloatArray {
        if (!live) { val t = now(); return FloatArray(n) { demo(key, t - sec.toDouble() * (n - 1 - it) / (n - 1)) } }
        val a = hist[key] ?: return FloatArray(n) { Float.NaN }
        val end = ms() / STEP; val w = sec * 1000.0 / STEP / (n - 1)
        return FloatArray(n) { i ->
            // jüngster Wert im Abschnitt; langsame Werte kommen nur etwa alle 16 s, darum bis 20 s zurück
            val at = (end - w * (n - 1 - i)).toLong(); var x = Float.NaN
            for (k in 0..maxOf(10, w.toInt())) { val s = at - k; if (s < 0 || s > slot || s <= slot - SLOTS) continue; x = a[(s % SLOTS).toInt()]; if (!x.isNaN()) break }
            x
        }
    }

    // Fehlerspeicher – Beispiele, bis der Adapter liest
    @Volatile private var storedNow = emptyList<String>(); @Volatile private var pendingNow = emptyList<String>()
    @Volatile private var lamp: Boolean? = null
    @Volatile private var frameNow: Pair<String, Map<String, Float>> = "" to emptyMap()
    /** false = Adapter steckt, aber das Auto hat diese Liste (noch) nicht herausgegeben. */
    @Volatile var codesRead = false; private set
    @Volatile var pendingRead = false; private set
    @Synchronized override fun codes(stored: List<String>?, pending: List<String>?, lamp: Boolean?, frameCode: String, frame: Map<String, Float>) {
        codesRead = stored != null; pendingRead = pending != null; storedNow = stored.orEmpty(); pendingNow = pending.orEmpty(); this.lamp = lamp; frameNow = frameCode to frame; rev++
    }
    val lampOn get() = lamp == true
    val stored: List<String> get() = if (live) storedNow else listOf("P0299")
    val pending: List<String> get() = if (live) pendingNow else listOf("P0110")
    val frameCode: String get() = if (live) frameNow.first else "P0299"
    val frame: List<Pair<String, String>> get() = if (live) frameNow.second.mapNotNull { (k, v) -> NAMES[k]?.let { (n, u, d) -> n to "%.${d}f %s".format(java.util.Locale.GERMANY, v, u) } }
        else listOf("Drehzahl" to "2450 U/min", "Tempo" to "86 km/h", "Motorlast" to "71 %", "Kühlmittel" to "88 °C", "Ansaugluft" to "46 °C", "Ladedruck" to "0,42 bar", "Raildruck" to "980 bar", "Gaspedal" to "64 %")
    private val NAMES = mapOf("rpm" to Triple("Drehzahl", "U/min", 0), "kmh" to Triple("Tempo", "km/h", 0), "load" to Triple("Motorlast", "%", 0), "cool" to Triple("Kühlmittel", "°C", 0), "iat" to Triple("Ansaugluft", "°C", 0),
        "map" to Triple("Druck im Ansaugrohr", "kPa", 0), "maf" to Triple("Luftmasse", "g/s", 1), "rail" to Triple("Raildruck", "bar", 0), "egr" to Triple("AGR-Ventil", "%", 0), "bat" to Triple("Batterie", "V", 1), "pedal" to Triple("Gaspedal", "%", 0))
    private fun n(key: String, u: String) = fresh(key).let { if (it.isNaN()) "–" else "%.0f %s".format(java.util.Locale.GERMANY, it, u) }
    fun runtime() = if (!live) "42 min" else fresh("run").let { if (it.isNaN()) "–" else "${(it / 60).toInt()} min" }
    /** Wie [fresh], aber nur, wenn der Wert höchstens [max] ms alt ist. */
    private fun recent(key: String, max: Long) = vals[key]?.takeIf { live && ms() - it.t < max }?.v
    /** Tempo vom Auto in km/h; null = kein aktueller Wert, dann springt das GPS ein. */
    fun speed(): Float? = recent("kmh", 4000)
    /** Eingelegter Gang der Automatik; null = unbekannt oder Motor aus. */
    fun gearNow(): Int? = recent("gear", 6000)?.toInt()?.takeIf { it in 1..6 && (recent("rpm", 6000) ?: 0f) > 0f }
    fun gear() = if (!live) "4" else gearNow()?.toString() ?: "–"
    val status: List<Pair<String, String>> get() = if (live) listOf("Motorlampe" to when (lamp) { true -> "an"; false -> "aus"; null -> "–" }, "Gespeicherte Codes" to if (codesRead) "${stored.size}" else "–",
            "Vorläufige Codes" to if (pendingRead) "${pending.size}" else "–", "Strecke mit Motorlampe an" to n("kmMil", "km"), "Strecke seit dem letzten Löschen" to n("kmClear", "km"), "Motorlaufzeit" to runtime())
        else listOf("Motorlampe" to "an", "Gespeicherte Codes" to "1", "Vorläufige Codes" to "1", "Strecke seit dem letzten Löschen" to "1240 km", "Motorlaufzeit" to "42 min")

    private fun demo(key: String, t: Double): Float {
        fun s(period: Double) = sin(t * 6.283185 / period).toFloat()
        // schnelle Bewegung (Gas geben) mit langsamer Schwankung (Strecke)
        fun w(mid: Float, amp: Float) = mid + amp * (0.7f * s(14.0) + 0.3f * s(410.0))
        return when (key) {
            "rpm" -> w(2150f, 350f)
            "kmh" -> w(82f, 9f)
            "lph" -> w(7.1f, 1.8f)
            "cons" -> w(8.4f, 1.6f)
            "avg" -> 8.9f + 0.1f * s(800.0)
            "avgTank" -> 9.3f
            "used" -> 4.2f * ((t % TRIP) / TRIP).toFloat()
            "cost" -> 135f * ((t % TRIP) / TRIP).toFloat()
            "tank" -> 2.5f - 0.1f * s(9000.0)
            "boost" -> w(0.85f, 0.2f)
            "acOn" -> 1f
            "ac" -> 55f + 12f * s(260.0)
            "acL" -> (55f + 12f * s(260.0)) / 100 * Klima.COMP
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
            "fuelT" -> 48f + 3f * s(900.0)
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
