package com.molloy.navi

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class TouchTaktTest {
    /** Berührungen alle 17 ms, WLAN verzögert zufällig 5–105 ms und hält die Reihenfolge ein (TCP). */
    private fun run(seed: Int, jitter: Int): Pair<List<Long>, List<Long>> {
        val r = java.util.Random(seed.toLong()); val k = TouchTakt(); val raw = ArrayList<Long>(); val out = ArrayList<Long>(); var last = 0L; var t = 1000L
        for (i in 0 until 200) { t += 17; var a = t + 500_000 + 5 + r.nextInt(jitter); if (a < last) a = last; last = a; raw += a; out += k.due(t, a) }
        return raw to out
    }
    /** Größtes Tempo gegenüber dem Finger über 5 Schritte (so lang schaut Android etwa zurück). */
    private fun peak(l: List<Long>) = (40 until l.size - 5).maxOf { 85.0 / maxOf(1, l[it + 5] - l[it]) }

    @Test fun gleichmaessig() {
        for (s in 1..20) {
            val (raw, out) = run(s, 100)
            assertTrue("roh ${peak(raw)}", peak(raw) > 1.8)
            assertTrue("Takt ${peak(out)}", peak(out) < 1.35)
            for (i in out.indices) { assertTrue(out[i] >= raw[i]); assertTrue(out[i] - raw[i] <= TouchTakt.MAX); if (i > 0) assertTrue(out[i] >= out[i - 1]) }
        }
    }
    @Test fun gutesNetzOhneVerzoegerung() { val (raw, out) = run(1, 3); assertTrue(out.indices.maxOf { out[it] - raw[it] } <= 6) }
    /** Kurz anhalten und dann loslassen muss als Anhalten ankommen, sonst rollt die Liste nach. */
    @Test fun anhaltenBleibt() {
        val k = TouchTakt(); var t = 0L; var o = 0L
        repeat(20) { t += 17; o = k.due(t, t + 9000 + (if (it % 4 == 0) 60 else 5)) }
        val up = k.due(t + 200, t + 200 + 9005); assertTrue("${up - o}", up - o >= 100)
    }
    @Test fun neustartDerUhr() { val k = TouchTakt(); k.due(900_000, 1_000_000); assertEquals(1_000_050L, k.due(10, 1_000_050)) }

    @Test fun zerlegen() {
        val touch = ByteArray(32).also { it[0] = 2; it[1] = 2; it[24] = 1; it[27] = 5 }
        val app = byteArrayOf(16, 3, 65, 66, 67); val alles = touch + byteArrayOf(10, 0) + app + byteArrayOf(21, 1, 2, 3, 4) + ByteArray(14) + touch
        for (stueck in listOf(1, 7, 33, 500)) {
            val got = ArrayList<ByteArray>(); val s = TouchTakt.Split { got += it }
            alles.toList().chunked(stueck).forEach { s.feed(it.toByteArray(), it.size) }
            assertEquals(listOf(32, 2, 5, 5, 14, 32), got.map { it.size }); assertArrayEquals(alles, got.reduce { a, b -> a + b })
        }
        assertEquals(0x01000005L, TouchTakt.time(touch, 0)); TouchTakt.clearTime(touch, 0); assertEquals(0L, TouchTakt.time(touch, 0))
        val got = ArrayList<ByteArray>(); val s = TouchTakt.Split { got += it }; s.feed(byteArrayOf(99, 1, 2), 3); s.feed(byteArrayOf(2), 1); assertEquals(4, got.sumOf { it.size })
    }
}
