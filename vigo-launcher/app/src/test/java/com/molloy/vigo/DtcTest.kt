package com.molloy.vigo

import org.junit.Assert.*
import org.junit.Test

class DtcTest {
    @Test fun codesEindeutigUndVollstaendig() {
        assertEquals(59, Dtcs.all.size); assertEquals(Dtcs.all.size, Dtcs.all.map { it.code }.toSet().size)
        for (d in Dtcs.all) {
            assertTrue(d.code, Regex("[PUB][0-9A-F]{4}").matches(d.code)); assertTrue(d.code, d.causes.isNotEmpty() && d.causes.all { it.isNotBlank() })
            assertTrue(d.code, Regex("05-\\d+").matches(d.page)); assertEquals(d.code, d.safe.isEmpty(), d.until.isEmpty())
            assertTrue(d.code, d.blink.length == 2 || d.code == "P0606")
        }
    }
    @Test fun nurFuer2kdFehlt() { for (c in listOf("P0400", "P0405", "P0406")) assertNull(Dtcs.find(c)) }
    @Test fun lampeAusLautHandbuch() = assertEquals(setOf("P0095", "P0097", "P0098", "P0110", "P0112", "P0113", "P0234", "P0339", "P0504", "P0606", "B2799"), Dtcs.all.filter { !it.lamp }.map { it.code }.toSet())
    @Test fun entschluesseln() { assertEquals("P0299", Dtcs.decode(0x02, 0x99)); assertEquals("U0001", Dtcs.decode(0xC0, 0x01)); assertEquals("B2799", Dtcs.decode(0xA7, 0x99)); assertEquals("P1251", Dtcs.decode(0x12, 0x51)) }
    @Test fun beispieleBekannt() { for (c in Obd.stored + Obd.pending) assertNotNull(Dtcs.find(c)) }
}
