package com.molloy.navi

import org.junit.Assert.*
import org.junit.Test

class MapsTextTest {
    @Test fun ortVorKartenausschnitt() = assertEquals("13.746500,100.539200",
        MapsText.coord("https://www.google.com/maps/place/Test/@13.70,100.50,17z/data=!3m1!4b1!4m6!3m5!1s0x0:0x0!8m2!3d13.746500!4d100.539200"))
    @Test fun ausschnitt() = assertEquals("13.70,100.50", MapsText.coord("https://www.google.com/maps/@13.70,100.50,17z"))
    @Test fun abfrage() = assertEquals("13.7,100.5", MapsText.coord("https://maps.google.com/?q=13.7%2C100.5"))
    @Test fun suche() = assertEquals("13.7,100.5", MapsText.coord("https://www.google.com/maps/search/13.7,+100.5?entry=tts"))
    @Test fun ohnePosition() {
        val u = "https://maps.google.com/?q=Test+Gym,+Bangkok&ftid=0x0:0x0"
        assertNull(MapsText.coord(u)); assertEquals("Test Gym, Bangkok", MapsText.query(u))
    }
    @Test fun ungueltig() = assertNull(MapsText.coord("https://maps.google.com/?q=95.5,200.5"))
    @Test fun nurGoogle() {
        assertEquals("https://maps.app.goo.gl/abc", MapsText.link("Test Gym\nhttps://maps.app.goo.gl/abc"))
        assertNull(MapsText.link("https://example.com/maps")); assertNull(MapsText.link("https://google.com.example.org/x"))
        assertTrue(MapsText.google("https://www.google.co.th/maps")); assertFalse(MapsText.google("https://notgoogle.com/"))
    }
    @Test fun name() = assertEquals("Test Gym Bangkok", MapsText.name("Test Gym\nBangkok\nhttps://maps.app.goo.gl/abc"))
}
