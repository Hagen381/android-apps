package com.molloy.vigo

import org.junit.Assert.*
import org.junit.Test

class SpeedLogTest {
    private fun drive(vararg v: Float): SpeedLog { val l = SpeedLog(); v.forEachIndexed { i, x -> l.add(x, x, x / 3.6, 10_000L + i * 1000) }; return l }
    @Test fun kennzahlen() { val l = drive(0f, 0f, 36f, 36f, 36f); assertEquals(36f, l.top, 0f); assertEquals(30.0, l.meters, 0.01); assertEquals(3000L, l.driveMs); assertEquals(1000L, l.standMs); assertEquals(36f, l.average, 0.1f) }
    @Test fun nullAufHundert() { val l = drive(0f, 0f, 20f, 40f, 60f, 80f, 120f); assertEquals(4.5f, l.last100, 0.01f); assertEquals(4.5f, l.best100, 0.01f) }
    @Test fun abbruchZaehltNicht() = assertEquals(0f, drive(0f, 0f, 40f, 60f, 30f, 60f, 105f).last100, 0f)
    @Test fun startWaehrendDerFahrtZaehltNicht() = assertEquals(0f, drive(80f, 90f, 105f).last100, 0f)
    @Test fun luecke() {
        val l = SpeedLog(); l.add(50f, 50f, 10.0, 10_000); l.add(50f, 50f, 10.0, 11_000); l.add(50f, 50f, 10.0, 60_000)
        assertEquals(1000L, l.driveMs)
        val s = l.series(60, 61, 60_000); assertTrue(s[30].isNaN()); assertEquals(50f, s[60], 0f); assertEquals(50f, s[11], 0f)
    }
    @Test fun ringUeberlauf() { val l = SpeedLog(10); for (i in 0..24) l.add(i.toFloat(), i.toFloat(), 1.0, 1000L + i * 1000); assertEquals(24f, l.series(10, 11, 25_000).last(), 0f) }
    @Test fun warnungRichtung() {
        assertTrue(Alarms.hit(AlarmDef(105f, 1f, 0f, 1f), 105f, 106f)); assertFalse(Alarms.hit(AlarmDef(105f, 1f, 0f, 1f), 105f, 105f))
        assertTrue(Alarms.hit(AlarmDef(11.8f, 1f, 0f, 1f, below = true), 11.8f, 11.5f)); assertTrue(Alarms.hit(AlarmDef(4.9f, 1f, 0f, 1f, abs = true), 4.9f, -5f))
    }
}
