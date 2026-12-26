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
        val b = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888); v.draw(Canvas(b))
        File("build/seiten").mkdirs(); File("build/seiten/$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun both(name: String, f: () -> View) { for (blue in listOf(false, true)) { Theme.blue = blue; shot(name + if (blue) "_blau" else "_rot", f()) }; Theme.blue = false }

    @Test fun tacho() = both("tacho") { TachoPage(ctx).apply {
        value("speed", 92f); value("slope", 12f); slope = "+12 %"; alt = "86 m"; trip = 47_200.0; heading = 48f; refreshObd()
        nav(null, "350 m", "Rechts abbiegen auf Teststraße Nord", "21:07", "38 min · 31 km") } }
    @Test fun schoner() = shot("schoner", SaverView(ctx) { }.apply { now = { java.util.Date(126, 11, 26, 21, 47) }; temp = { 27 } })
    @Test fun telemetrie() = both("telemetrie") { TelemetryPage(ctx).apply { refresh() } }
    @Test fun details() { for (k in listOf("cons", "cool", "zyl3", "cost", "slope")) shot("detail_$k", DetailPage(ctx, Gauges.of(k)).apply { value("slope", 9f); refresh() }) }
}
