package com.molloy.vigo

import org.junit.Assert.*
import org.junit.Test

class WeatherTest {
    private fun j(v: String) = """{"current_units":{"temperature_2m":"°C"},"current":{"interval":900,"temperature_2m":$v}}"""
    @Test fun wertStattEinheit() = assertEquals(32, Weather.parse(j("31.9")))
    @Test fun ganzeZahlUndMinus() { assertEquals(28, Weather.parse(j("28"))); assertEquals(-4, Weather.parse(j("-3.6"))) }
    @Test fun ohneWert() { assertNull(Weather.parse(j("null"))); assertNull(Weather.parse("Fehler")) }
    @Test fun standortNurGrob() = assertTrue(Weather.url(13.75633, 100.50177).contains("latitude=13.8&longitude=100.5&"))
}
