package com.molloy.vigo

import org.junit.Assert.*
import org.junit.Test

class WarnTest {
    private val v = HashMap<String, Float>()
    private val lim = mapOf("cool" to 105f, "atf" to 120f, "bat" to 11.8f, "boost" to 1.4f, "iat" to 75f, "rpm" to 4300f, "zyl1" to 4.9f, "zyl2" to 4.9f, "zyl3" to 4.9f, "zyl4" to 4.9f)
    private val l = WarnLogic({ v[it] ?: Float.NaN }, { lim[it]!! })
    private var t = 0L
    /** [s] Sekunden vergehen lassen; Kennungen der laufenden Warnungen. */
    private fun run(s: Int): List<String> { var r = emptyList<String>(); repeat(s) { t += 1000; r = l.step(t).map { it.key } }; return r }
    private fun set(vararg p: Pair<String, Float>) { v += p }

    @Test fun normaleFahrtWarntNicht() {
        assertEquals(emptyList<String>(), run(60))     // gar keine Werte
        // Spitzenwerte der ersten Fahrt
        set("rpm" to 2105f, "run" to 700f, "cool" to 88f, "atf" to 76f, "bat" to 13.2f, "boost" to 1.01f, "iat" to 58f, "rail" to 870f, "railSoll" to 951f, "kmh" to 57f, "zyl4" to -0.94f)
        assertEquals(emptyList<String>(), run(120))
    }
    @Test fun hitze() {
        set("rpm" to 1500f, "cool" to 101f); assertEquals(emptyList<String>(), run(15)); assertEquals(listOf("warm"), run(10))
        set("cool" to 106f); assertEquals(listOf("cool"), run(25))
        set("cool" to 104f); assertEquals(listOf("cool"), run(30))     // knapp darunter bleibt sie stehen
        set("cool" to 90f); assertEquals(listOf("cool"), run(5)); assertEquals(emptyList<String>(), run(20))
    }
    @Test fun einAusreisserReichtNicht() { set("cool" to 140f); run(15); set("cool" to 85f); assertEquals(emptyList<String>(), run(30)) }
    @Test fun batterie() {
        set("rpm" to 800f, "run" to 300f, "bat" to 12.5f); assertEquals(emptyList<String>(), run(30)); assertEquals(listOf("charge"), run(10))
        set("bat" to 13.6f); assertEquals(emptyList<String>(), run(15))
        // Zündung an ohne Motor: 12,2 V sind in Ordnung, 11,6 nicht; ohne Verbindung zum Motor gilt dasselbe
        set("rpm" to 0f, "bat" to 12.2f); assertEquals(emptyList<String>(), run(60)); set("bat" to 11.6f); assertEquals(listOf("bat"), run(25))
        v.remove("rpm"); assertEquals(listOf("bat"), run(5))
    }
    @Test fun anlassenWarntNicht() { set("rpm" to 0f, "bat" to 12.4f); run(30); set("rpm" to 250f, "bat" to 9.8f); run(3); set("rpm" to 800f, "run" to 2f, "bat" to 13.5f); assertEquals(emptyList<String>(), run(40)) }
    @Test fun druck() {
        set("rpm" to 2500f, "rail" to 600f, "railSoll" to 850f); assertEquals(emptyList<String>(), run(10)); assertEquals(listOf("rail"), run(10))
        set("rail" to 840f, "boost" to 1.6f); run(20); assertEquals(listOf("boost"), run(1))
    }
    @Test fun duesenNurImLeerlauf() {
        set("rpm" to 1800f, "kmh" to 60f, "cool" to 85f, "zyl3" to 5.4f); assertEquals(emptyList<String>(), run(60))
        set("rpm" to 750f, "kmh" to 0f); assertEquals(listOf("zyl3"), run(25))
    }
    @Test fun codesUndReihenfolge() {
        l.pending = listOf("P0110"); assertEquals(listOf("vorl"), run(1)); l.stored = listOf("P0299"); l.lamp = true
        val w = l.step(++t); assertEquals(listOf("code", "vorl"), w.map { it.key }); assertTrue(w[0].red); assertEquals("P0299", w[0].value)
    }
    @Test fun nachricht() {
        assertEquals("VIGONAVI-WARN cool rot 107 °C", WarnGuard.message(Warning("cool", true, "", "", "107 °C"))); assertEquals("VIGONAVI-WARN test rot", WarnGuard.message(Warning("test", true, "", "", "")))
    }
}
