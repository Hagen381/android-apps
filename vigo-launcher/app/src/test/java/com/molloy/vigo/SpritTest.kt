package com.molloy.vigo

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [27], application = android.app.Application::class)
class SpritTest {
    private val min = 60_000L
    private var el = 1_000_000L; private var wall = 1_798_870_000_000L
    /** 60 km/h bei 2000 U/min und 20 mm³: 4,8 l/h, also 8 l/100 km. */
    private fun fahre(m: Int) { repeat(m * 30) { Sprit.add(el, 20f, 2000f, 60f, wall); el += 2000; wall += 2000; org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(2)) } }
    @Test fun zaehlt() {
        val c = RuntimeEnvironment.getApplication(); c.getSharedPreferences("sprit", 0).edit().clear().commit(); c.getSharedPreferences("tankbuch", 0).edit().clear().commit(); Tankbuch.forget(); Sprit.forget()
        Tankbuch.save(c, Fill(1000, 60f, 41f, 2460f, 0, true)); Sprit.load(c)
        fahre(30); assertEquals(30.0, Sprit.trip.km, 0.1); assertEquals(2.4, Sprit.trip.liters, 0.02); assertEquals(8f, Sprit.trip.average, 0.02f); assertEquals(8f, Sprit.tank.average, 0.02f)
        // Radio aus (App beendet) und nach 10 Minuten Tankstopp weiter: gleiche Fahrt, höchstens 15 s verloren
        Sprit.forget(); Sprit.load(c); wall += 10 * min; el += 10 * min; assertTrue(Sprit.current(wall)); assertEquals(30.0, Sprit.trip.km, 0.3)
        fahre(10); assertEquals(40.0, Sprit.trip.km, 0.4)
        // nach einer Stunde Pause: bis zum Losfahren die letzte Fahrt, dann eine neue; seit dem Tanken läuft weiter
        wall += 60 * min; el += 60 * min; assertFalse(Sprit.current(wall)); assertEquals(40.0, Sprit.trip.km, 0.4)
        fahre(5); assertEquals(5.0, Sprit.trip.km, 0.1); assertEquals(45.0, Sprit.tank.km, 0.5); assertTrue(Sprit.current(wall))
        // neue Tankung: seit dem Tanken von vorn, die Fahrt läuft weiter
        Tankbuch.save(c, Fill(2000, 40f, 42f, 1680f, 0, true)); Sprit.load(c); assertEquals(0.0, Sprit.tank.km, 0.0); assertEquals(5.0, Sprit.trip.km, 0.1)
        assertTrue(Sprit.tank.average.isNaN())
        for (f in Tankbuch.all(c)) Tankbuch.delete(c, f.t); Sprit.forget()
    }
}
