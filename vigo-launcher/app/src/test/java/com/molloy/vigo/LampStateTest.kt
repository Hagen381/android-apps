package com.molloy.vigo

import org.junit.Assert.*
import org.junit.Test

class LampStateTest {
    private val red = LampState(true, 0xFF0000, 100, -1, 50)

    @Test fun textUndZurueck() = assertEquals(red.copy(color = 0x0000FF), LampState.parse(red.copy(color = 0x0000FF).text().split(",")))
    @Test fun befehle() {
        assertFalse(red.after("off").on)
        val m = red.after("mode", 13); assertEquals("Pulsieren Blau", m.words())
        val c = m.after("off").after("color", 0, 255, 0); assertTrue(c.on); assertEquals("Grün", c.words())
        assertEquals(40, red.after("bright", 40).bright); assertEquals(red.color, red.after("bright", 40).color)
        assertEquals("aus", red.after("off").words())
    }
    @Test fun leistenGetrenntAusAntwort() {
        val s = "1,FF0000,100,-1,50,A=1/1/FF0000/100/-1/50,B=0/0/0000FF/30/13/70"
        assertEquals(red, LampState.parse(s.split(",")))
        assertEquals(true to red, LampState.zone(s, "A"))
        assertEquals(false to LampState(false, 0x0000FF, 30, 13, 70), LampState.zone(s, "B"))
    }
    @Test fun alteAntwortOhneLeisten() { assertNull(LampState.zone("1,FF0000,100,-1,50", "A")); assertNull(LampState.parse(listOf("1", "x"))) }
    @Test fun gleichesAussehen() {
        val blue = red.copy(color = 0x0000FF)
        assertFalse(red.looksLike(blue)); assertTrue(red.looksLike(red.copy(speed = 9)))
        assertTrue(red.after("mode", 13).looksLike(blue.after("mode", 13)))
    }
    @Test fun farbnamen() { assertEquals("Weiß", LampState.colorName(0xFFFFFF)); assertEquals("Pink", LampState.colorName(0xFF00C0)); assertEquals("Rot", LampState.colorName(0xF80505)) }
}
