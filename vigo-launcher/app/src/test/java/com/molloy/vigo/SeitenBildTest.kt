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
    private fun both(name: String, f: () -> View) { for (blue in listOf(false, true)) { Theme.blue = blue; shot(name + if (blue) "_blau" else "_rot", f()) }; Theme.blue = false }

    /** Seite mit Umschalter an seiner echten Stelle. */
    private fun tabs(sel: Int, p: View) = android.widget.FrameLayout(ctx).apply {
        addView(p, -1, -1); addView(ctx.vehicleTabs(sel) { }, android.widget.FrameLayout.LayoutParams(276, 46).apply { leftMargin = 100; topMargin = 12 }) }
    @Test fun kacheln() = both("kacheln") { android.widget.FrameLayout(ctx).apply {
        setBackgroundColor(0xFF000000.toInt())
        addView(ctx.tileRow(listOf(R.drawable.ic_speed to "Fahrzeug", R.drawable.ic_nav to "Navigation", R.drawable.ic_music to "Musik", R.drawable.ic_cast to "Mirror", R.drawable.ic_light to "Glow").map { (r, t) -> r to (t to { }) }),
            android.widget.FrameLayout.LayoutParams(1228, 118).apply { leftMargin = 26; topMargin = 578 }) } }

    @Test fun tacho() = both("tacho") { tabs(0, TachoPage(ctx).apply {
        value("speed", 92f); value("slope", 12f); slope = "+12 %"; alt = "86 m"; trip = 47_200.0; heading = 48f; refreshObd()
        nav(null, "350 m", "Rechts abbiegen auf Teststraße Nord", "21:07", "38 min · 31 km") }) }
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
        both("schoner_musik") { SaverView(ctx) { }.apply { now = { java.util.Date(126, 11, 29, 21, 47) }; temp = { 27 }; phone = { PhoneState("S22 Ultra von Hagen", 78, 34, false, 0) }; speed = { 107 }; music = { m } } }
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
    @Test fun details() { for (k in listOf("cons", "cool", "zyl3", "cost", "slope")) shot("detail_$k", DetailPage(ctx, Gauges.of(k)).apply { value("slope", 9f); refresh() }) }
    /** Splitscreen: jede Auswahl in allen drei Größen, links graue Fläche statt Navi. */
    @Test fun split() {
        val a = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).get()
        val host = object : SplitHost { override fun splitTab(i: Int) {}; override fun splitGrow() {}; override fun splitApps() {}; override fun splitZiel(nr: Int) {}; override fun splitDetail(key: String) {} }
        MediaHub.updateTrack(ctx, Track("Ein ziemlich langer Beispieltitel zum Prüfen", "Interpret mit langem Namen", "Album", 227_000), null)
        for (tab in 0..4) for (size in 0..2) for (blue in listOf(false, true)) {
            if (blue && size != 1) continue
            Theme.blue = blue
            val p = SplitPanel(a, host, size, tab).apply { preview() }
            shot("split_${tab}_${size}" + if (blue) "_blau" else "", android.widget.FrameLayout(ctx).apply {
                setBackgroundColor(0xFF333333.toInt())
                addView(p, android.widget.FrameLayout.LayoutParams(SplitPanel.WIDTHS[size], -1, android.view.Gravity.END).apply { rightMargin = 88 }) })
        }
        Theme.blue = false
    }
}
