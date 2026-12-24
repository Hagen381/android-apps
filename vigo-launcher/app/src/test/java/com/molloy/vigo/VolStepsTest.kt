package com.molloy.vigo

import org.junit.Assert.*
import org.junit.Test

class VolStepsTest {
    private fun at(v: Int) = VolSteps().apply { set(10, v) }
    @Test fun lauterUndLeiser() { val s = at(10); assertEquals(1, s.change(10, 11, 1000)); assertEquals(-1, s.change(10, 10, 2000)); assertEquals(0, s.change(10, 10, 3000)) }
    @Test fun ersterWertUnbekannt() = assertEquals(0, VolSteps().change(10, 12, 1000))
    @Test fun eigenesZurueckstellenZaehltNicht() {
        val s = at(10); assertEquals(1, s.change(10, 11, 1000)); assertEquals(1, s.change(10, 12, 1200))
        s.set(10, 10); assertEquals(0, s.change(10, 10, 2000))
        assertEquals(1, s.change(10, 11, 3000)); assertEquals(-1, s.change(10, 10, 4000))
    }
    @Test fun schieberegler() { val s = at(10); assertEquals(0, s.change(10, 25, 1000)); assertEquals(1, s.change(10, 26, 2000)) }
    @Test fun telefonUndNaviNicht() { val s = VolSteps(); for (id in listOf(13, 16, 65)) { s.set(id, 5); assertEquals(0, s.change(id, 6, 1000)) } }
    @Test fun doppelteMeldungAufZweiKanaelen() {
        val s = at(10); s.set(12, 10)
        assertEquals(1, s.change(10, 11, 1000)); assertEquals(0, s.change(12, 11, 1010)); assertEquals(1, s.change(12, 12, 2000))
    }
    @Test fun nieAmAnschlagParken() { assertEquals(1, VolSteps.park(0, 0, 40)); assertEquals(39, VolSteps.park(40, 0, 40)); assertEquals(17, VolSteps.park(17, 0, 40)); assertEquals(5, VolSteps.park(5, 0, 0)) }
}
