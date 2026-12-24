package com.molloy.vigo

import org.junit.Assert.*
import org.junit.Test

class AkkuTest {
    @Test fun laedt() = assertEquals(51 to true, parseAkku("51 L"))
    @Test fun laedtNicht() = assertEquals(51 to false, parseAkku(" 51 "))
    @Test fun unbekannt() { assertEquals(-1 to false, parseAkku("-1")); assertEquals(-1 to false, parseAkku("")) }
}
