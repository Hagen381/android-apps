package com.molloy.vigo

/** Serielle Leitung zum Adapter; im Test durch einen nachgebauten Adapter ersetzt. */
interface Wire {
    fun baud(b: Int)
    fun write(b: ByteArray)
    /** Liest, was da ist; 0 = in [ms] kam nichts. */
    fun read(buf: ByteArray, ms: Int): Int
}
class WireLost(m: String) : java.io.IOException(m)

/** Befehle an den ELM327 und das Zerlegen seiner Antworten. Ohne Android, damit es testbar ist. */
class Elm(private val w: Wire, private val log: (String) -> Unit = { }) {
    var quiet = false
    /** Letzte Antwort ungekürzt, für die Startversuche. */
    var raw = ""; private set
    private var late = false
    private val buf = ByteArray(4096)

    /** Antwortzeilen bis zum Eingabezeichen „>“; null = keine vollständige Antwort. */
    fun cmd(s: String, ms: Int = 3000): List<String>? {
        if (late) { val end = System.nanoTime() + 1_500_000_000L; while (w.read(buf, 250) > 0 && System.nanoTime() < end) { }; late = false }
        w.write("$s\r".toByteArray(Charsets.US_ASCII))
        val sb = StringBuilder(); val end = System.nanoTime() + ms * 1_000_000L
        while (sb.indexOf(">") < 0 && System.nanoTime() < end) {
            val n = w.read(buf, 250)
            for (i in 0 until n) { val c = buf[i].toInt() and 0xFF; if (c in 32..126 || c == 13 || c == 10) sb.append(c.toChar()) }
        }
        val full = sb.indexOf(">") >= 0
        if (!full) late = true
        val out = clean(sb.toString().substringBefore('>'), s)
        raw = sb.toString().substringBefore('>').replace('\r', ' ').replace('\n', ' ').trim()
        if (!quiet) log("$s -> ${if (full) "" else "(unvollständig) "}${out.joinToString(" | ")}")
        return if (full) out else null
    }

    /** Baudrate finden: Der Adapter muss sich mit seinem Namen melden. */
    fun find(): String? {
        for (b in BAUDS) {
            w.baud(b); cmd("", 500)
            val r = cmd("ATI", 1000)?.firstOrNull { it.contains("ELM", true) || it.contains("OBD", true) } ?: continue
            log("Adapter „$r“ mit $b Baud"); return r
        }
        return null
    }

    companion object {
        val BAUDS = intArrayOf(38400, 115200, 9600, 57600, 230400)
        private val NOISE = Regex("""SEARCHING\.*|BUS INIT: ?\.*(OK)?""")
        fun clean(s: String, sent: String) = s.replace(NOISE, "\r").split('\r', '\n').map { it.trim() }.filter { it.isNotEmpty() && it != sent }

        /** Datenbytes der Zeilen, die mit dem erwarteten Kopf beginnen; je Steuergerät eine Zeile. */
        fun data(lines: List<String>?, vararg head: Int): List<IntArray> = lines.orEmpty().mapNotNull { l ->
            val h = l.replace(" ", "")
            if (h.length < 2 || h.length % 2 != 0 || h.any { it !in '0'..'9' && it !in 'A'..'F' }) return@mapNotNull null
            val b = IntArray(h.length / 2) { h.substring(it * 2, it * 2 + 2).toInt(16) }
            if (b.size < head.size || head.indices.any { b[it] != head[it] }) null else b.copyOfRange(head.size, b.size)
        }

        /** Nummern der unterstützten Werte aus den 4 Bytes einer Abfrage 00/20/40/60. */
        fun mask(base: Int, d: IntArray): List<Int> = if (d.size < 4) emptyList() else (0 until 32).filter { d[it / 8] and (0x80 shr (it % 8)) != 0 }.map { base + it + 1 }

        fun dtc(a: Int, b: Int) = "PCBU"[a shr 6] + "%d%X%02X".format(a shr 4 and 3, a and 15, b)
        fun dtcs(rows: List<IntArray>): List<String> = rows.flatMap { r -> (0 until r.size / 2).filter { r[2 * it] != 0 || r[2 * it + 1] != 0 }.map { dtc(r[2 * it], r[2 * it + 1]) } }.distinct()
    }
}

