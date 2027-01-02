package com.molloy.vigo

import com.molloy.navi.Auswertung
import com.molloy.navi.Fahrten
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.util.zip.GZIPInputStream
import kotlin.concurrent.thread

/** Ganzer Weg: Radio packt und schickt, Handy nimmt an und rechnet, das echte Abholprogramm des Rechners holt ab. */
class FahrdatenTest {
    private val root = File(System.getProperty("java.io.tmpdir"), "fahrt" + System.nanoTime()); private val radio = File(root, "radio"); private val handy = File(root, "handy"); private val pc = File(root, "pc")
    private var day = 1_798_956_000_000L // 03.01.2027
    private val srv = ServerSocket(0); private val fahrten = Fahrten(handy, { }, { day }); private val me = InetAddress.getLoopbackAddress()
    @Before fun auf() { radio.mkdirs(); pc.mkdirs(); thread(isDaemon = true) { while (true) { val s = try { srv.accept() } catch (_: Exception) { break }; try { fahrten.handle(s) } catch (_: Exception) { } } } }
    @After fun zu() { srv.close(); root.deleteRecursively() }

    private fun hex(v: Int, n: Int) = "%0${n * 2}X".format(v)
    /** Eine Minute Mitschnitt ab [hh]:[mm], Schritt 1 s. */
    private fun minute(d: String, hh: Int, mm: Int, rpm: Int, kmh: Int, inj: Double, cool: Int, e6: String = "20") = (0..59).flatMap { s -> val t = "%s %02d:%02d:%02d".format(d, hh, mm, s)
        listOf("$t.000 21AD 61AD" + "00".repeat(17) + "40" + "46" + "40" + "40" + hex((inj * 51.2).toInt(), 2), "$t.100 210C1 610C" + hex(rpm * 4, 2), "$t.200 210D1 610D" + hex(kmh, 1), "$t.300 21051 6105" + hex(cool + 40, 1),
            "$t.400 21231 6123" + hex(9500, 2), "$t.500 21DF 61DF0000" + hex(10000, 2), "$t.600 21E6 61E6${e6}800C", "$t.700 21421 6142" + hex(14000, 2), "$t.800 21EE NO DATA") }
    private fun holen(): String { val p = ProcessBuilder("node", File("../../vigo-navi/rechner/holen.js").path, pc.path).redirectErrorStream(true).start(); val o = p.inputStream.bufferedReader().readText(); assertEquals(o, 0, p.waitFor()); return o }
    private fun schicken(p: Pieces) { for (f in p.waiting()) assertTrue(f.name, p.send(f, me, srv.localPort)) }

