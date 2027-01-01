package com.molloy.vigo

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowSystemClock
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.math.*

/** Spielt eine erfundene Fahrt über die echten Seiten ab und schreibt jedes Bild weg. Nur im Zweig vigo-video. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [27], application = android.app.Application::class, qualifiers = "w1280dp-h720dp-land-mdpi")
class VideoTest {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private val all = listOf(TachoActivity::class.java, TelemetryActivity::class.java, TankActivity::class.java, MotorActivity::class.java)

    /** Einfaches Fahrmodell: Gas und Bremse geben Tempo, Gang, Drehzahl und Ladedruck vor. */
    private class Drive {
        var t = 0.0; var ms = 0.0; var gear = 1; var gas = 0.0; var boost = 0.0; var rpm = 750.0; var m = 12_400.0
        val kmh get() = ms * 3.6
        private val ratio = doubleArrayOf(2.804, 1.531, 1.0, 0.705); private val pull = doubleArrayOf(3.2, 2.4, 1.6, 1.15); private var shiftAt = -9.0
        fun step(dt: Double) {
            val x = t % 42.0
            val want = when { x < 2 -> 0.0; x < 4 -> 0.45; x < 17 -> 0.66; x < 22 -> 0.27 + 0.04 * sin(x * 2); x < 26 -> 1.0; else -> 0.0 }
            val brake = if (x in 28.0..40.5) 2.4 else 0.0
            gas += (want - gas) * min(1.0, dt * 4)
            val v = kmh
            val g = when { gas > 0.85 && v > 52 && v < 125 -> 3; v > (if (gear >= 4) 66 else 80) -> 4; v > (if (gear >= 3) 42 else 52) -> 3; v > (if (gear >= 2) 18 else 27) -> 2; else -> 1 }
            if (g != gear && t - shiftAt > 0.8) { gear = if (g > gear) gear + 1 else gear - 1; shiftAt = t }
            val drag = if (ms > 0.1) 0.12 + 0.00032 * ms * ms else 0.0
            ms = max(0.0, ms + (gas * pull[gear - 1] - drag - brake) * dt); m += ms * dt
            val target = max(v * 25.9 * ratio[gear - 1] * (1.03 + 0.10 * gas), 740 + gas * 1300)
            rpm += (target - rpm) * min(1.0, dt * 6)
            val bt = (gas * 1.25 * ((rpm - 900) / 1300).coerceIn(0.0, 1.0)).coerceAtMost(1.12)
            boost += (bt - boost) * min(1.0, dt * (if (bt > boost) 1.6 else 3.5)); t += dt
        }
        val inj get() = if (gas < 0.02 && rpm > 1100) 0.0 else 6.5 + gas * 42
        val rail get() = 385 + gas * 720 + (rpm - 750) * 0.12
    }
    private val d = Drive(); private var fastAt = -1.0; private var slowAt = -1.0
    private fun feed() {
        // Abstand der Messwerte wie geschätzt am Auto, nicht schneller
        if (d.t - fastAt >= 0.4) { fastAt = d.t
            Obd.put("kmh", d.kmh.roundToInt().toFloat()); Obd.put("inj", d.inj.toFloat()); Obd.put("gear", d.gear.toFloat())
            Obd.put("map", (101 + d.boost * 100).toFloat()); Obd.put("pedal", (16 + d.gas * 54.5).toFloat()); Obd.put("load", (18 + d.gas * 74).toFloat()); Obd.put("rpm", d.rpm.toFloat()) }
        if (d.t - slowAt >= 1.2) { slowAt = d.t; val s = sin(d.t / 9)
            Obd.put("baro", 101f); Obd.put("cool", (87.4 + 1.2 * s).toFloat()); Obd.put("atf", (69 + s).toFloat()); Obd.put("iat", (46 - d.kmh / 30).toFloat()); Obd.put("fuelT", 44f); Obd.put("bat", (13.7 + 0.08 * s).toFloat())
            Obd.put("rail", d.rail.toFloat()); Obd.put("railSoll", (d.rail + 15).toFloat()); Obd.put("maf", (d.rpm * 0.0165 * (1 + d.boost)).toFloat()); Obd.put("vnt", (74 - 42 * d.gas).toFloat()); Obd.put("alt", (46 + 5 * s).toFloat()); Obd.put("run", 900f)
            Obd.put("zyl1", 0.5f); Obd.put("zyl2", -0.6f); Obd.put("zyl3", 0.2f); Obd.put("zyl4", -0.1f) }
    }
    private fun prepare() {
        Theme.blue = true; val c = ctx; for (n in listOf("km", "tankbuch")) c.getSharedPreferences(n, 0).edit().clear().commit(); Tankbuch.forget(); Km.reload()
        val day = 86_400_000L; var odo = 184_300; val t0 = System.currentTimeMillis() - 2 * day
        for ((i, x) in listOf(0 to 60f, 540 to 51.2f, 498 to 44.1f, 610 to 57.9f, 455 to 40.5f, 512 to 48.1f).withIndex()) { odo += x.first; Tankbuch.save(c, Fill(t0 - (5 - i) * 11 * day, x.second, 41.01f, x.second * 41.01f, odo, true)) }
        Km.set(c, odo + 128, System.currentTimeMillis())
        Obd.link(Obd.ECU); Obd.codes(emptyList(), emptyList(), false, "", emptyMap())
        // Vorlauf von rund vier Minuten, damit Durchschnitt und Verläufe etwas zeigen
        while (d.t < 42.0 * 6) { repeat(8) { d.step(0.05) }; feed(); ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(400)) }
    }
    private fun open(i: Int): View = (Robolectric.buildActivity(all[i]).setup().get() as Activity).findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
    private fun views(v: View, f: (View) -> Unit) { f(v); if (v is ViewGroup) for (i in 0 until v.childCount) views(v.getChildAt(i), f) }
    private fun dress(v: View) {
        views(v) { if (it is TachoPage) { it.value("speed", d.kmh.roundToInt().toFloat()); it.temp = { 29 }; it.trip = d.m; it.alt = "${(24 + 6 * sin(d.t / 20)).roundToInt()} m"; val s = 3 * sin(d.t / 11); it.slope = "%+d %%".format(s.roundToInt()).replace("+0", "0"); it.value("slope", s.toFloat()); it.heading = (80 + 30 * sin(d.t / 15)).toFloat()
                it.nav(null, "${((900 - (d.t % 42) * 18) / 10).roundToInt() * 10} m", "Rechts abbiegen", "18:42", "12 min · 9 km") }
            if (it is TextView && it.text.contains("GPS")) { it.text = "GPS ● Handy"; it.setTextColor(Dc.WHITE) } }
        v.measure(View.MeasureSpec.makeMeasureSpec(1280, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY)); v.layout(0, 0, 1280, 720)
        views(v) { if (it is TextView) it.onPreDraw() }
    }
    private val bmp = Bitmap.createBitmap(1280, 760, Bitmap.Config.ARGB_8888); private val cv = Canvas(bmp); private val p = Paint(Paint.ANTI_ALIAS_FLAG); private var n = 0
    private fun frame(paint: (Canvas) -> Unit) {
        cv.drawColor(0xFF000000.toInt()); cv.save(); cv.clipRect(0, 0, 1280, 720); paint(cv); cv.restore()
        p.style = Paint.Style.FILL; p.textSize = 22f; p.textAlign = Paint.Align.CENTER; p.color = 0xFFFFD24A.toInt(); cv.drawText("Simulation – erfundene Fahrt, keine Messwerte vom Auto", 640f, 748f, p)
        val dir = File("build/video"); dir.mkdirs(); File(dir, "%05d.jpg".format(n++)).outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 93, it) }
    }
    private var ms = 0.0
    /** Ein Bild weiter: 1/30 s. */
    private fun tick() { d.step(1 / 30.0); feed(); ms += 1000 / 30.0; val w = ms.toLong(); ms -= w; ShadowLooper.idleMainLooper(w, TimeUnit.MILLISECONDS) }

    @Test fun fahrt() { try {
        prepare(); val vs = all.indices.map { open(it) }; var cur = 0
        fun still(sec: Double) = repeat((sec * 30).toInt()) { tick(); dress(vs[cur]); frame { vs[cur].draw(it) } }
        fun finger(c: Canvas, x: Float) { p.style = Paint.Style.FILL; p.color = 0x70FFFFFF; c.drawCircle(x, 560f, 34f, p); p.style = Paint.Style.STROKE; p.strokeWidth = 4f; p.color = 0xE0FFFFFF.toInt(); c.drawCircle(x, 560f, 34f, p); p.style = Paint.Style.FILL }
        fun swipe(dir: Int) {
            val to = (cur + dir + 4) % 4
            for (k in 0..7) { tick(); dress(vs[cur]); frame { vs[cur].draw(it); finger(it, 640f + dir * (230f - 40f * k)) } }
            for (k in 1..6) { tick(); dress(vs[cur]); dress(vs[to]); val f = k / 6f; val x = -dir * 1280f * (1 - (1 - f) * (1 - f))
                frame { c -> c.save(); c.translate(x, 0f); vs[cur].draw(c); c.restore(); c.save(); c.translate(x + dir * 1280f, 0f); vs[to].draw(c); c.restore() } }
            cur = to
        }
        // Tacho: Anfahren · Motor: Überholen · Tank kurz · Telemetrie: Bremsen und wieder Anfahren · Tacho
        still(12.0); swipe(-1); still(14.5); swipe(-1); still(3.0); swipe(-1); still(20.0); swipe(-1); still(3.0); swipe(1); still(3.0)
    } finally { Obd.link(Obd.OFF); Theme.blue = false } }
}