/** Genormte Werte (Dienst 01). Fehlt einer in der Auskunft des Steuergeräts, bleibt die Anzeige leer. */
object Pids {
    class Pid(val id: Int, val key: String, val len: Int, val f: (IntArray) -> Float)
    private fun w(b: IntArray) = (b[0] * 256 + b[1]).toFloat()
    val all = listOf(
        Pid(0x0C, "rpm", 2) { w(it) / 4 },
        Pid(0x0D, "kmh", 1) { it[0].toFloat() },
        Pid(0x04, "load", 1) { it[0] * 100f / 255 },
        Pid(0x05, "cool", 1) { it[0] - 40f },
        Pid(0x0B, "map", 1) { it[0].toFloat() },
        Pid(0x0F, "iat", 1) { it[0] - 40f },
        Pid(0x10, "maf", 2) { w(it) / 100 },
        Pid(0x1F, "run", 2) { w(it) },
        Pid(0x21, "kmMil", 2) { w(it) },
        Pid(0x23, "rail", 2) { w(it) / 10 },      // 10 kPa je Schritt
        // Keine Anzeige: stand auf der ersten Fahrt immer auf 0. Wird mitgelesen, bis das AGR-Ventil geklärt ist.
        Pid(0x2C, "egr", 1) { it[0] * 100f / 255 },
        Pid(0x31, "kmClear", 2) { w(it) },
        Pid(0x33, "baro", 1) { it[0].toFloat() },
        Pid(0x42, "bat", 2) { w(it) / 1000 },
        Pid(0x49, "pedal", 1) { it[0] * 100f / 255 },
    )
    val fast = setOf(0x0C, 0x0D)
    /** Ändern sich kaum und brauchen nicht dauernd Platz auf der langsamen Leitung. */
    val rare = setOf(0x21, 0x31, 0x33)
    /** Temperaturen und Spannung ändern sich langsam und kommen seltener dran. */
    val calm = setOf(0x05, 0x0F, 0x1F, 0x42, 0xDE)
}

/**
 * Sammelantworten des Vigo (Dienst 21), in denen mehrere Werte stecken. Definitionen aus Techstream für denselben Motor im Prado,
 * die Lage der Bytes an einer eigenen Fahrt vom 31.12.2026 geprüft (DD und DF sind hier anders aufgebaut als im Prado).
 */
object Blocks {
    class Block(val id: Int, val len: Int, val f: (IntArray) -> List<Pair<String, Float>>)
    private fun w(b: IntArray, i: Int) = (b[i] * 256 + b[i + 1]).toFloat()
    val all = listOf(
        // Einspritzmenge und Korrektur je Düse in mm³ je Hub
        Block(0xAD, 23) { b -> (1..4).map { "zyl$it" to b[16 + it] * 0.15625f - 10f } +
            // Beim Abstellen meldet das Steuergerät genau 120 mm³; Vollgas waren 81
            listOf("inj" to w(b, 21) * 0.0195312f).filter { it.second < 110f } },
        // Druck im Ansaugrohr: ein Schritt sind 64/51 kPa, bei stehendem Motor gleich dem Luftdruck
        Block(0x0B, 1) { b -> listOf("map" to b[0] * 64f / 51f) },
        Block(0xDD, 4) { b -> listOf("vnt" to b[3].toByte().toFloat(), "fuelT" to b[0] - 40f) },
        Block(0xDF, 4) { b -> listOf("railSoll" to w(b, 2) / 10f) },
        Block(0xDE, 5) { b -> listOf("alt" to b[4].toFloat()) },
        Block(0xB5, 4) { b -> listOf("atf" to w(b, 2) / 256f - 40f, "gear" to b[1] + 1f) },
    )
    /** Für den Verbrauch in jedem Durchgang nötig. */
    const val INJ = 0xAD
    /** Gang und Getriebeöl: jeden Durchgang, sonst hinkt die Ganganzeige hinterher. */
    const val GEAR = 0xB5
}

