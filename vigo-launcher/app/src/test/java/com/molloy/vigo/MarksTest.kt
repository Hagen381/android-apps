package com.molloy.vigo

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [27], application = android.app.Application::class)
class MarksTest {
    private val m = Gauges.CONS
    @Test fun lage() { for ((v, q) in listOf(0f to 0f, 5f to .25f, 10f to .5f, 20f to .625f, 30f to .75f, 50f to 1f, 80f to 1f, -3f to 0f)) assertEquals("$v", q, m.f(v), 0.0001f) }
    @Test fun zurueck() { for (i in 0..50) assertEquals(i.toFloat(), m.at(m.f(i.toFloat())), 0.001f) }
    @Test fun leer() = assertEquals(true, m.f(Float.NaN).isNaN())
    @Test fun farben() { assertEquals(Rc.GRU, Rc.cons(m.f(10f))); assertEquals(Rc.GEL, Rc.cons(m.f(30f))); assertEquals(Rc.HOT, Rc.cons(m.f(50f))) }
}
