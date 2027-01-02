package com.molloy.navi

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.File
import java.io.InputStream
import java.net.Socket
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.zip.CRC32
import java.util.zip.GZIPInputStream
import kotlin.math.abs

/**
 * Ablage der Fahrdaten am Handy. Das Radio liefert gepackte Stücke, der Rechner holt sie ab.
 * Eine Zeile Befehl je Verbindung:
 *   STUECK <Name> <Länge>  + Bytes      -> OK <Name>   (erst danach löscht das Radio)
 *   LISTE <Schlüssel>                   -> je Datei „Name Größe Änderungszeit“, dann ENDE
 *   HOLE <Schlüssel> <Name>             -> Länge, dann die Bytes
 * Der erste Rechner, der fragt, legt den Schlüssel fest; andere Geräte im Netz bekommen nichts.
 * Die Stücke enthalten nur Motorwerte, keinen Ort. Diese Datei wird auch im Test von Vigo Start mit übersetzt.
 */
class Fahrten(private val dir: File, private val log: (String) -> Unit = {}, private val now: () -> Long = System::currentTimeMillis) {
    companion object {
        const val PORT = 27188
        const val MAX_PIECE = 5_000_000L
        const val MAX_ALL = 300_000_000L
        const val KEEP_DAYS = 90L
        /** So lange Pause trennt zwei Fahrten. */
        const val GAP_MIN = 30L
        /** Bei jeder Änderung an [Auswertung] erhöhen, dann rechnet das Handy die vorhandenen Fahrten neu. */
        private const val STAND = "2"
        /** Beginn, Ende und Prüfsumme der gepackten Bytes stehen im Namen: Doppelt geschickte Stücke fallen nicht ins Gewicht. */
        val PIECE = Regex("""(\d{8}-\d{6})_(\d{8}-\d{6})_([0-9a-f]{8})\.gz""")
        private val TRIP = Regex("""fahrt_(\d{8}-\d{6})\.json""")
        private val T = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
        fun time(s: String): LocalDateTime = LocalDateTime.parse(s, T)
        fun crc(b: ByteArray) = "%08x".format(CRC32().apply { update(b) }.value)
    }
    private class Piece(val f: File) { val m = PIECE.matchEntire(f.name)!!.groupValues; val from = time(m[1]); val to = time(m[2]) }

    fun handle(s: Socket) = s.use {
        it.soTimeout = 15_000
        val i = DataInputStream(it.getInputStream().buffered()); val o = it.getOutputStream().buffered()
        val q = line(i).split(' ')
        when {
            q[0] == "STUECK" && q.size == 3 -> o.write((try { take(q[1], q[2].toLong(), i) } catch (e: Exception) { "FEHLER ${e.javaClass.simpleName}" } + "\n").toByteArray())
            q[0] == "LISTE" && q.size == 2 -> if (!key(q[1])) o.write("FEHLER Schluessel\n".toByteArray()) else {
                for (f in files()) o.write("${f.name} ${f.length()} ${f.lastModified()}\n".toByteArray()); o.write("ENDE\n".toByteArray()) }
            q[0] == "HOLE" && q.size == 3 -> { val f = if (key(q[1])) files().firstOrNull { x -> x.name == q[2] } else null
                if (f == null) o.write("FEHLER\n".toByteArray()) else f.readBytes().let { b -> o.write("${b.size}\n".toByteArray()); o.write(b) } }
            else -> o.write("FEHLER Befehl\n".toByteArray())
        }
        o.flush()
    }
    private fun line(i: InputStream): String { val b = ByteArrayOutputStream(); while (b.size() < 200) { val c = i.read(); if (c < 0 || c == 10) break; b.write(c) }; return b.toString("UTF-8").trim() }
    private fun files() = dir.listFiles().orEmpty().filter { PIECE.matches(it.name) || TRIP.matches(it.name) }.sortedBy { it.name }

    @Synchronized private fun key(k: String): Boolean {
        if (!Regex("[0-9a-f]{32}").matches(k)) return false
        val f = File(dir, "schluessel"); if (!f.exists()) { dir.mkdirs(); f.writeText(k); log("Fahrdaten: Rechner gemerkt") }
        return f.readText().trim() == k
    }