/** Startversuche aus einer Datei am Radio. Durchgelassen werden nur Einstellungen des Adapters, die er nach ATZ vergisst, und Lesedienste. */
object Probe {
    private val AT = Regex("""AT(Z|I|RV|DP|DPN|PC|KW|FI|SI|BI|E0|L0|S0|H[01]|AL|SP ?A?[0-9]|TP ?A?[0-9]|IB ?(10|48|96)|IIA ?[0-9A-F]{2}|SH ?[0-9A-F]{6}|SR ?[0-9A-F]{2}|SW ?[0-9A-F]{2}|ST ?[0-9A-F]{2}|AT[0-2])""")
    private val READ = Regex("""(01|02|03|07|09|13|21|3E|81)([0-9A-F]{2}){0,3}""")
    private val WAIT = Regex("""WARTE (\d{1,2})""")
    fun ok(l: String) = AT.matches(l) || WAIT.matches(l) || (READ.matches(l) && !l.startsWith("0902"))
    fun run(elm: Elm, lines: List<String>, log: (String) -> Unit, go: () -> Boolean = { true }) {
        log("=== Startversuche Anfang ==="); val q = elm.quiet; elm.quiet = true
        for (l in lines.map { it.trim().uppercase() }.filter { it.isNotEmpty() && it[0] != '#' }.take(400)) {
            if (!go()) break
            if (!ok(l)) { log("nicht erlaubt: $l"); continue }
            WAIT.matchEntire(l)?.let { Thread.sleep(it.groupValues[1].toLong() * 1000) } ?: run { elm.cmd(l, 12_000); log("$l -> ${elm.raw}") }
        }
        elm.quiet = q; log("=== Startversuche Ende ===")
    }
}

/** Wohin die gelesenen Werte gehen. */
interface ObdSink {
    fun put(key: String, v: Float)
    fun codes(stored: List<String>?, pending: List<String>?, lamp: Boolean?, frameCode: String, frame: Map<String, Float>)
}

/**
 * Eine Verbindung zum Motorsteuergerät. Fragt ausschließlich ab (Dienste 01, 02, 03, 07, 09 und Toyota 21);
 * Löschen (04) und Stellglied-Tests (30) kommen im Programm nicht vor.
 */
class ObdSession(private val elm: Elm, private val sink: ObdSink, private val log: (String) -> Unit = { }) {
    var name = ""; private set
    var proto = ""; private set
    var pids: List<Int> = emptyList(); private set
    var ids21: List<Int> = emptyList()
    private var one = false      // nur ein Steuergerät antwortet: Adapter muss nicht auf weitere warten
    private var n = 0; private var slow = 0; private var calm = 0
    var misses = 0; private set
    /** Viel Gas: Die Einspritzmenge kommt in jedem Durchgang, das Gaspedal nur alle paar Sekunden. Auf der Fahrt am 31.12.2026 (höchstens 40 % Pedal) waren es bis 58 mm³. */
    private val HARD = 60f
    private var hard = false

    fun adapter(): Boolean {
        name = elm.find() ?: return false
        reset(); volt(); return true
    }
    private fun reset() { elm.cmd("ATZ", 4000); for (c in listOf("ATE0", "ATL0", "ATS0", "ATH0", "ATAL")) elm.cmd(c) }
    /** Spannung am Stecker; geht auch bei ausgeschalteter Zündung. */
    fun volt(): Float? = elm.cmd("ATRV")?.firstNotNullOfOrNull { Regex("""(\d+\.\d+)\s*V?""").matchEntire(it)?.groupValues?.get(1)?.toFloat() }?.takeIf { it in 5f..20f }

