package com.molloy.vigo

import android.app.Activity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Wischen zwischen Tacho, Telemetrie, Tank, Motor und Spitzen. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [27], application = android.app.Application::class, qualifiers = "w1280dp-h720dp-land-mdpi")
class WischenTest {
    private val all = listOf(TachoActivity::class.java, TelemetryActivity::class.java, TankActivity::class.java, MotorActivity::class.java, PeakActivity::class.java)
    private fun root(a: Activity): View = a.findViewById<ViewGroup>(android.R.id.content).getChildAt(0).also {
        it.measure(View.MeasureSpec.makeMeasureSpec(1280, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY)); it.layout(0, 0, 1280, 720) }
    private fun drag(v: View, x0: Float, y0: Float, x1: Float, y1: Float) {
        fun ev(a: Int, x: Float, y: Float) { val e = MotionEvent.obtain(0, 0, a, x, y, 0); v.dispatchTouchEvent(e); e.recycle() }
        ev(MotionEvent.ACTION_DOWN, x0, y0); for (i in 1..10) ev(MotionEvent.ACTION_MOVE, x0 + (x1 - x0) * i / 10, y0 + (y1 - y0) * i / 10); ev(MotionEvent.ACTION_UP, x1, y1)
    }
    private fun idle() = org.robolectric.shadows.ShadowLooper.idleMainLooper(1, java.util.concurrent.TimeUnit.SECONDS)
    private fun next(a: Activity) = shadowOf(a).nextStartedActivity?.component?.className

    @Test fun reihum() {
        for (i in 0..4) for (d in listOf(1, -1)) {
            val a = Robolectric.buildActivity(all[i]).setup().get(); val v = root(a)
            // quer über die Felder: es darf nur die Nachbarseite aufgehen, kein Detail
            drag(v, 640f - d * -250f, 400f, 640f - d * 250f, 430f); idle()
            val to = (i + d + 5) % 5
            assertEquals("$i $d", if (to == 0) null else all[to].name, next(a)); assertNull(next(a)); assertEquals("$i $d", i != 0, a.isFinishing); a.finish()
        }
    }
    @Test fun keinWischen() {
        for (k in all) { val a = Robolectric.buildActivity(k).setup().get(); val v = root(a)
            // kurz gewackelt neben den Feldern, senkrecht, schräg
            drag(v, 640f, 400f, 640f, 700f); drag(v, 500f, 200f, 700f, 600f); idle()
            assertNull(k.name, next(a)); assertFalse(a.isFinishing); a.finish() }
    }
    @Test fun tippenGehtWeiter() {
        val a = Robolectric.buildActivity(TelemetryActivity::class.java).setup().get(); val v = root(a)
        drag(v, 900f, 35f, 912f, 37f); idle(); assertEquals(ObdActivity::class.java.name, next(a)); a.finish()
    }
}
