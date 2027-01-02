package com.molloy.vigo

import org.junit.Assert.*
import org.junit.Test

/** Nachgebauter Adapter: antwortet wie ein ELM327 an einer K-Line, in kleinen Stücken und mit Störtext. */
class SimWire(val baud: Int = 38400, val proto: Char = '5', val short: Boolean = true, val replies: Map<String, String> = CAR, val toyo: Boolean = false) : Wire {
    private var sh = ""
    val sent = ArrayList<String>()
    private var rate = 0; private var sp = '0'; private var up = false; private var echo = true; private var head = false
    private val out = ArrayDeque<Byte>()
    var dead = false
    override fun baud(b: Int) { rate = b }
    override fun write(b: ByteArray) {
        if (rate != baud) { "\u0000x".forEach { out += it.code.toByte() }; return }
        val s = String(b).trim(); sent += s
        val r = if (s.isEmpty()) "?" else if (s.startsWith("AT")) at(s) else obd(s)
        "${if (echo) "$s\r" else ""}$r\r\r>".forEach { out += it.code.toByte() }
    }
    private fun at(s: String): String { when {
        s.startsWith("ATSH") -> { sh = s.drop(4) }
        s == "ATZ" -> { sh = ""; echo = true; up = false; head = false; return "\r\rELM327 v1.5" }
        s == "ATI" -> return "ELM327 v1.5"; s == "ATRV" -> return "12.6V"; s == "ATE0" -> echo = false; s == "ATH1" -> head = true; s == "ATH0" -> head = false
        s.startsWith("ATSP") -> { sp = s[4]; up = false } }
        return "OK" }
    private fun obd(s0: String): String {
        if (dead || sp != proto || (toyo && sh != "8113F1" && !(up && sh == "8213F1"))) return "BUS INIT: ...ERROR"
        var s = s0; if (s.length == 5) { if (!short) return "?"; s = s.dropLast(1) }
        val pre = if (up) "" else "BUS INIT: OK\r"; up = true
        val r = replies[s] ?: if (s.startsWith("21")) "7F2112" else "NO DATA"
        return pre + if (head && r[0] in '0'..'9' && r != "NO DATA") "8${r.length / 2 % 10}F1${if (toyo) 13 else 10}${r}A5" else r
    }
    override fun read(buf: ByteArray, ms: Int): Int { var n = 0; while (n < 3 && out.isNotEmpty()) buf[n++] = out.removeFirst(); return n }
    companion object {
        // Mitschnitt vom Auto, Zündung an, Motor aus
        val VIGO = mapOf("2100" to "6100983B0013", "2101" to "610100", "2104" to "610400", "2105" to "610567", "210B" to "610B50", "210C" to "610C0000", "210D" to "610D00", "210F" to "610F58", "2110" to "61100022", "211F" to "611F0000",
            "2123" to "61230007", "212C" to "612C00", "2131" to "613104BB", "2133" to "613364", "2142" to "614230AC", "2149" to "614928", "21AD" to "61AD00000000000000000000000003B200008040404040000000", "21DD" to "61DD5F00005A0000000000000081001791", "21DE" to "61DE001C285120", "21DF" to "61DF08BE0BB801FF6664", "21B5" to "61B5000057800000", "13" to "5300", "07" to "47000000000000")
        // Mitschnitt der ersten Fahrt, Ladedruck und Korrekturen aus Einzelzeilen
        val FAHRT = VIGO + mapOf("210C" to "610C20D9", "210D" to "610D2B", "210B" to "610B9A", "21AD" to "61AD018501A602CC0000FF45FF9403B200008041443F3A0B9E", "21B5" to "61B500016EA01100", "21DF" to "61DF08BC253901FF66653F", "21DD" to "61DD5B134B4A22420EBF0000007D4B17F4", "21DE" to "61DE0D38285136")
        // 0C 0D 04 05 0B 0F 10 + 20; 23 31 33; 49
        val CAR = mapOf("0100" to "4100" + bits(0, 0x04, 0x05, 0x0B, 0x0C, 0x0D, 0x0F, 0x10, 0x20), "0120" to "4120" + bits(0x20, 0x23, 0x31, 0x33, 0x40), "0140" to "4140" + bits(0x40, 0x49),
            "010C" to "410C0BB8", "010D" to "410D00", "0104" to "410433", "0105" to "41057B", "010B" to "410B97", "010F" to "410F50", "0110" to "41100514", "0123" to "41230DAC", "0131" to "413104D2", "0133" to "413365", "0149" to "41492E",
            "0101" to "410182000000", "03" to "43029901100000\r43000000000000", "07" to "47000000000000", "020200" to "4202000299", "020C00" to "420C002648", "2101" to "61011122", "21A5" to "61A50102")
        fun bits(base: Int, vararg p: Int): String { val b = IntArray(4); for (x in p) { val i = x - base - 1; b[i / 8] = b[i / 8] or (0x80 shr (i % 8)) }; return b.joinToString("") { "%02X".format(it) } }
    }
}