    /** Vigo 1KD: schneller Start an Adresse 13. Kennt Dienst 01 nicht, Dienst 21 liefert dieselben Werte (am Auto geprüft 31.12.2026). */
    private fun toyota(): Boolean {
        for (c in listOf("ATPC", "ATIB10", "ATSH8113F1", "ATSP5")) elm.cmd(c)
        if (Elm.data(elm.cmd("2100", 15_000), 0x61, 0x00).isEmpty()) return false
        toyo = true; one = true; proto = "Toyota KWP, Adresse 13"; misses = 0; n = 0; slow = 0; calm = 0
        // Die Auskunft 2140 nennt nicht alles, darum jeden Wert einmal fragen. 0B hat bei Toyota eine eigene Umrechnung, siehe Blocks
        pids = Pids.all.filter { it.id != 0x0B && read(it) != null }.map { it.id }
        blocks = Blocks.all.filter { block(it) != null }
        log("Verbunden über $proto; Werte: " + (pids + blocks.map { it.id }).joinToString(" ") { "%02X".format(it) })
        return pids.isNotEmpty()
    }
    var toyo = false; private set
    private val svc get() = if (toyo) "21" else "01"
    private val rsp get() = if (toyo) 0x61 else 0x41
    var blocks: List<Blocks.Block> = emptyList(); private set
    private fun block(b: Blocks.Block) = Elm.data(ask("21%02X".format(b.id)), 0x61, b.id).firstOrNull { it.size >= b.len }?.let(b.f)

    /** K-Line: schneller KWP-Start, langsamer KWP-Start, ISO 9141. CAN gibt es an der Buchse nicht. */
    fun ecu(all: Boolean = true): Boolean {
        toyo = false; blocks = emptyList()
        if (toyota()) return true
        toyo = false; if (!all) return false
        reset()
        for ((k, s) in listOf("5" to "KWP2000 schnell", "4" to "KWP2000 langsam", "3" to "ISO 9141-2")) {
            elm.cmd("ATPC"); elm.cmd("ATSP$k")
            val r = Elm.data(elm.cmd("0100", 15_000), 0x41, 0x00); if (r.isEmpty()) continue
            proto = s; one = r.size == 1; misses = 0; n = 0; slow = 0; calm = 0
            val found = sortedSetOf<Int>(); r.forEach { found += Elm.mask(0, it) }
            var base = 0x20
            while (base in found && base <= 0xC0) { Elm.data(ask("01%02X".format(base)), 0x41, base).forEach { found += Elm.mask(base, it) }; base += 0x20 }
            pids = found.filter { it % 32 != 0 }
            log("Verbunden über $s; Werte: " + pids.joinToString(" ") { "%02X".format(it) })
            return true
        }
        return false
    }
    /** Schreibt die Rohantworten der Fahrt mit, wenn gesetzt. */
    var trace: ((String) -> Unit)? = null
    private fun ask(s: String): List<String>? { val r = elm.cmd(s, 5000); trace?.invoke(s + " " + (r?.joinToString("|") ?: "-")); return r }

    fun read(p: Pids.Pid): Float? {
        val q = svc + "%02X".format(p.id)
        var l = ask(if (one) q + "1" else q)
        fun value() = Elm.data(l, rsp, p.id).firstOrNull { it.size >= p.len }?.let(p.f)
        val x = value(); if (x != null || !one) return x
        // manche Nachbauten kennen die Kurzform nicht
        l = ask(q); return value()?.also { one = false }
    }