    private fun take(name: String, len: Long, i: DataInputStream): String {
        val m = PIECE.matchEntire(name) ?: return "FEHLER Name"
        if (len !in 1..MAX_PIECE) return "FEHLER Groesse"
        time(m.groupValues[1]); time(m.groupValues[2])
        dir.mkdirs(); if (files().sumOf { it.length() } > MAX_ALL) return "FEHLER voll"
        val b = ByteArray(len.toInt()); i.readFully(b)
        if (crc(b) != m.groupValues[3]) return "FEHLER Pruefsumme"
        synchronized(this) { val f = File(dir, name); if (!f.exists()) {
            val t = File(dir, "$name.neu"); t.writeBytes(b); if (!t.renameTo(f)) return "FEHLER Speichern"
            log("Fahrdaten: $name, ${b.size / 1024 + 1} KB")
            try { sum(name) } catch (e: Exception) { log("Zusammenfassung: ${e.message}") }
            clean()
        } }
        return "OK $name"
    }

    /** Stücke, zwischen denen höchstens [GAP_MIN] Minuten liegen, sind eine Fahrt. */
    private fun trips(): List<List<Piece>> {
        val r = ArrayList<MutableList<Piece>>(); var end: LocalDateTime? = null
        for (p in files().filter { PIECE.matches(it.name) }.map { Piece(it) }.sortedBy { it.from }) {
            if (end == null || p.from.isAfter(end.plusMinutes(GAP_MIN))) { r += mutableListOf(p); end = p.to } else { r.last() += p; if (p.to.isAfter(end)) end = p.to }
        }
        return r
    }
    private fun sum(name: String) = sum(trips().first { t -> t.any { it.f.name == name } })
    /** Beim Start der Brücke: aufräumen und nach einer neuen Auswertung alles neu rechnen. */
    @Synchronized fun begin() {
        clean(); val f = File(dir, "stand"); if (!dir.exists() || f.exists() && f.readText() == STAND) return
        for (g in trips()) try { sum(g) } catch (e: Exception) { log("Zusammenfassung: ${e.message}") }
        f.writeText(STAND); log("Fahrdaten neu ausgewertet")
    }
    private fun sum(g: List<Piece>) {
        val a = g.first().m[1]; val end = g.maxOf { it.to }
        val x = Auswertung(); for (p in g) GZIPInputStream(p.f.inputStream()).bufferedReader().useLines { l -> l.take(200_000).forEach(x::line) }
        val t = File(dir, "fahrt.neu"); t.writeText(x.json(time(a), end)); t.renameTo(File(dir, "fahrt_$a.json"))
        // Kam ein früheres Stück nach, beginnt die Fahrt jetzt früher: alte Zusammenfassung weg
        for (f in files()) { val s = TRIP.matchEntire(f.name)?.groupValues?.get(1) ?: continue; if (s != a && time(s).isAfter(time(a)) && !time(s).isAfter(end)) f.delete() }
    }
    /** Rohdaten alter Fahrten löschen, immer die ganze Fahrt; die Zusammenfassungen bleiben. */
    @Synchronized fun clean() {
        val old = LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(now()), java.time.ZoneId.systemDefault()).minusDays(KEEP_DAYS)
        for (t in trips()) if (t.maxOf { it.to }.isBefore(old)) t.forEach { it.f.delete() }
    }
}

/** Rechnet aus dem Mitschnitt einer Fahrt die Kennwerte. Nicht Gemessenes fehlt im Ergebnis. */
class Auswertung {
    private class Mean { var n = 0; var s = 0.0; fun add(v: Double) { n++; s += v }; fun get(min: Int = 1) = if (n < min) null else s / n }
    private val now = HashMap<String, Pair<Long, Double>>(); private val max = HashMap<String, Double>(); private val mean = HashMap<String, Mean>()
    private var t = 0L; private var tRpm = 0L; private var tKmh = 0L
    private var km = 0.0; private var liters = 0.0; private var motor = 0L; private var idle = 0L; private var batMin: Double? = null
    private var coolStart: Double? = null; private var warmAt: Long? = null; private var first = 0L; private var onLast: Boolean? = null; private var acAt = 0L

