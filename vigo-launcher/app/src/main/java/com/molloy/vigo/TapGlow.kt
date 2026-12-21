package com.molloy.vigo

import android.animation.ValueAnimator
import android.app.Activity
import android.app.Application
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup

/**
 * Optische Bestätigung für jeden Knopf (Wunsch Hagen 21.12.2026):
 * beim Antippen leuchtet der Knopf in seiner eigenen Form kurz auf und gibt leicht nach (~150 ms).
 * Wird einmal zentral für alle Seiten von Vigo Start eingehängt.
 */
object TapGlow {
    private var registered = false
    private val TAG = R.id.tap_glow

    fun register(app: Application) {
        if (registered) return
        registered = true
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(a: Activity) = install(a)
            override fun onActivityCreated(a: Activity, b: Bundle?) {}
            override fun onActivityStarted(a: Activity) {}
            override fun onActivityPaused(a: Activity) {}
            override fun onActivityStopped(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
    }

    private fun install(a: Activity) {
        val root = a.window?.decorView ?: return
        if (root.getTag(TAG) == true) return
        root.setTag(TAG, true)
        // Leisten und Listen bauen sich neu auf → nach jedem Layout neue Knöpfe ausstatten
        root.viewTreeObserver.addOnGlobalLayoutListener { scan(root) }
        scan(root)
    }

    private fun scan(v: View) {
        if (v.hasOnClickListeners() && v.getTag(TAG) == null) attach(v)
        if (v is ViewGroup) for (i in 0 until v.childCount) scan(v.getChildAt(i))
    }

    private fun brightness(f: Float): Paint {
        // f = 0 normal, 1 volles Aufleuchten: heller und etwas aufgehellt Richtung Weiß
        val s = 1f + 0.55f * f
        val o = 45f * f
        return Paint().apply { colorFilter = ColorMatrixColorFilter(ColorMatrix(floatArrayOf(
            s, 0f, 0f, 0f, o,
            0f, s, 0f, 0f, o,
            0f, 0f, s, 0f, o,
            0f, 0f, 0f, 1f, 0f))) }
    }

    private fun existingTouch(v: View): View.OnTouchListener? = try {
        val f = View::class.java.getDeclaredField("mListenerInfo").apply { isAccessible = true }
        val li = f.get(v) ?: return null
        li.javaClass.getDeclaredField("mOnTouchListener").apply { isAccessible = true }.get(li) as? View.OnTouchListener
    } catch (_: Throwable) { null }

    private fun attach(v: View) {
        v.setTag(TAG, false)
        var anim: ValueAnimator? = null
        var downAt = 0L
        val orig = v.layerType // z. B. Software-Ebene für Leuchteffekte erhalten
        val glowType = if (orig == View.LAYER_TYPE_SOFTWARE) View.LAYER_TYPE_SOFTWARE else View.LAYER_TYPE_HARDWARE
        fun set(f: Float) {
            if (f <= 0.001f) { v.setLayerType(orig, null) }
            else { if (v.layerType != glowType) v.setLayerType(glowType, brightness(f)) else v.setLayerPaint(brightness(f)) }
            val sc = 1f - 0.04f * f
            v.scaleX = sc; v.scaleY = sc
        }
        fun release() {
            anim?.cancel()
            val wait = (120L - (System.currentTimeMillis() - downAt)).coerceAtLeast(0L)
            anim = ValueAnimator.ofFloat(1f, 0f).apply {
                startDelay = wait; duration = 180
                addUpdateListener { set(it.animatedValue as Float) }
                start()
            }
        }
        val old = existingTouch(v)
        v.setOnTouchListener { vv, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { anim?.cancel(); downAt = System.currentTimeMillis(); set(1f) }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> release()
            }
            old?.onTouch(vv, e) ?: false // eigenen Listener des Knopfs beibehalten, Klick normal weiterreichen
        }
    }
}