    /** Ein Durchgang: Einspritzmenge, Drehzahl und Tempo, dazu zwei der übrigen Werte im Wechsel und jedes zweite Mal ein langsamer. */
    fun step(fast: Boolean = false) {
        // Bei Vollgas auch auf den anderen Seiten dicht messen, sonst fehlen die Spitzenwerte
        if (fast || hard) { quick(hard); return }
        val b = blocks.map { it.id }; val have = b + pids
        val s = have.filter { it != Blocks.INJ && it != Blocks.GEAR && it !in Pids.fast && it !in Pids.rare && it !in Pids.calm && it != 0xDF }; val c = have.filter { it in Pids.calm }
        // Einspritzmenge zuerst: Der Verbrauch wird mit der Drehzahl gerechnet
        val now = ArrayList(have.filter { it == Blocks.INJ } + have.filter { it in Pids.fast })
        if (n % 300 == 0) now += have.filter { it in Pids.rare }
        if (s.isNotEmpty()) repeat(2.coerceAtMost(s.size)) { val r = s[slow++ % s.size]; now += r; if (r == 0x23 && 0xDF in have) now += 0xDF }
        now += have.filter { it == Blocks.GEAR }
        if (c.isNotEmpty() && n % 2 == 0) now += c[calm++ % c.size]
        // Tempo zweimal je Durchgang, damit der Tacho flüssiger läuft
        now += have.filter { it == 0x0D }
        run(now)
    }
    /** Für die bewegte Seite „Motor“: Drehzahl zweimal, dazu Ladedruck, Gaspedal, Menge, Motorlast, Tempo und Gang; von den übrigen nur einen je Durchgang, damit die Warnungen weiter alles bekommen. */
    private fun quick(hard: Boolean) {
        val have = blocks.map { it.id } + pids; val live = listOf(0x0C, 0x0B, 0x49, Blocks.INJ, 0x0C, 0x04, 0x0D, Blocks.GEAR) + if (hard) listOf(0x23, 0xDF) else emptyList()
        // Soll- und Ist-Druck gehören zusammen, sonst vergleicht die Warnung Werte aus verschiedenen Augenblicken
        val rest = have.filter { it !in live && it !in Pids.rare && it != 0xDF }
        val now = ArrayList(live.filter { it in have })
        if (n % 300 == 0) now += have.filter { it in Pids.rare }
        if (rest.isNotEmpty()) { val r = rest[slow++ % rest.size]; now += r; if (r == 0x23 && 0xDF in have) now += 0xDF }
        run(now)
    }
    private fun run(now: List<Int>) {
        var got = false
        for (id in now) {
            val x = blocks.firstOrNull { it.id == id }
            if (x != null) block(x)?.forEach { (k, v) -> if (k == "inj") hard = v > HARD; sink.put(k, v); got = true }
            else Pids.all.first { it.id == id }.let { p -> read(p)?.let { sink.put(p.key, it); got = true } }
        }
        if (0x42 !in pids && n % 10 == 0) volt()?.let { sink.put("bat", it) }
        // Klimakompressor: erstes Byte, Bit 0x20 (am Auto geprüft)
        if (toyo && trace != null && n % 2 == 0) Elm.data(ask("21E6"), 0x61, 0xE6).firstOrNull { it.isNotEmpty() }?.let { sink.put("ac", if (it[0] and 0x20 != 0) 1f else 0f) }
        if (got) misses = 0 else misses++
        n++
    }

    fun codes() {
        val st = Elm.data(ask(svc + "01"), rsp, 0x01).firstOrNull { it.isNotEmpty() }
        val none = st != null && st[0] and 0x7F == 0
        // Toyota meldet gespeicherte Codes über Dienst 13: erst die Anzahl, dann je zwei Bytes
        val a = if (toyo) Elm.data(ask("13"), 0x53).filter { it.isNotEmpty() }.map { it.copyOfRange(1, it.size) } else Elm.data(ask("03"), 0x43); val b = Elm.data(ask("07"), 0x47)
        val stored = if (a.isNotEmpty()) Elm.dtcs(a) else if (none) emptyList() else null
        var code = ""; val frame = LinkedHashMap<String, Float>()
        if (!toyo && !stored.isNullOrEmpty()) {
            Elm.data(ask("020200"), 0x42, 0x02).firstOrNull { it.size >= 3 && (it[1] != 0 || it[2] != 0) }?.let { code = Elm.dtc(it[1], it[2]) }
            if (code.isNotEmpty()) for (p in Pids.all) if (p.id in pids && p.id !in Pids.rare)
                Elm.data(ask("02%02X00".format(p.id)), 0x42, p.id).firstOrNull { it.size > p.len }?.let { frame[p.key] = p.f(it.copyOfRange(1, it.size)) }
        }
        sink.codes(stored, if (b.isNotEmpty()) Elm.dtcs(b) else null, st?.let { it[0] and 0x80 != 0 }, code, frame)
    }

