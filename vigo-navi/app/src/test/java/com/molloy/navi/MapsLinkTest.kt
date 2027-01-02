package com.molloy.navi

import org.junit.Assert.*
import org.junit.Test

class MapsLinkTest {
    private fun dump(time: String, from: String, dat: String, cmp: String = "com.google.android.apps.maps/com.google.android.maps.MapsActivity") = """
mLastHomeActivityStartRecord:
  Intent { act=android.intent.action.MAIN cat=[android.intent.category.HOME] flg=0x10000100 cmp=x/.Home }
mLastStarter:
  mCurrentUser=0
  mLastStartActivityTimeMs=$time
  mLastStartActivityResult=0
  mStartActivity:
    packageName=com.google.android.apps.maps processName=com.google.android.apps.maps
    launchedFromUid=10234 launchedFromPackage=$from launchedFromFeature=null userId=0
    Intent { act=android.intent.action.VIEW dat=$dat flg=0x10000000 xflg=0x4 pkg=com.google.android.apps.maps cmp=$cmp }
"""
    private val l = "https://maps.app.goo.gl/AbC123?g_st=iw"
    private val now = 13 * 3600 + 22 * 60 + 57
    @Test fun gefunden() {
        assertEquals(l, MapsLink.find(dump("02.01.2027, 13:22:55", "com.whatsapp", l), now, 6))
        assertEquals(l, MapsLink.find(dump("Jan 2, 2027 1:22:55 PM", "com.anthropic.claude", l), now, 6))
        assertEquals("geo:51.5,-0.12?q=Ort", MapsLink.find(dump("02.01.2027, 13:22:58", "com.whatsapp", "geo:51.5,-0.12?q=Ort"), now, 6))
    }
    @Test fun nicht() {
        assertNull("alt", MapsLink.find(dump("02.01.2027, 13:22:40", "com.whatsapp", l), now, 6))
        assertNull("selbst gestartet", MapsLink.find(dump("02.01.2027, 13:22:55", "com.android.shell", l), now, 6))
        assertNull("andere App", MapsLink.find(dump("02.01.2027, 13:22:55", "com.whatsapp", "https://example.com/", "com.android.chrome/.Main"), now, 6))
        assertNull(MapsLink.find("", now, 6))
    }
    /** Der Grund fürs Protokoll verrät nie den Link. */
    @Test fun grund() {
        val w = MapsLink.why(dump("02.01.2027, 13:22:40", "com.whatsapp", "geo:51.5,-0.12?q=Ort"), now, 6)
        assertEquals("letzter Start vor 17 s (erlaubt 6), von com.whatsapp, Ziel com.google.android.apps.maps, Aktion VIEW, Art geo", w)
        assertFalse(MapsLink.why(dump("02.01.2027, 13:22:55", "com.whatsapp", l, "com.android.chrome/.Main"), now, 6).contains("goo.gl"))
        assertTrue(MapsLink.why("", now, 6).startsWith("kein letzter Start"))
    }
    /** So kürzen manche Geräte Weblinks: dann lieber nichts öffnen als Maps ohne Ort. */
    @Test fun gekuerzt() {
        val d = dump("02.01.2027, 13:22:55", "com.anthropic.claude", "https://www.google.com/...")
        assertNull(MapsLink.find(d, now, 6)); assertTrue(MapsLink.why(d, now, 6).endsWith("Art https (gekürzt)")); assertFalse("gekürzt" in MapsLink.why(dump("02.01.2027, 13:22:55", "com.whatsapp", l), now, 6))
    }
    @Test fun direkt() {
        val s = "https://www.google.com/maps/search/?api=1&query=Ort"; val b = "com.android.chrome"
        assertEquals(s, MapsLink.direct(s, b)); assertEquals(l, MapsLink.direct(l, b)); assertEquals("geo:1,2", MapsLink.direct("geo:1,2", "android")); assertEquals("https://www.google.com/x", MapsLink.direct("https://www.google.com/x", MapsLink.PKG))
        for (u in listOf("https://www.google.com/search?q=maps", "https://example.com/maps/", "https://www.google.com/mapsx")) assertNull(u, MapsLink.direct(u, b))
    }
    @Test fun leerzeichen() {
        assertEquals("geo:51.5,-0.12?q=51.5,-0.12(Mein%20Ort%20am%20Platz)", MapsLink.direct("geo:51.5,-0.12?q=51.5,-0.12(Mein Ort am\nPlatz)", MapsLink.PKG))
        assertEquals("https://maps.google.com/maps?q=loc:51.5,-0.12%20(Ort)", MapsLink.direct("https://maps.google.com/maps?q=loc:51.5,-0.12 (Ort)", "android"))
    }
    /** Die Form fürs Protokoll verrät weder Ort noch Namen. */
    @Test fun form() {
        assertEquals("geo mit q, 31 Zeichen, Leerzeichen", MapsLink.shape("geo:51.5,-0.12?q=51.5(Mein Ort)"))
        assertEquals("https maps.google.com mit q,z, 46 Zeichen", MapsLink.shape("https://maps.google.com/maps?q=51.5,-0.12&z=17")); assertEquals("ohne Link", MapsLink.shape(null))
        val w = MapsLink.shape("https://geheim.example/a?ort=Haus"); assertEquals("https andere Seite mit ort, 33 Zeichen", w)
    }
    @Test fun kurzlink() {
        val voll = "https://www.google.com/maps/place/Ort/@51.5,-0.12,17z"; val kurz = "https://maps.app.goo.gl/AbC?g_st=ac"
        assertTrue(MapsLink.isShort(kurz)); assertTrue(MapsLink.isShort("https://goo.gl/maps/x")); assertFalse(MapsLink.isShort(voll)); assertFalse(MapsLink.isShort("https://goo.gl.boese.example/x"))
        assertEquals(voll, MapsLink.expand(kurz) { voll })
        assertEquals("über zwei Kurzlinks", voll, MapsLink.expand("http://goo.gl/maps/x") { if (it == "https://goo.gl/maps/x") kurz else voll })
        assertNull("keine Antwort", MapsLink.expand(kurz) { null }); assertNull("fremde Seite", MapsLink.expand(kurz) { "https://example.com/maps/" }); assertNull("im Kreis", MapsLink.expand(kurz) { kurz })
        assertNull("Zustimmungsseite", MapsLink.expand(kurz) { "https://consent.google.com/ml?continue=x" })
    }
    @Test fun alsRoute() {
        fun r(z: String) = "https://www.google.com/maps/dir/?api=1&destination=$z&travelmode=driving"
        assertEquals("aufgelöster Kurzlink", r("Ort+A,+Weg+1"), MapsLink.asRoute("https://maps.google.com/?q=Ort+A,+Weg+1&ftid=0x1:0x2&entry=gps&g_st=ic"))
        assertEquals("genaue Lage vor Name", r("51.5007,-0.1246"), MapsLink.asRoute("https://www.google.com/maps/place/Big+Ben/@51.6,-0.2,17z/data=!4m6!3m5!1s0x1:0x2!8m2!3d51.5007!4d-0.1246!16z?entry=ttu"))
        assertEquals(r("Big+Ben"), MapsLink.asRoute("https://www.google.com/maps/place/Big+Ben/@51.6,-0.2,17z"))
        assertEquals(r("Big%20Ben"), MapsLink.asRoute("https://www.google.com/maps/search/?api=1&query=Big%20Ben"))
        assertEquals("nur Kartenmitte", r("51.6,-0.2"), MapsLink.asRoute("https://www.google.com/maps/@51.6,-0.2,17z"))
        assertEquals(r("51.5,-0.12"), MapsLink.asRoute("geo:0,0?q=51.5,-0.12(Mein%20Ort)")); assertEquals(r("51.5,-0.12"), MapsLink.asRoute("geo:51.5,-0.12?z=15")); assertEquals(r("Big+Ben"), MapsLink.asRoute("geo:0,0?q=Big+Ben"))
        for (u in listOf("https://www.google.com/maps/dir/?api=1&destination=X", "https://www.google.com/maps/dir/A/B/", "https://maps.google.com/?daddr=1,2", "https://www.google.com/maps", "geo:0,0")) assertNull(u, MapsLink.asRoute(u))
    }
    @Test fun saubereLinks() {
        assertEquals("https://www.google.com/maps/dir/?api=1&destination=51.5,-0.12&dir_action=navigate", MapsLink.clean("google.navigation:q=51.5,-0.12&mode=d"))
        for (u in listOf("https://www.google.com/maps/place/X", "https://maps.google.co.th/?q=1,2", "https://goo.gl/maps/x")) assertEquals(u, MapsLink.clean(u))
        for (u in listOf("https://google.com.boese.example/maps", "https://notgoogle.com/maps", "intent://x", "file:///x")) assertNull(u, MapsLink.clean(u))
    }
}
