package com.molloy.navi

import org.junit.Assert.*
import org.junit.Test

class CarWarnTest {
    @Test fun lesen() {
        val w = CarWarn.parse("VIGONAVI-WARN cool rot 107 °C")!!
        assertTrue(w.red); assertEquals("Motor zu heiß: 107 °C", w.title)
        assertEquals("Raildruck zu niedrig: 240 bar unter Soll", CarWarn.parse("VIGONAVI-WARN rail gelb 240 bar unter Soll")!!.title)
        assertEquals("Einspritzdüse 3 auffällig: -5,4 mm³", CarWarn.parse("VIGONAVI-WARN zyl3 gelb -5,4 mm³")!!.title)
        assertEquals("Testwarnung", CarWarn.parse("VIGONAVI-WARN test rot")!!.title)
        assertEquals("Fehlercode oder Motorlampe: P0299 P0110", CarWarn.parse("VIGONAVI-WARN code rot P0299 P0110")!!.title)
        for (k in listOf("cool", "warm", "atf", "charge", "over", "bat", "boost", "iat", "rail", "code", "vorl", "zyl1", "zyl4")) assertNotNull(k, CarWarn.parse("VIGONAVI-WARN $k gelb 1"))
    }
    @Test fun fremdesNicht() {
        for (m in listOf("VIGONAVI-WARN foo rot 1", "VIGONAVI-WARN cool lila 1", "VIGONAVI-WARN cool rot http://x.y", "VIGONAVI-WARN cool rot a\nb", "VIGONAVI-WARN cool rot " + "1".repeat(40), "VIGONAVI-WARN")) assertNull(m, CarWarn.parse(m))
    }
}