    /** Vollständige Bestandsaufnahme im Stand; alles steht danach im Protokoll. [go] false = abbrechen. */
    fun scan(progress: (String) -> Unit, go: () -> Boolean = { true }) {
        log("=== Volltest Anfang ===")
        for (c in listOf("ATI", "AT@1", "ATDP", "ATDPN", "ATRV")) elm.cmd(c)
        elm.cmd("ATH1")
        val head = elm.cmd(svc + "00", 15_000).orEmpty().map { it.replace(" ", "") }.firstOrNull { it.length >= 12 && it.drop(6).startsWith(if (toyo) "61" else "41") }
        val ecu = head?.substring(4, 6) ?: if (toyo) "13" else "10"
        log("Adresse des Motorsteuergeräts: $ecu" + if (head == null) " (angenommen)" else "")
        if (!toyo) for (p in listOf(0x20, 0x40, 0x60) + pids) { if (!go()) return; progress("Genormte Werte: %02X".format(p)); ask("01%02X".format(p)) }
        for (c in if (toyo) listOf("13", "07") else listOf("0101", "03", "07", "020000", "020200", "0900")) { if (!go()) return; ask(c) }
        // Toyota-Werte: Dienst 21 geht nur direkt an ein Steuergerät
        elm.cmd("ATSH82${ecu}F1"); val ok = ArrayList<Int>(); var silent = 0
        for (i in 0..255) {
            if (!go()) return
            progress("Toyota-Werte: ${i + 1} von 256, gefunden ${ok.size}")
            val r = ask("21%02X".format(i))
            if (r.orEmpty().any { it.replace(" ", "").contains("61%02X".format(i)) }) ok += i
            silent = if (r == null || r.any { it.contains("NO DATA") || it.contains("ERROR") || it.contains("UNABLE") }) silent + 1 else 0
            if (silent >= 40 && ok.isEmpty()) { log("Dienst 21: 40-mal keine Antwort, abgebrochen"); break }
        }
        ids21 = ok; log("Toyota-Werte vorhanden: " + ok.joinToString(" ") { "%02X".format(it) })
        log("=== Volltest Ende ==="); progress("Fertig: ${pids.size} Anzeigewerte, ${ok.size} Toyota-Werte gefunden")
    }

    /** Gefundene Toyota-Werte wiederholt mitschreiben, um sie später der Drehzahl zuzuordnen. */
    fun series(ms: Long, progress: (String) -> Unit, go: () -> Boolean = { true }) {
        log("=== Messreihe Anfang ==="); elm.cmd("ATH1")
        val end = System.nanoTime() + ms * 1_000_000L; var i = 0
        while (System.nanoTime() < end && go()) {
            progress("Messreihe: noch ${(end - System.nanoTime()) / 1_000_000_000L} s"); log("Runde ${++i}")
            for (c in listOf("0C", "04", "0B").map { svc + it } + ids21.map { "21%02X".format(it) }) ask(c)
        }
        log("=== Messreihe Ende ==="); progress("Messreihe fertig, $i Runden")
    }
}

/** Verbrauch der laufenden Fahrt aus Einspritzmenge und Drehzahl. */
class TripFuel(liters: Double = 0.0, km: Double = 0.0) {
    var liters = liters; private set
    var km = km; private set
    private var last = 0L
    /** Vier Zylinder, Viertakt: zwei Einspritzungen je Umdrehung. */
    fun perHour(mm3: Float, rpm: Float) = mm3 * rpm * 120f / 1_000_000f
    fun add(t: Long, mm3: Float, rpm: Float, kmh: Float) {
        val h = (t - last) / 3_600_000.0
        if (last > 0 && t - last in 1..5000 && !mm3.isNaN() && !rpm.isNaN() && !kmh.isNaN()) { liters += perHour(mm3, rpm) * h; km += kmh * h }
        last = t
    }
    fun per100(mm3: Float, rpm: Float, kmh: Float) = if (kmh >= 5f) perHour(mm3, rpm) / kmh * 100f else Float.NaN
    val average get() = if (km < 0.5) Float.NaN else (liters / km * 100).toFloat()
}
