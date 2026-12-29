package com.molloy.vigo

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [27], application = android.app.Application::class)
class TankbuchTest {
    private fun t(m: Int, d: Int) = Calendar.getInstance().apply { clear(); set(2026, m - 1, d, 18, 40) }.timeInMillis
    private fun f(t: Long, l: Float, p: Float, odo: Int, full: Boolean = true) = Fill(t, l, p, l * p, odo, full)

    @Test fun verbrauchVonVollZuVoll() {
        val d = TankData(listOf(f(t(12, 20), 50f, 30f, 10_500), f(t(12, 10), 60f, 30f, 10_000)), 10_600.0, 76, t(12, 29))
        assertEquals(1, d.segs.size); assertEquals(10f, d.avg!!, 0.01f); assertEquals(3f, d.perKm!!, 0.01f)
        assertEquals(66f, d.left!!, 0.01f); assertEquals("bis E, nicht bis trocken", 540, d.range); assertEquals(54f / 64f, d.gauge!!, 0.001f); assertEquals(660, d.rangeAt(d.avg)); assertEquals(100.0, d.since!!, 0.01)
        assertEquals(560, d.rangeAt(d.avg, 10f))
    }
    @Test fun teiltankungZaehltMit() {
        val d = TankData(listOf(f(t(12, 1), 60f, 30f, 10_000), f(t(12, 5), 20f, 30f, 10_300, false), f(t(12, 9), 30f, 30f, 10_500)), 10_500.0, 76, t(12, 9))
        assertEquals(1, d.segs.size); assertEquals(10f, d.avg!!, 0.01f)
        // nach der Teiltankung: 76 − 30 + 20 = 66, aber Rest erst mit bekanntem Durchschnitt
        val e = TankData(d.fills + f(t(12, 12), 10f, 30f, 10_700, false), 10_800.0, 76, t(12, 13))
        assertEquals(76f - 20f + 10f - 10f, e.left!!, 0.01f)
    }
    @Test fun ohneDatenKeineZahlen() {
        val d = TankData(emptyList(), null, 76, t(12, 29)); assertNull(d.avg); assertNull(d.left); assertNull(d.range); assertNull(d.trend)
        val e = TankData(listOf(f(t(12, 1), 60f, 30f, 10_000)), 10_100.0, 76, t(12, 2)); assertNull(e.avg); assertNull(e.left)
    }
    @Test fun monate() {
        val d = TankData(listOf(f(t(10, 1), 10f, 30f, 1), f(t(12, 1), 20f, 30f, 2), f(t(12, 2), 10f, 30f, 3)), null, 76, t(12, 29))
        assertEquals(listOf(0f, 0f, 0f, 300f, 0f, 900f), d.months(6).map { it.cost }); assertEquals(1200f, d.yearCost(), 0.1f)
        assertEquals(7, d.months(6).first().month + 1)
    }
    @Test fun speichernUndLesen() {
        val l = listOf(f(t(12, 1), 46.1f, 30.94f, 187_412), f(t(12, 9), 20f, 31f, 187_900, false)); val r = Tankbuch.read(Tankbuch.write(l))
        assertEquals(2, r.size); assertEquals(46.1f, r[0].liters, 0.001f); assertEquals(187_412, r[0].odo); assertFalse(r[1].full); assertEquals(l[1].t, r[1].t)
    }
    @Test fun formularRechnet() {
        val a = FillForm(30.94f, 187_412)
        for (k in listOf("4", "6", ",", "1")) a.key(k)
        assertEquals("1426,33", a.s[FillForm.S]); assertEquals(FillForm.S, a.auto); assertNull(a.error(emptyList()))
        // Summe getippt: jetzt gilt Liter und Summe, der Preis wird gerechnet
        a.pick(FillForm.S); for (k in listOf("1", "5", "0", "0")) a.key(k)
        assertEquals(FillForm.P, a.auto); assertEquals("32,54", a.s[FillForm.P])
        // Nur Summe und Preis: Liter werden gerechnet
        val b = FillForm(30f, 100); b.pick(FillForm.S); for (k in "1500") b.key("$k"); assertEquals("50,00", b.s[FillForm.L])
        b.pick(FillForm.KM); for (k in "1234567") b.key("$k"); assertEquals("123456", b.s[FillForm.KM]); b.key("⌫"); assertEquals("12345", b.s[FillForm.KM])
    }
    @Test fun formularPrueft() {
        val all = listOf(f(1000, 40f, 30f, 10_000)); val a = FillForm(30f, null); a.key("5")
        assertEquals("Kilometerstand fehlt", a.error(all)); a.pick(3); for (k in "9999") a.key("$k"); assertEquals("Kilometerstand muss über 10000 liegen", a.error(all))
        a.pick(3); for (k in "10500") a.key("$k"); assertNull(a.error(all)); assertEquals("Ergibt 1,0 l/100 km", a.doubt(all, 76))
        a.pick(0); for (k in "50") a.key("$k"); assertNull(a.doubt(all, 76)); a.pick(0); for (k in "90") a.key("$k"); assertNotNull(a.doubt(all, 76))
    }
    @Test fun kilometerNurInFahrt() {
        val k = KmFilter(); var t = 1000L; var m = 0f; var d = 0f
        fun s(kmh: Float, step: Float, acc: Float = 8f) { t += 1000; d += step; val x = k.add(kmh, t, acc, d); m += x; if (k.move) d = 0f }
        // Eine Stunde Stand mit wackelndem GPS
        for (i in 0 until 3600) { d = if (i % 2 == 0) 6f else 2f; s(0.5f, 0f) }
        assertEquals(0f, m, 0f); d = 0f
        // 10 min mit 72 km/h = 12 km
        var v = 0f; for (i in 0 until 8) { v += 9f; s(v, v / 3.6f) }; val a = m
        for (i in 0 until 600) s(72f, 20f)
        assertEquals(12_000f, m - a, 5f)
        // schlechter Empfang wird überbrückt, ein Sprung nicht gezählt
        val b = m; for (i in 0 until 10) s(72f, 20f, 200f); for (i in 0 until 5) s(72f, 20f); assertEquals(300f, m - b, 5f)
        val c = m; s(72f, 9000f); assertEquals(0f, m - c, 0f)
    }
    @Test fun kilometerstandNachEintrag() {
        val c = org.robolectric.RuntimeEnvironment.getApplication(); Tankbuch.forget()
        Tankbuch.save(c, f(5000, 40f, 30f, 20_000)); assertEquals(20_000.0, Km.now(c)!!, 0.01)
        Tankbuch.save(c, f(4000, 40f, 30f, 19_500)); assertEquals("Nachtrag ändert den Stand nicht", 20_000.0, Km.now(c)!!, 0.01)
        Tankbuch.save(c, f(6000, 40f, 30f, 20_010), 5000); assertEquals(2, Tankbuch.all(c).size); assertEquals(20_010.0, Km.now(c)!!, 0.01)
        Tankbuch.delete(c, 4000); assertEquals(1, Tankbuch.all(c).size); Tankbuch.delete(c, 6000)
    }
}
