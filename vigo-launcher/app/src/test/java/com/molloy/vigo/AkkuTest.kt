package com.molloy.vigo

import org.junit.Assert.*
import org.junit.Test

class AkkuTest {
    @Test fun laedt() = assertEquals(51 to true, parseAkku("51 L"))
    @Test fun laedtNicht() = assertEquals(51 to false, parseAkku(" 51 "))
    @Test fun unbekannt() { assertEquals(-1 to false, parseAkku("-1")); assertEquals(-1 to false, parseAkku("")) }
    @Test fun ringfarbe() {
        assertEquals(CHARGE_BLUE, ringColor(14, true, 1)); assertEquals(batColor(14), ringColor(14, false, 1))
        assertEquals(batColor(82), ringColor(82, false, 1)); assertEquals(1, ringColor(-1, false, 1))
    }
}
