package com.molloy.vigo

import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [27], application = android.app.Application::class)
class PeaksTest {
    private val c get() = RuntimeEnvironment.getApplication(); private val t = 1_798_870_000_000L; private val min = 60_000L
    @Before fun leer() { Peaks.forget(); Peaks.clear(c) }
    @Test fun hoechsterWertBleibt() {
        Peaks.add("boost", 0.8f, 60f, t); Peaks.add("boost", 1.1f, 72f, t + 1000); Peaks.add("boost", 0.3f, 80f, t + 2000)
        assertEquals(1.1f, Peaks.trip("boost")!!.v, 0f); assertEquals(t + 1000, Peaks.trip("boost")!!.t); assertEquals(72f, Peaks.trip("boost")!!.kmh, 0f); assertEquals(t, Peaks.start)
    }
    @Test fun neueFahrtNachPause() {
        Peaks.add("rpm", 3500f, 90f, t); Peaks.add("rpm", 2000f, 50f, t + 20 * min); assertEquals("Tankstopp", 3500f, Peaks.trip("rpm")!!.v, 0f)
        Peaks.add("rpm", 2200f, 50f, t + 55 * min); assertEquals(2200f, Peaks.trip("rpm")!!.v, 0f); assertEquals(3500f, Peaks.best("rpm")!!.v, 0f)
    }
    @Test fun unsinnZaehltNicht() {
        Peaks.add("rpm", 16383f, 50f, t); Peaks.add("cool", Float.NaN, 50f, t); Peaks.add("cons", 90f, 8f, t); Peaks.add("cons", 90f, Float.NaN, t); Peaks.add("bat", 14f, 50f, t)
        for (k in listOf("rpm", "cool", "cons", "bat")) assertNull(k, Peaks.trip(k))
        Peaks.add("cons", 48f, 45f, t); assertEquals(48f, Peaks.trip("cons")!!.v, 0f)
    }
    @Test fun uebersteht_Neustart() {
        Peaks.add("rail", 1400f, 88f, t); org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(5)); Peaks.add("boost", 1.02f, Float.NaN, t + 5000)
        Peaks.forget(); assertNull(Peaks.best("rail")); Peaks.load(c)
        assertEquals(1400f, Peaks.trip("rail")!!.v, 0f); assertEquals(1.02f, Peaks.best("boost")!!.v, 0f); assertTrue(Peaks.trip("boost")!!.kmh.isNaN()); assertEquals(t, Peaks.start)
        Peaks.add("rail", 1000f, 50f, t + 10 * min); assertEquals("Fahrt geht weiter", 1400f, Peaks.trip("rail")!!.v, 0f)
    }
    @Test fun nurBeiLaufendemMotor() {
        try { Obd.link(Obd.ECU); Obd.put("rpm", 0f); Obd.put("cool", 70f); assertNull(Peaks.trip("cool"))
            Obd.put("rpm", 1500f); Obd.put("cool", 71f); assertEquals(71f, Peaks.trip("cool")!!.v, 0f) } finally { Obd.link(Obd.OFF) }
    }
}
