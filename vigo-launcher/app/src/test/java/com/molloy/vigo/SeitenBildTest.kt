package com.molloy.vigo

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Zeichnet die Seiten als PNG nach build/seiten – zum Ansehen ohne Radio. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [27], application = android.app.Application::class, qualifiers = "w1280dp-h720dp-land-mdpi")
class SeitenBildTest {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private fun shot(name: String, v: View) {
        v.measure(View.MeasureSpec.makeMeasureSpec(1280, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY)); v.layout(0, 0, 1280, 720)
        center(v)
        val b = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888); v.draw(Canvas(b))
        File("build/seiten").mkdirs(); File("build/seiten/$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    /** Ohne Fenster rückt TextView mittigen Text erst nach diesem Aufruf an seine Stelle. */
    private fun center(v: View) { if (v is android.widget.TextView) v.onPreDraw(); if (v is android.view.ViewGroup) for (i in 0 until v.childCount) center(v.getChildAt(i)) }
    private fun both(name: String, f: () -> View) { for (i in 0..2) { Theme.look = i; shot(name + listOf("_rot", "_blau", "_sw")[i], f()) }; Theme.look = 0 }

    /** Seite mit Umschalter an seiner echten Stelle. */
    private fun tabs(sel: Int, p: View) = android.widget.FrameLayout(ctx).apply {
        addView(p, -1, -1); addView(ctx.vehicleTabs(sel) { }, android.widget.FrameLayout.LayoutParams(490, 46).apply { leftMargin = 100; topMargin = 12 }) }
    @Test fun kacheln() = both("kacheln") { android.widget.FrameLayout(ctx).apply {
        setBackgroundColor(0xFF000000.toInt())
        addView(ctx.tileRow(listOf(R.drawable.ic_speed to "Fahrzeug", R.drawable.ic_nav to "Navigation", R.drawable.ic_music to "Musik", R.drawable.ic_cast to "Mirror", R.drawable.ic_light to "Glow").map { (r, t) -> r to (t to { }) }),
            android.widget.FrameLayout.LayoutParams(1228, 118).apply { leftMargin = 26; topMargin = 578 }) } }

    @Test fun tacho() = both("tacho") { tabs(0, TachoPage(ctx).apply { temp = { 31 };
        value("speed", 92f); value("slope", 12f); slope = "+12 %"; alt = "86 m"; trip = 47_200.0; heading = 48f; refreshObd()
        nav(null, "350 m", "Rechts abbiegen auf Teststraße Nord", "21:07", "38 min · 31 km") }) }
    @Test fun spitzen() {
        both("spitzen_beispiel") { tabs(4, PeakPage(ctx).apply { refresh() }) }
        try {
            Obd.link(Obd.ADAPTER); Obd.link(Obd.ECU); Peaks.clear(ctx)
            shot("spitzen_leer", tabs(4, PeakPage(ctx).apply { refresh() }))
            val t = 1_798_870_000_000L
            for ((k, v) in listOf("kmh" to 118f, "rpm" to 3920f, "boost" to 1.08f, "cons" to 64.2f, "lph" to 33.4f, "inj" to 78.3f, "maf" to 131f, "rail" to 1480f, "cool" to 93f, "atf" to 88f, "iat" to 51f)) Peaks.add(k, v, 96f, t - 86_400_000L)
            for ((k, v) in listOf("kmh" to 97f, "rpm" to 3410f, "boost" to 1.12f, "cons" to 51.7f, "lph" to 29.1f, "inj" to 71.9f, "maf" to 118f, "rail" to 1390f, "cool" to 95f, "atf" to 84f, "iat" to 48f)) Peaks.add(k, v, 74f, t)
            both("spitzen") { tabs(4, PeakPage(ctx).apply { refresh() }) }
        } finally { Obd.link(Obd.OFF); Peaks.clear(ctx) }
        act("spitzen_ganz", PeakActivity::class.java)
    }
    /** Verbrauchsskala bei verschiedenen Werten. */
    @Test fun verbrauch() { for (x in listOf(8f, 10f, 18f, 32f, 50f, 75f)) shot("verbrauch_${x.toInt()}", tabs(0, TachoPage(ctx).apply { value("speed", 70f); value("cons", x); refreshObd() })) }
    /** Ganze Seite mit allen Knöpfen, so wie sie auf dem Radio steht. */
    private fun <T : android.app.Activity> act(name: String, k: Class<T>, i: android.content.Intent = android.content.Intent(), f: (T) -> Unit = { }) {
        val a = org.robolectric.Robolectric.buildActivity(k, i).setup().get(); f(a); org.robolectric.shadows.ShadowLooper.idleMainLooper(3, java.util.concurrent.TimeUnit.SECONDS)
        shot(name, (a.findViewById<android.view.ViewGroup>(android.R.id.content)).getChildAt(0)); a.finish() }
    private fun click(v: View, d: String): Boolean = if (v.contentDescription == d || (v as? android.widget.TextView)?.text == d) v.performClick() else (v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).any { click(g.getChildAt(it), d) } } ?: false
    @Test fun tank() {
        val c = ctx; for (n in listOf("km", "tankbuch")) c.getSharedPreferences(n, 0).edit().clear().commit(); Tankbuch.forget(); Km.reload()
        act("tank_leer", TankActivity::class.java); act("tank_stat_leer", TankStatsActivity::class.java); act("tank_neu_leer", TankEntryActivity::class.java)
        val day = 86_400_000L; val t0 = System.currentTimeMillis() - 2 * day; var odo = 184_300
        for ((i, x) in listOf(Triple(0, 60f, 32.44f), Triple(540, 51.2f, 31.94f), Triple(498, 44.1f, 31.94f), Triple(610, 57.9f, 31.44f), Triple(455, 40.5f, 31.44f), Triple(408, 38.4f, 31.44f), Triple(300, 25f, 30.94f), Triple(198, 22.8f, 30.94f), Triple(512, 56.1f, 30.94f)).withIndex()) {
            odo += x.first; Tankbuch.save(c, Fill(t0 - (8 - i) * 11 * day, x.second, x.third, x.second * x.third, odo, i != 6)) }
        Km.set(c, odo + 128, System.currentTimeMillis())
        for (i in listOf(1, 0, 2)) { Theme.look = i; val s = listOf("_rot", "_blau", "_sw")[i]
            act("tank$s", TankActivity::class.java)
            for (i in 0..3) act("tank_stat$i$s", TankStatsActivity::class.java, android.content.Intent().putExtra("tab", i)) }
        // mit laufendem Motor: Momentanverbrauch, Fahrtkosten und Durchschnitt
        try {
            Sprit.forget(); Sprit.load(c); Obd.link(Obd.ADAPTER); Obd.link(Obd.ECU)
            fun fahre(kmh: Float, rpm: Float, mm: Float, n: Int) { repeat(n) { Obd.put("kmh", kmh); Obd.put("inj", mm); Obd.put("rpm", rpm); org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(2)) } }
            fahre(75f, 1900f, 24f, 590)
            org.junit.Assert.assertEquals(24.5, Sprit.trip.km, 0.2); org.junit.Assert.assertEquals(7.3f, Sprit.trip.average, 0.1f)
            for (i in 0..2) { Theme.look = i; act("tank_fahrt" + listOf("_rot", "_blau", "_sw")[i], TankActivity::class.java) }
            Theme.look = 0; fahre(20f, 2600f, 60f, 3); act("tank_anfahren", TankActivity::class.java); fahre(0f, 750f, 8f, 3); act("tank_stand_motor", TankActivity::class.java)
        } finally { Obd.link(Obd.OFF); Sprit.forget() }
        Theme.blue = true
        act("tank_neu", TankEntryActivity::class.java) { a -> val r = a.window.decorView; for (k in listOf("4", "6", ",", "1")) org.junit.Assert.assertTrue(k, click(r, k)) }
        act("tank_km", KmActivity::class.java) { a -> for (k in "185900") click(a.window.decorView, "$k") }
        act("tank_neu_frage", TankEntryActivity::class.java) { a -> val r = a.window.decorView; click(r, "9"); click(r, "9"); click(r, "Speichern") }
        act("tank_aendern", TankEntryActivity::class.java, android.content.Intent().putExtra("t", Tankbuch.all(c)[3].t))
        act("tacho_tank", TachoActivity::class.java); act("telemetrie_tabs", TelemetryActivity::class.java)
        // Eintragen über die Knöpfe speichert wirklich
        val sf = File(c.getExternalFilesDir(null), "stand.txt"); sf.writeText("60"); Klima.forget(); Klima.load(c); for (i in 0..1152) { Klima.add(true, true); org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(10)) }; act("tank_stand", TankActivity::class.java); org.junit.Assert.assertFalse(sf.exists())
        org.junit.Assert.assertEquals(60f, Tankbuch.level(c)!!.liters, 0.01f); act("tank_stat0_stand", TankStatsActivity::class.java, android.content.Intent().putExtra("tab", 0)); Tankbuch.setLevel(c, Level(System.currentTimeMillis(), 9f, Km.now(c)!!.toInt())); act("tank_reserve", TankActivity::class.java); act("tank_stat0_reserve", TankStatsActivity::class.java, android.content.Intent().putExtra("tab", 0)); Tankbuch.setLevel(c, null)
        val n = Tankbuch.all(c).size; val a = org.robolectric.Robolectric.buildActivity(TankEntryActivity::class.java).setup().get(); val r = a.window.decorView
        for (k in listOf("4", "0", "Kilometerstand", "1", "8", "8", "3", "0", "0", "Speichern")) { org.junit.Assert.assertTrue(k, click(r, k)); org.robolectric.shadows.ShadowLooper.idleMainLooper(300, java.util.concurrent.TimeUnit.MILLISECONDS) }
        org.junit.Assert.assertEquals(n + 1, Tankbuch.all(c).size); org.junit.Assert.assertEquals(188_300, Tankbuch.all(c).last().odo)
        for (f in Tankbuch.all(c)) Tankbuch.delete(c, f.t); Theme.blue = false
    }
    @Test fun schoner() {
        for ((n, p) in listOf(
            "" to PhoneState("S22 Ultra von Hagen", 78, 34, false, 0),
            "_laedt" to PhoneState("S22 Ultra von Hagen", 45, 38, true, 0),
            "_heiss" to PhoneState("S22 Ultra von Hagen", 22, 46, false, 2),
            "_nur_name" to PhoneState("S22 Ultra von Hagen", -1, 0, false, 0),
            "_ohne" to null))
            shot("schoner$n", SaverView(ctx) { }.apply { now = { java.util.Date(126, 11, 26, 21, 47) }; temp = { 27 }; phone = { p } })
    }
    /** Gezeichnetes Beispielbild; [bars] = Breitbild mit schwarzen Balken in einem Quadrat. */
    private fun cover(bars: Boolean) = Bitmap.createBitmap(600, 600, Bitmap.Config.ARGB_8888).also { b ->
        val c = Canvas(b); val p = android.graphics.Paint(1); c.drawColor(0xFF000000.toInt())
        if (bars) c.clipRect(0, 131, 600, 469)
        p.shader = android.graphics.LinearGradient(0f, 100f, 0f, 500f, 0xFF401060.toInt(), 0xFFFF7040.toInt(), android.graphics.Shader.TileMode.CLAMP); c.drawPaint(p); p.shader = null
        p.color = 0xFFFFE070.toInt(); c.drawCircle(300f, 290f, 110f, p); p.color = 0xFF20C0FF.toInt(); c.drawRect(0f, 420f, 600f, 440f, p) }
    private fun play(t: Track, b: Bitmap?, on: Boolean, pos: Long) { MediaHub.updateTrack(ctx, Track(), null); MediaHub.updateTrack(ctx, t, b); MediaHub.updateState(on, pos, android.os.SystemClock.elapsedRealtime(), 1f) }
    @Test fun player() {
        play(Track("Nachtfahrt", "Beispiel-Band", "Küstenstraße", 255_000), cover(false), true, 107_000)
        both("player") { PlayerPage(ctx) { }.apply { refresh() } }
        play(Track("Ein sehr langer Titel einer Podcast-Folge, der über mehrere Zeilen geht und dann noch weiter und weiter läuft, bis er abgeschnitten wird", "Sendung mit langem Namen und noch mehr Text", "", 10_814_000), cover(true), false, 5_087_000)
        shot("player_lang", PlayerPage(ctx) { }.apply { refresh() })
        MediaHub.updateTrack(ctx, Track(), null); MediaHub.art = null; MediaHub.updateState(false, 0, 0, 1f)
        shot("player_leer", PlayerPage(ctx) { }.apply { refresh() })
    }
    @Test fun schonerMusik() {
        fun s(name: String, v: Int?, m: SaverMusic?) = shot(name, SaverView(ctx) { }.apply { now = { java.util.Date(126, 11, 29, 21, 47) }; temp = { 27 }; phone = { PhoneState("S22 Ultra von Hagen", 78, 34, false, 0) }; speed = { v }; music = { m } })
        val m = SaverMusic("Nachtfahrt", "Beispiel-Band", cover(false), 0.42f)
        both("schoner_musik") { SaverView(ctx) { }.apply { now = { java.util.Date(126, 11, 29, 21, 47) }; temp = { 27 }; phone = { PhoneState("S22 Ultra von Hagen", 78, 34, false, 0) }; speed = { 107 }; gear = { 4 }; music = { m } } }
        s("schoner_musik_ohne_cover", 8, SaverMusic("Ein sehr langer Titel einer Podcast-Folge, der abgeschnitten werden muss", "", null, -1f))
        s("schoner_tempo", 0, null)
    }
    @Test fun balken() {
        val b = CoverArt.trim(cover(true)); org.junit.Assert.assertTrue("Höhe ${b.height}", b.height in 330..342)
        org.junit.Assert.assertEquals(600, CoverArt.trim(cover(false)).height)
        val dark = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF000000.toInt()) }
        org.junit.Assert.assertEquals(200, CoverArt.trim(dark).height)
    }
    @Test fun telemetrie() = both("telemetrie") { tabs(1, TelemetryPage(ctx).apply { refresh() }) }
    /** Verlauf der Beispielfahrt: 9 s in Schritten von 100 ms. */
    private fun motor() = MotorPage(ctx).apply { repeat(90) { sample(); org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(100)) }; onFrame() }
    @Test fun motorseite() = both("motor") { tabs(3, motor()) }
    @Test fun motorGanz() { Theme.blue = true; act("motor_ganz", MotorActivity::class.java); Obd.fast = false; Theme.blue = false }
    /** Mit Adapter: echte Werte weiß, fehlende als Strich, keine Beispiele. */
    @Test fun obdSeiten() {
        try {
            Obd.link(Obd.ADAPTER); Obd.put("bat", 12.6f)
            org.junit.Assert.assertTrue(Obd.get("rpm").isNaN()); shot("obd_ohne_auto", tabs(1, TelemetryPage(ctx).apply { refresh() }))
            Obd.link(Obd.ECU)
            val s = ObdSession(Elm(SimWire()), Obd); s.adapter(); s.ecu(); s.codes()
            repeat(60) { s.step(); org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(700)) }
            org.junit.Assert.assertEquals(0.5f, Obd.get("boost"), 0.001f); org.junit.Assert.assertTrue(Obd.get("zyl1").isNaN()); org.junit.Assert.assertTrue(Obd.get("cons").isNaN())
            both("obd_telemetrie") { tabs(1, TelemetryPage(ctx).apply { refresh() }) }
            shot("obd_tacho", tabs(0, TachoPage(ctx).apply { value("speed", 0f); refreshObd() }))
            for (k in listOf("cool", "zyl3")) shot("obd_detail_$k", DetailPage(ctx, Gauges.of(k)).apply { span = 300; refresh() })
            for (t in listOf(0, 1, 2, 3)) act("obd_codes_$t", FaultActivity::class.java, android.content.Intent()) { a -> a.window.decorView.let { v -> click(v, listOf("Gespeichert (2)", "Vorläufig (0)", "Momentaufnahme", "Motorstatus")[t]) } }
            val a = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).get()
            val host = object : SplitHost { override fun splitTab(i: Int) {}; override fun splitGrow() {}; override fun splitApps() {}; override fun splitZiel(nr: Int) {}; override fun splitDetail(key: String) {} }
            for (tab in 1..2) shot("obd_split_$tab", android.widget.FrameLayout(ctx).apply { addView(SplitPanel(a, host, 2, tab).apply { preview() }, android.widget.FrameLayout.LayoutParams(SplitPanel.WIDTHS[2], -1)) })
            // Tempo kommt vom Auto; Batterie: 12,6 V sind nur bei laufendem Motor auffällig
            Obd.put("kmh", 43f); Obd.put("gear", 3f); Obd.put("rpm", 1500f); org.junit.Assert.assertEquals(43f, GpsFeed(ctx, record = false) { }.speed, 0f); org.junit.Assert.assertEquals(3, Obd.gearNow())
            val bat = Gauges.of("bat").dial(0f, 0f, 50f, 0.1f, 0.7f, 0.1f)
            org.junit.Assert.assertEquals(Dc.YELLOW, Gauges.colorOf("bat", bat, 12.6f)); org.junit.Assert.assertEquals(Dc.GREEN, Gauges.colorOf("bat", bat, 13.5f))
            repeat(40) { Obd.put("rpm", 1500f); Obd.put("ac", if (it % 5 < 3) 1f else 0f); org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(3)) }
            Obd.put("kmh", 43f); Obd.put("gear", 3f); Obd.put("rpm", 1500f)
            org.junit.Assert.assertEquals(1f, Obd.get("acOn"), 0f); org.junit.Assert.assertEquals(60f, Obd.get("ac"), 2f); org.junit.Assert.assertEquals(0.37f, Obd.get("acL"), 0.02f)
            shot("obd_detail_ac", DetailPage(ctx, Gauges.of("ac")).apply { span = 300; refresh() })
            shot("obd_tacho_fahrt", tabs(0, TachoPage(ctx).apply { value("speed", 43f); refreshObd() }))
            for (z in 0..2) shot("obd_split_tacho_$z", android.widget.FrameLayout(ctx).apply { addView(SplitPanel(a, host, z, 1).apply { preview() }, android.widget.FrameLayout.LayoutParams(SplitPanel.WIDTHS[z], -1)) })
            Obd.put("map", 193f); Obd.put("pedal", 62f); Obd.put("atf", 71f); shot("obd_motor", tabs(3, MotorPage(ctx).apply { onFrame() })); shot("obd_telemetrie_fahrt", tabs(1, TelemetryPage(ctx).apply { refresh() }))
            Obd.put("rpm", 0f); org.junit.Assert.assertEquals(Dc.GREEN, Gauges.colorOf("bat", bat, 12.6f)); org.junit.Assert.assertNull(Obd.gearNow())
            org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(5)); org.junit.Assert.assertNull(Obd.speed()); org.junit.Assert.assertEquals(0f, GpsFeed(ctx, record = false) { }.speed, 0f)
            // Mit bekannter Einspritzmenge rechnet der Verbrauch
            Obd.put("inj", 30f); Obd.put("kmh", 90f); Obd.put("rpm", 2500f); org.junit.Assert.assertEquals(10f, Obd.get("cons"), 0.01f)
            org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(30)); org.junit.Assert.assertTrue(Obd.get("rpm").isNaN())
        } finally { Obd.link(Obd.OFF) }
        org.junit.Assert.assertFalse(Obd.get("rpm").isNaN())
    }
    @Test fun warnbalken() = shot("warnbalken", android.widget.FrameLayout(ctx).apply {
        addView(TachoPage(ctx).apply { refreshObd() }, -1, -1)
        for ((i, w) in listOf(Warning("cool", true, "Motor zu heiß", "Anhalten und abkühlen lassen. Kühlerdeckel nicht öffnen.", "107 °C"), Warning("rail", false, "Raildruck zu niedrig", "Dieselfilter und Einspritzung prüfen lassen.", "240 bar unter Soll")).withIndex())
            addView(WarnView(ctx, w) { }, android.widget.FrameLayout.LayoutParams(-1, WarnView.H.toInt()).apply { topMargin = i * 130 }) })
    /** Umschalten läuft reihum, die alte Einstellung „Blau“ gilt weiter, und Schwarz-Weiß hat keine bunten Flächen. */
    @Test fun schwarzWeiss() {
        val p = ctx.getSharedPreferences("start", 0); p.edit().clear().putBoolean("theme_blue", true).commit(); Theme.load(ctx); org.junit.Assert.assertEquals(1, Theme.look)
        Theme.set(ctx, 2); Theme.look = 0; Theme.load(ctx); org.junit.Assert.assertTrue(Theme.mono)
        for (c in listOf(0xFFFF3A24.toInt(), 0x8C140505.toInt(), 0xFF3A1512.toInt())) { val g = tc(c); org.junit.Assert.assertEquals(c ushr 24, g ushr 24); org.junit.Assert.assertEquals(g and 255, g shr 8 and 255); org.junit.Assert.assertEquals(g and 255, g shr 16 and 255) }
        for (k in listOf("ac", "cool", "rpm", "zyl3")) shot("detail_${k}_sw", DetailPage(ctx, Gauges.of(k)).apply { refresh() })
        act("adapter_sw", ObdActivity::class.java); act("codes_sw", FaultActivity::class.java)
        shot("start_sw", android.widget.FrameLayout(ctx).apply { background = GrillBg(ctx, 0.735f, true) })
        for (i in 0..2) { Theme.look = i; runCatching { act("startseite" + listOf("_rot", "_blau", "_sw")[i], MainActivity::class.java) }.onFailure { println("Startseite nicht gezeichnet: $it") } }
        p.edit().clear().commit(); Theme.look = 0
    }
    @Test fun obdVerbindung() = act("obd_adapter", ObdActivity::class.java)
    @Test fun details() { for (k in listOf("cons", "cool", "zyl3", "cost", "slope")) shot("detail_$k", DetailPage(ctx, Gauges.of(k)).apply { value("slope", 9f); refresh() }) }
    /** Splitscreen: jede Auswahl in allen drei Größen, links graue Fläche statt Navi. */
    @Test fun split() {
        val a = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).get()
        val host = object : SplitHost { override fun splitTab(i: Int) {}; override fun splitGrow() {}; override fun splitApps() {}; override fun splitZiel(nr: Int) {}; override fun splitDetail(key: String) {} }
        MediaHub.updateTrack(ctx, Track("Ein ziemlich langer Beispieltitel zum Prüfen", "Interpret mit langem Namen", "Album", 227_000), null)
        for (tab in 0..4) for (size in 0..2) for (look in 0..2) {
            if (look > 0 && size != 1) continue
            Theme.look = look
            val p = SplitPanel(a, host, size, tab).apply { preview() }
            shot("split_${tab}_${size}" + listOf("", "_blau", "_sw")[look], android.widget.FrameLayout(ctx).apply {
                setBackgroundColor(0xFF333333.toInt())
                addView(p, android.widget.FrameLayout.LayoutParams(SplitPanel.WIDTHS[size], -1, android.view.Gravity.END).apply { rightMargin = 88 }) })
        }
        Theme.blue = false
    }
}
