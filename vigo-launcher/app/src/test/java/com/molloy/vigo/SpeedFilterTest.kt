package com.molloy.vigo

import org.junit.Assert.*
import org.junit.Test

class SpeedFilterTest {
    private fun run(vararg v: Float, acc: Float = 8f, stand: Int = 0): List<Float> {
        val f = SpeedFilter(); var t = 1_000_000L
        repeat(stand) { f.add(0f, t, acc); t += 1000 }
        return v.map { x -> f.add(x, t, acc).also { t += 1000 } }
    }
    @Test fun ausreisserNachErsterOrtung() = assertEquals(listOf(0f, 0f, 0f, 0f), run(16f, 0f, 0f, 0f))
    @Test fun ausreisserImStand() = assertEquals(listOf(0f, 0f, 0f, 0f), run(0f, 40f, 38f, 0f, stand = 20))
    @Test fun losfahrenKommtBeimZweitenWert() = assertEquals(listOf(0f, 9f, 16f, 25f), run(5f, 9f, 16f, 25f, stand = 20))
    @Test fun appStartWaehrendDerFahrt() = assertEquals(listOf(0f, 0f, 90f, 91f), run(90f, 91f, 90f, 91f))
    @Test fun sprungWaehrendDerFahrt() = assertEquals(listOf(0f, 0f, 60f, 60f, 61f), run(60f, 60f, 60f, 130f, 61f))
    @Test fun aussetzerAufNull() = assertEquals(listOf(0f, 0f, 80f, 80f, 79f), run(80f, 80f, 80f, 0f, 79f))
    @Test fun vollbremsungFolgtSofort() = assertEquals(listOf(0f, 0f, 80f, 45f, 10f, 0f), run(80f, 80f, 80f, 45f, 10f, 0f))
    @Test fun echterSprungWirdUebernommen() = assertEquals(100f, run(50f, 50f, 50f, 100f, 100f, 100f).last(), 0f)
    @Test fun schlechterEmpfangStrenger() = assertEquals(listOf(0f, 0f, 0f, 0f, 30f), run(30f, 30f, 30f, 30f, 30f, acc = 60f))
    @Test fun lueckeBeginntNeu() {
        val f = SpeedFilter(); for (i in 0..3) f.add(50f, 1000L + i * 1000, 8f)
        assertEquals(0f, f.add(50f, 20_000, 8f), 0f)
    }
}