class ElmTest {
    private class Store : ObdSink {
        val m = HashMap<String, Float>(); var st: List<String>? = null; var pe: List<String>? = null; var lamp: Boolean? = null; var code = ""; var frame = emptyMap<String, Float>()
        override fun put(key: String, v: Float) { m[key] = v }
        override fun codes(stored: List<String>?, pending: List<String>?, lamp: Boolean?, frameCode: String, frame: Map<String, Float>) { st = stored; pe = pending; this.lamp = lamp; code = frameCode; this.frame = frame }
    }
    private val log = ArrayList<String>()
    private fun session(w: SimWire, s: Store) = ObdSession(Elm(w) { log += it }, s) { log += it }

    @Test fun werte() {
        for (w in listOf(SimWire(), SimWire(115200, '4'), SimWire(9600, '3', short = false))) {
            val s = Store(); val o = session(w, s)
            assertTrue(o.adapter()); assertTrue(o.ecu()); assertEquals(listOf(4, 5, 0xB, 0xC, 0xD, 0xF, 0x10, 0x23, 0x31, 0x33, 0x49), o.pids)
            repeat(30) { o.step() }
            val soll = mapOf("rpm" to 750f, "kmh" to 0f, "load" to 20f, "cool" to 83f, "map" to 151f, "iat" to 40f, "maf" to 13f, "rail" to 350f, "kmClear" to 1234f, "baro" to 101f, "pedal" to 18.04f, "bat" to 12.6f)
            assertEquals(soll.keys, s.m.keys); for ((k, v) in soll) assertEquals(k, v, s.m[k]!!, 0.01f)
            assertEquals(0, o.misses)
        }
    }
    @Test fun codes() {
        val s = Store(); val o = session(SimWire(), s); o.adapter(); o.ecu(); o.codes()
        assertEquals(listOf("P0299", "P0110"), s.st); assertEquals(emptyList<String>(), s.pe); assertEquals(true, s.lamp); assertEquals("P0299", s.code); assertEquals(mapOf("rpm" to 2450f), s.frame)
        assertEquals("U0100", Elm.dtc(0xC1, 0x00)); assertEquals("P1229", Elm.dtc(0x12, 0x29))
        // Lampe aus, keine Antwort auf 03: Speicher ist leer. Gar keine Auskunft: nicht gelesen
        for ((r, soll) in listOf(mapOf("0101" to "410100000000") to emptyList<String>(), mapOf("0100" to "410000000000") to null)) {
            val t = Store(); val p = session(SimWire(replies = mapOf("0100" to "410000100000") + r), t); p.adapter(); assertTrue(p.ecu()); p.codes(); assertEquals(soll, t.st) }
    }
    @Test fun keinAuto() {
        val s = Store(); val o = session(SimWire(proto = '9'), s); assertTrue(o.adapter()); assertFalse(o.ecu()); assertEquals(12.6f, o.volt()!!, 0.01f)
        val w = SimWire(); val p = session(w, s); p.adapter(); assertTrue(p.ecu()); w.dead = true; repeat(5) { p.step() }; assertEquals(5, p.misses)
    }
    @Test fun falschesGeraet() { val w = object : Wire { override fun baud(b: Int) {}; override fun write(b: ByteArray) {}; override fun read(buf: ByteArray, ms: Int): Int { Thread.sleep(20); return 0 } }
        assertFalse(ObdSession(Elm(w), Store()).adapter()) }
    @Test fun volltestLiestNur() {
        val w = SimWire(); val o = session(w, Store()); o.adapter(); o.ecu(); o.step(); o.codes(); o.scan({ }); assertEquals(listOf(0x01, 0xA5), o.ids21)
        o.series(100, { })
        assertTrue(log.any { it.contains("Adresse des Motorsteuergeräts: 10") && !it.contains("angenommen") }); assertTrue("ATSH8210F1" in w.sent)
        // Erlaubt sind nur Lesedienste, nie Löschen (04), Stellglieder (30) oder Schreiben (3B)
        for (c in w.sent) if (c.isNotEmpty() && !c.startsWith("AT")) assertTrue(c, c.take(2) in setOf("01", "02", "03", "07", "09", "21"))
        assertFalse(w.sent.any { it == "0902" })
        var k = 0; val x = session(SimWire(), Store()); x.adapter(); x.ecu(); x.scan({ }) { ++k < 5 }; assertEquals(emptyList<Int>(), x.ids21)
    }
    @Test fun startversucheLesenNur() {
        for (x in listOf("ATIB96", "ATIIA13", "ATSH8113F1", "ATSPA4", "ATSP5", "ATFI", "0100", "2101", "81", "WARTE 5")) assertTrue(x, Probe.ok(x))
        for (x in listOf("04", "0400", "14FF00", "3001", "3B01", "2701", "1081", "1101", "0902", "09021", "ATPP0CSV23", "ATSD12", "AT@3ABC", "ATBRD23", "ATLP", "")) assertFalse(x, Probe.ok(x))
        val w = SimWire(); val e = Elm(w); e.find(); log.clear(); w.sent.clear()
        Probe.run(e, listOf("# Notiz", "atsp5", "04", "0100"), { log += it }); assertEquals(listOf("ATSP5", "0100"), w.sent)
        assertTrue(log.any { it == "nicht erlaubt: 04" }); assertTrue(log.any { it.startsWith("0100 -> ") && it.contains("BUS INIT: OK") })
    }
    @Test fun vigo() {
        val w = SimWire(replies = SimWire.VIGO, toyo = true); val s = Store(); val o = session(w, s)
        assertTrue(o.adapter()); assertTrue(o.ecu(false)); assertTrue(o.toyo); assertFalse(0x0B in o.pids)
        repeat(30) { o.step() }; o.codes()
        val soll = mapOf("rpm" to 0f, "kmh" to 0f, "load" to 0f, "cool" to 63f, "iat" to 48f, "maf" to 0.34f, "run" to 0f, "rail" to 0.7f, "egr" to 0f, "kmClear" to 1211f, "baro" to 100f, "bat" to 12.46f, "pedal" to 15.69f,
            "map" to 100.39f, "inj" to 0f, "zyl1" to 0f, "zyl2" to 0f, "zyl3" to 0f, "zyl4" to 0f, "vnt" to 90f, "fuelT" to 55f, "railSoll" to 300f, "alt" to 32f, "atf" to 47.5f, "gear" to 1f)
        assertEquals(soll.keys, s.m.keys); for ((k, v) in soll) assertEquals(k, v, s.m[k]!!, 0.01f)
        assertEquals(emptyList<String>(), s.st); assertEquals(emptyList<String>(), s.pe); assertEquals(false, s.lamp); assertEquals(0, o.misses)
        o.scan({ }); assertTrue(0xAD in o.ids21); assertTrue(log.any { it.contains("Adresse des Motorsteuergeräts: 13") })
        for (c in w.sent) if (c.isNotEmpty() && !c.startsWith("AT")) assertTrue(c, c.take(2) in setOf("07", "13", "21"))
        w.dead = true; assertFalse(o.ecu(false))
        val m = Store(); val p = session(SimWire(replies = SimWire.VIGO + ("13" to "5302029912 29".replace(" ", "")), toyo = true), m); p.adapter(); p.ecu(); p.codes(); assertEquals(listOf("P0299", "P1229"), m.st)
    }
    @Test fun vigoFahrt() {
        val s = Store(); val o = session(SimWire(replies = SimWire.FAHRT, toyo = true), s); o.adapter(); assertTrue(o.ecu(false)); repeat(12) { o.step() }
        // 12 Durchgänge reichen, damit jeder Wert einmal dran war: keiner darf älter als 20 s werden
        for ((k, v) in mapOf("rpm" to 2102.25f, "kmh" to 43f, "map" to 193.25f, "inj" to 58.09f, "zyl1" to 0.156f, "zyl2" to 0.625f, "zyl3" to -0.156f, "zyl4" to -0.9375f, "railSoll" to 952.9f, "vnt" to 74f, "alt" to 54f, "atf" to 70.625f, "gear" to 2f, "cool" to 63f, "bat" to 12.46f)) assertEquals(k, v, s.m[k] ?: Float.NaN, 0.02f)
        assertEquals(14.65f, TripFuel().perHour(s.m["inj"]!!, s.m["rpm"]!!), 0.02f)
    }
    @Test fun vigoReihenfolge() {
        // Nach dem Verbinden: Einspritzmenge und Drehzahl in jedem Durchgang, jeder andere Wert spätestens nach 12
        val w = SimWire(replies = SimWire.FAHRT, toyo = true); val o = session(w, Store()); o.adapter(); o.ecu(false); o.step()
        repeat(3) { w.sent.clear(); repeat(12) { o.step() }; assertEquals(12, w.sent.count { it == "21AD" }); assertEquals(12, w.sent.count { it == "210C1" }); assertEquals(12, w.sent.count { it == "21B5" }); assertEquals(24, w.sent.count { it == "210D1" })
            for (q in listOf("210B", "21DD", "21DF", "21DE", "21B5", "21041", "21051", "210F1", "21101", "21231", "21421", "21491")) assertTrue(q, q in w.sent) }
    }
    /** Mitschnitt: Rohwerte und Klima-Kandidat nur, wenn mitgeschrieben wird; ein fehlendes E6 stört nicht. */
    @Test fun mitschnitt() {
        for (e6 in listOf(true, false)) for (fast in listOf(true, false)) {
            val w = SimWire(replies = if (e6) SimWire.FAHRT + ("21E6" to "61E6108004") else SimWire.FAHRT, toyo = true); val l = ArrayList<String>()
            val o = session(w, Store()); o.adapter(); o.ecu(false); repeat(5) { o.step(fast) }; assertFalse("21E6" in w.sent)
            o.trace = { l += it }; repeat(10) { o.step(fast) }
            assertEquals(5, w.sent.count { it == "21E6" }); assertEquals(5, l.count { it.startsWith("21E6 ") }); if (e6) assertTrue("21E6 61E6108004" in l)
            assertTrue("210C1 610C20D9" in l); assertTrue(l.any { it.startsWith("21AD 61AD") }); assertEquals(0, o.misses)
        }
    }
    @Test fun klimaKompressor() {
        for ((a, x) in listOf("61E624800C" to 1f, "61E610800C" to 0f)) { val s = Store(); val o = session(SimWire(replies = SimWire.FAHRT + ("21E6" to a), toyo = true), s); o.adapter(); o.ecu(false); o.trace = { }; repeat(5) { o.step() }; assertEquals(x, s.m["ac"]!!, 0f) }
    }
    @Test fun vollgasWirdDichtGemessen() {
        // 75 mm³: auch ohne Motorseite kommen Ladedruck und Raildruck in jedem Durchgang
        val w = SimWire(replies = SimWire.FAHRT + ("21AD" to SimWire.FAHRT.getValue("21AD").dropLast(4) + "0F00"), toyo = true); val o = session(w, Store()); o.adapter(); o.ecu(false); o.step(); w.sent.clear()
        repeat(10) { o.step() }; for (q in listOf("21AD", "210B", "21231", "21DF", "210D1")) assertEquals(q, 10, w.sent.count { it == q }); assertEquals(20, w.sent.count { it == "210C1" })
    }
    @Test fun vigoSchnell() {
        // Motorseite offen: Drehzahl zweimal je Durchgang, Druck und Gaspedal jedes Mal, alle übrigen spätestens nach 12 (keiner fällt aus)
        val w = SimWire(replies = SimWire.FAHRT, toyo = true); val s = Store(); val o = session(w, s); o.adapter(); o.ecu(false); o.step(true); w.sent.clear(); s.m.clear()
        repeat(12) { o.step(true) }
        assertEquals(24, w.sent.count { it == "210C1" }); for (q in listOf("210B", "21491", "21AD", "210D1", "21B5", "21041")) assertEquals(q, 12, w.sent.count { it == q })
        for (q in listOf("21DD", "21DF", "21DE", "21051", "210F1", "21101", "21231", "21421")) assertTrue(q, q in w.sent)
        // Soll- und Ist-Raildruck direkt nacheinander
        assertEquals("21DF", w.sent.filter { it.isNotEmpty() }.let { it[it.indexOf("21231") + 1] })
        for (c in w.sent) if (c.isNotEmpty() && !c.startsWith("AT")) assertEquals(c, "21", c.take(2))
        assertEquals(2102.25f, s.m["rpm"]!!, 0.02f); assertEquals(0, o.misses)
    }
    /** Gaspedal: losgelassen 0 %, ganz durchgetreten (am Auto 71 %) 100 %. */
    @Test fun gaspedal() {
        for (x in listOf(0f, 12f, 15.7f)) assertEquals(0f, Pedal.pct(x), 0f); for (x in listOf(70.6f, 71.4f, 100f)) assertEquals(100f, Pedal.pct(x), 0f)
        assertEquals(50f, Pedal.pct(43.25f), 0.01f); assertTrue(Pedal.pct(Float.NaN).isNaN())
    }
    /** Nach 9 s liegt der Verlauf vollständig vor, Lücken bleiben leer. */
    @Test fun verlauf() {
        val r = Recent(); val q = FloatArray(9); r.fill(5000, 8000, q); assertTrue(q.all { it.isNaN() })
        for (i in 0..90) r.add(1000L + i * 100, i.toFloat()); r.fill(10_000, 8000, q); assertEquals(90f, q[8], 0.01f); assertEquals(10f, q[0], 0.01f); assertEquals(50f, q[4], 0.01f)
        assertEquals(90f, r.peak(10_000, 5000), 0f); r.fill(14_000, 8000, q); assertTrue(q[8].isNaN()); assertEquals(50f, q[0], 0.01f)
    }
    @Test fun stoertext() {
        assertEquals(listOf("410C0BB8"), Elm.clean("010C\rSEARCHING...410C0BB8\r\r", "010C"))
        assertEquals(emptyList<IntArray>(), Elm.data(listOf("NO DATA", "?", "410", "<DATA ERROR"), 0x41, 0x0C)); assertEquals(0, Elm.data(null, 0x41).size)
    }
    @Test fun verbrauch() {
        val t = TripFuel(); assertEquals(0.9f, t.perHour(10f, 750f), 0.001f)
        assertEquals(10.8f, t.per100(30f, 2500f, 83.333f), 0.01f); assertTrue(t.per100(10f, 750f, 0f).isNaN()); assertTrue(t.average.isNaN())
        for (i in 0..3600) t.add(1000L + i * 1000, 30f, 2500f, 90f)
        assertEquals(9.0, t.liters, 0.01); assertEquals(90.0, t.km, 0.1); assertEquals(10f, t.average, 0.01f)
        val l = t.liters; t.add(9_000_000, 30f, 2500f, 90f); assertEquals(l, t.liters, 0.0)   // Lücke zählt nicht
    }
}