    private fun m(k: String) = mean.getOrPut(k) { Mean() }
    private fun fresh(k: String, ms: Long) = now[k]?.takeIf { t - it.first in 0..ms }?.second

    fun line(l: String) {
        if (l.length < 28 || l[10] != ' ') return
        t = try { LocalDateTime.parse(l.substring(0, 10) + "T" + l.substring(11, 23)).toInstant(ZoneOffset.UTC).toEpochMilli() } catch (_: Exception) { return }
        val w = l.substring(24).split(' ', limit = 2); if (w.size < 2) return
        // neu: „21E6 61E6…“ oder Kurzform „210C1 610C…“, alt: „E6 61E6…“
        val id = when (w[0].length) { 2 -> w[0]; 4, 5 -> if (w[0].startsWith("21")) w[0].substring(2, 4) else return; else -> return }
        val h = w[1].substringBefore(';').split('|').map { it.replace(" ", "") }.firstOrNull { it.startsWith("61$id") && it.length % 2 == 0 } ?: return
        val b = try { IntArray(h.length / 2 - 2) { h.substring(it * 2 + 4, it * 2 + 6).toInt(16) } } catch (_: NumberFormatException) { return }
        fun w(i: Int) = (b[i] * 256 + b[i + 1]).toDouble()
        val n = b.size
        when (id) {
            "0C" -> if (n >= 2) rpm(w(0) / 4)
            "0D" -> if (n >= 1) kmh(b[0].toDouble())
            "0B" -> if (n >= 1) { put("map", b[0] * 64.0 / 51); val s = fresh("mapSoll", 1500); if (s != null && s > 130) m("ladedruck").add(now["map"]!!.second - s) }
            "05" -> if (n >= 1) cool(b[0] - 40.0)
            "0F" -> if (n >= 1) put("iat", b[0] - 40.0)
            "10" -> if (n >= 2) put("maf", w(0) / 100)
            "23" -> if (n >= 2) put("rail", w(0) / 10)
            "42" -> if (n >= 2) volt(w(0) / 1000)
            "AD" -> if (n >= 23) { put("inj", w(21) / 51.2)
                if (fresh("kmh", 5000) == 0.0 && (fresh("rpm", 5000) ?: 0.0) in 600.0..1000.0 && (fresh("cool", 60_000) ?: 0.0) >= 70) for (i in 1..4) m("zyl$i").add(b[16 + i] * 0.15625 - 10) }
            "DD" -> if (n >= 15) { put("fuelT", b[0] - 40.0); put("mapSoll", w(13) / 51.2); val p = fresh("map", 1500); if (p != null && w(13) / 51.2 > 130) m("ladedruck").add(p - w(13) / 51.2); if ((fresh("rpm", 5000) ?: 0.0) > 1200) m("vnt").add(b[3].toByte().toDouble()) }
            "DF" -> if (n >= 4) { val s = w(2) / 10; val r = fresh("rail", 800); if (r != null && s > 250 && (fresh("rpm", 5000) ?: 0.0) > 600) { m("rail").add(r - s); m("railAbs").add(abs(r - s) / s * 100) } }
            "DE" -> if (n >= 5 && running()) m("alt").add(b[4].toDouble())
            "B5" -> if (n >= 4) put("atf", w(2) / 256 - 40)
            // Klimakompressor (am Auto geprüft 02.01.2027). Er taktet: Die Anlage gilt als an, wenn er in der letzten Minute lief
            "E6" -> if (n >= 1 && running()) { val on = b[0] and 0x20 != 0; if (on) acAt = t; onLast = t - acAt < 60_000; m("kompressor").add(if (on) 100.0 else 0.0); m("klima").add(if (onLast == true) 100.0 else 0.0) }
        }
    }
    private fun running() = (fresh("rpm", 10_000) ?: 0.0) > 300
    /** Unmögliche Werte sind Lesefehler. */
    private fun put(k: String, v: Double) { if (v > (LIMIT[k] ?: 1e9)) return; now[k] = t to v; if (running() && v > (max[k] ?: 0.0)) max[k] = v }
    private fun rpm(v: Double) {
        if (v > 6000) return
        val d = t - tRpm; tRpm = t; now["rpm"] = t to v; put("rpm", v)
        if (v <= 300 || d !in 1..10_000) return
        motor += d; val stand = fresh("kmh", 5000) == 0.0; if (stand) idle += d
        val q = fresh("inj", 10_000) ?: return; val lph = q * v * 120 / 1e6
        liters += lph * d / 3.6e6; if (lph > (max["lph"] ?: 0.0)) max["lph"] = lph
        if (stand && v < 1000 && (fresh("cool", 60_000) ?: 0.0) >= 70) when (onLast) { true -> m("lphMit").add(lph); false -> m("lphOhne").add(lph); null -> { } }
    }
    private fun kmh(v: Double) { if (v > 220) return; val d = t - tKmh; tKmh = t; if (d in 1..10_000) km += v * d / 3.6e6; put("kmh", v) }
    private fun cool(v: Double) { put("cool", v); if (!running()) return
        if (coolStart == null) { coolStart = v; first = t }; if (warmAt == null && v >= 80) warmAt = t; if (v >= 80) m("cool").add(v) }
    private fun volt(v: Double) { if (v !in 5.0..20.0) return; if (running()) { m("volt").add(v); if (batMin == null || v < batMin!!) batMin = v } else if (motor == 0L) m("volt0").add(v) }