    @Test fun ganzerWeg() {
        val p = Pieces(radio); val a = minute("2027-01-02", 10, 0, 800, 0, 8.0, 85); val b = minute("2027-01-02", 10, 1, 2000, 60, 30.0, 88)
        a.forEach(p::add); p.cut(); assertFalse(p.open); b.forEach(p::add); p.cut()
        // zweite Fahrt am Abend, das Radio ging ohne Vorwarnung aus
        minute("2027-01-02", 18, 0, 1500, 50, 20.0, 60, "00").forEach(p::add)
        val q = Pieces(radio); assertTrue(q.open); q.cut(); assertEquals(3, q.waiting().size)
        val first = q.waiting()[0]; val copy = first.readBytes(); schicken(q); assertEquals("am Radio gelöscht", 0, q.waiting().size)
        // Bestätigung ging verloren: dasselbe Stück noch einmal
        first.writeBytes(copy); schicken(q); assertEquals(3, handy.listFiles()!!.count { it.name.endsWith(".gz") }); assertEquals(2, handy.listFiles()!!.count { it.name.endsWith(".json") })

        File(pc, "holen.json").writeText("""{"ip":"127.0.0.1","port":${srv.localPort}}""")
        assertTrue(holen(), true); val roh = File(pc, "Rohdaten/2027-01").listFiles()!!.sortedBy { it.name }; assertEquals(3, roh.size)
        assertEquals("unverändert angekommen", a + b, roh.take(2).flatMap { f -> GZIPInputStream(f.inputStream()).bufferedReader().readLines() })
        val csv = File(pc, "Fahrten.csv").readText().trim().lines(); assertEquals(csv.joinToString("\n"), 3, csv.size)
        val k = csv[0].removePrefix("\ufeff").split(";"); val z = csv[1].split(";"); fun w(s: String) = z[k.indexOf(s)].replace(',', '.').toDouble()
        assertEquals("2027-01-02 10:00", z[0].take(16)); assertEquals(60.0, w("max_kmh"), 0.01); assertEquals(1.0, w("km"), 0.03); assertEquals(2.0, w("motor_min"), 0.05); assertEquals(1.0, w("leerlauf_min"), 0.05)
        // 8 mm³ bei 800 U/min = 0,768 l/h, 30 mm³ bei 2000 = 7,2 l/h, je eine Minute
        assertEquals(0.133, w("liter"), 0.01); assertEquals(7.2, w("max_l_h"), 0.03); assertEquals(0.77, w("leerlauf_l_h_klima_an"), 0.02); assertEquals(100.0, w("klima_prozent"), 0.01)
        assertEquals(0.94, w("zyl2"), 0.01); assertEquals(0.0, w("zyl1"), 0.01); assertEquals(-50.0, w("rail_abweichung_bar"), 0.01); assertEquals(5.0, w("rail_streuung_prozent"), 0.01); assertEquals(14.0, w("volt_motor_mittel"), 0.01)

        // Nachzügler gehört zur Abendfahrt und beginnt früher: Die alte Zusammenfassung verschwindet überall
        minute("2027-01-02", 17, 45, 1500, 50, 20.0, 50, "00").forEach(q::add); q.cut(); schicken(q); holen()
        assertEquals(listOf("fahrt_20270102-100000.json", "fahrt_20270102-174500.json"), File(pc, "Fahrten").list()!!.sorted()); assertEquals(3, File(pc, "Fahrten.csv").readLines().size); assertEquals(4, File(pc, "Rohdaten/2027-01").list()!!.size)
        // fremdes Gerät bekommt nichts
        val fremd = File(root, "fremd"); fremd.mkdirs(); File(fremd, "holen.json").writeText(File(pc, "holen.json").readText().replace(Regex("[0-9a-f]{32}"), "0".repeat(32)))
        val x = ProcessBuilder("node", File("../../vigo-navi/rechner/holen.js").path, fremd.path).redirectErrorStream(true).start(); assertTrue(x.inputStream.bufferedReader().readText().contains("Schluessel")); assertEquals(1, x.waitFor()); assertFalse(File(fremd, "Rohdaten").exists())
        // neue Auswertung: vorhandene Fahrten werden neu gerechnet
        val j = File(handy, "fahrt_20270102-100000.json"); val alt = j.readText(); j.writeText("{}\n"); fahrten.begin(); assertEquals(alt, j.readText()); j.writeText("{}\n"); fahrten.begin(); assertEquals("nur einmal", "{}\n", j.readText()); j.writeText(alt)
        // nach 90 Tagen gehen die Rohdaten am Handy, die Zusammenfassung bleibt, am Rechner bleibt alles
        day += 95 * 86_400_000L; fahrten.clean(); assertEquals(0, handy.listFiles()!!.count { it.name.endsWith(".gz") }); assertEquals(2, handy.listFiles()!!.count { it.name.endsWith(".json") }); holen(); assertEquals(4, File(pc, "Rohdaten/2027-01").list()!!.size)
    }
    @Test fun kaputtBleibtAmRadio() {
        val p = Pieces(radio); minute("2027-01-02", 10, 0, 800, 0, 8.0, 85).forEach(p::add); p.cut(); val f = p.waiting().single(); f.writeBytes(f.readBytes().also { it[30] = (it[30] + 1).toByte() })
        assertFalse(p.send(f, me, srv.localPort)); assertTrue(f.exists()); assertEquals(0, handy.listFiles().orEmpty().count { it.name.endsWith(".gz") })
        f.renameTo(File(f.parentFile, "..gz")); assertFalse(p.send(File(f.parentFile, "..gz"), me, srv.localPort))
    }
    @Test fun alteDateienWerdenGeteilt() {
        // Format bis 2.55, eine Datei mit zwei Fahrten und einer halben Zeile am Ende
        File(radio, "fahrt.log").writeText("2026-12-31 22:25:19.966 0B 610B50 ; rpm=0.0 kmh=0.0\n2026-12-31 23:41:25.679 EA 61EA0001 ; rpm=744.5\n2026-12-31 23:4"); File(radio, "fahrt.log.alt").writeText("2026-12-30 08:00:00.000 0B 610B50\n")
        val p = Pieces(radio); p.cut(); assertEquals(listOf("20261230-080000_20261230-080000", "20261231-222519_20261231-222519", "20261231-234125_20261231-234125"), p.waiting().map { it.name.dropLast(12) }); assertEquals(0, File(radio, "fahrt").list()!!.count { it.endsWith(".roh") })
    }
    @Test fun nichtMehrAlsZehnMb() {
        val d = File(radio, "fahrt"); d.mkdirs(); for (i in 10..22) File(d, "202701$i-100000_202701$i-100500_00000000.gz").writeBytes(ByteArray(1_000_000)); val p = Pieces(radio); p.cut()
        assertEquals(10, p.waiting().size); assertTrue("das Älteste fällt weg", p.waiting()[0].name.startsWith("20270113"))
    }
    @Test fun leseFehlerZaehlenNicht() {
        val x = Auswertung(); for (l in listOf("", "Unsinn", "2027-01-02 10:00:00.000", "2027-01-02 10:00:00.000 210C1 610CFFFF", "2027-01-02 10:00:01.000 21AD 61AD00", "2027-01-02 10:00:02.000 210D1 610DZZ", "2027-01-02 10:00:02.100 21AD 61AD0000000000000000FF33FF6A035C0000803C433D411800", "2027-01-02 10:00:03.000 21DD -")) x.line(l)
        assertNull(x.values()["max_rpm"]); assertNull("120 mm³ beim Abstellen", x.values()["max_einspritz_mm3"]); assertEquals(0.0, x.values()["km"]!!, 0.0)
    }
}
