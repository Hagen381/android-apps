package com.molloy.vigo

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [27], application = android.app.Application::class)
class KlimaTest {
    @Test fun taktenZaehltDurch() {
        val m = AcMeter(); var t = 1_000_000L
        for (i in 0..100) { m.add(t, i % 2 == 0, true); t += 7000 }
        assertEquals(700_000L, m.ms)
        // ausgeschaltet: läuft höchstens eine Minute nach
        for (i in 0..100) { m.add(t, false, true); t += 7000 }; assertTrue(m.ms in 700_000..761_000)
        val a = m.ms; for (i in 0..9) { m.add(t, true, false); t += 7000 }; assertEquals("Motor aus", a, m.ms)
        t += 3_600_000; m.add(t, true, true); assertEquals("Pause zählt nicht", a, m.ms)
    }
    @Test fun staerke() {
        val l = AcLevel(); var t = 1_000_000L
        for (i in 0..5) { l.add(t, i % 2 == 0, true); t += 3000 }
        assertEquals("sofort an", 1f, l.on(t), 0f); assertTrue("noch zu wenige Messungen", l.pct(t).isNaN())
        for (i in 0 until 100) { l.add(t, i % 4 != 3, true); t += 3000 }
        assertEquals(75f, l.pct(t - 3000), 3f)
        for (i in 0 until 15) { l.add(t, false, true); t += 3000 }; assertEquals("kurze Pause", 1f, l.on(t), 0f); assertTrue(l.pct(t) < 60f)
        for (i in 0 until 10) { l.add(t, false, true); t += 3000 }; assertEquals(0f, l.on(t), 0f); assertEquals(0f, l.pct(t), 0f)
        l.add(t, true, true); l.add(t, true, false); assertEquals("Motor aus", 0f, l.on(t), 0f)
    }
    @Test fun neuNachDemTanken() {
        val c = RuntimeEnvironment.getApplication(); val k = "Klima seit dem Tanken: "; Tankbuch.forget(); Klima.forget()
        Tankbuch.save(c, Fill(1000, 60f, 41.01f, 2460f, 10_000, true)); assertEquals(k + "–", Klima.text(c, 41.01f))
        fun fahren(min: Int) { for (i in 0 until min * 6) { Klima.add(true, true); org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(10)) }; Klima.add(true, true) }
        fahren(30); assertEquals(k + "30 min, ca. 7 THB", Klima.text(c, 41.01f)); fahren(162); assertEquals(k + "3,2 h, ca. 47 THB", Klima.text(c, 41.01f)); assertEquals(k + "3,2 h", Klima.text(c, null))
        Klima.forget(); assertEquals("nach Neustart", k + "3,2 h", Klima.text(c, null))
        Tankbuch.save(c, Fill(2000, 50f, 40f, 2000f, 10_500, true)); assertEquals(k + "–", Klima.text(c, 40f)); fahren(5); assertEquals(k + "5 min, ca. 1 THB", Klima.text(c, 40f))
        Tankbuch.delete(c, 2000); assertEquals(k + "5 min", Klima.text(c, null)); Tankbuch.delete(c, 1000); Tankbuch.forget(); Klima.forget()
    }
}