    fun values(): Map<String, Double?> = linkedMapOf(
        "km" to km, "motor_min" to motor / 60000.0, "leerlauf_min" to idle / 60000.0, "liter" to liters, "l_100km" to if (km >= 1) liters / km * 100 else null,
        "max_kmh" to max["kmh"], "max_rpm" to max["rpm"], "max_ladedruck_kpa_abs" to max["map"], "max_einspritz_mm3" to max["inj"], "max_l_h" to max["lph"], "max_luft_g_s" to max["maf"], "max_rail_bar" to max["rail"],
        "max_wasser" to max["cool"], "max_getriebe" to max["atf"], "max_ansaugluft" to max["iat"], "max_diesel" to max["fuelT"],
        "wasser_start" to coolStart, "wasser_warm_mittel" to mean["cool"]?.get(), "warmlauf_min" to warmAt?.let { if ((coolStart ?: 99.0) < 60) (it - first) / 60000.0 else null },
        "zyl1" to mean["zyl1"]?.get(5), "zyl2" to mean["zyl2"]?.get(5), "zyl3" to mean["zyl3"]?.get(5), "zyl4" to mean["zyl4"]?.get(5),
        "rail_abweichung_bar" to mean["rail"]?.get(5), "rail_streuung_prozent" to mean["railAbs"]?.get(5), "ladedruck_abweichung_kpa" to mean["ladedruck"]?.get(3), "turbostellung_mittel" to mean["vnt"]?.get(5),
        "volt_vor_start" to mean["volt0"]?.get(), "volt_motor_mittel" to mean["volt"]?.get(), "volt_motor_min" to batMin, "lichtmaschine_prozent" to mean["alt"]?.get(),
        "klima_prozent" to mean["klima"]?.get(), "kompressor_prozent" to mean["kompressor"]?.get(), "leerlauf_l_h_klima_an" to mean["lphMit"]?.get(5), "leerlauf_l_h_klima_aus" to mean["lphOhne"]?.get(5))
    fun json(a: LocalDateTime, e: LocalDateTime) = "{\"von\":\"$a\",\"bis\":\"$e\"" + values().entries.joinToString("") { (k, v) -> ",\"$k\":" + (v?.let { "%.2f".format(Locale.US, it) } ?: "null") } + "}\n"
    private companion object { val LIMIT = mapOf("kmh" to 220.0, "rpm" to 6000.0, "map" to 350.0, "inj" to 110.0, "maf" to 300.0, "rail" to 2200.0, "cool" to 160.0, "atf" to 200.0, "iat" to 150.0, "fuelT" to 150.0) }
}
