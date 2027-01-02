package com.molloy.vigo

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View

/** Zeigt im Mirror kurz, wo der Finger erkannt wurde – so sieht man sofort, ob ein Link getroffen ist. Nimmt selbst keine Berührungen an. */
class TapRing(c: Context) : View(c) {
    private val d = resources.displayMetrics.density
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3 * d }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private var x0 = 0f; private var y0 = 0f; private var up = 0L; private var on = false

    init { isClickable = false; isFocusable = false }

    /** Ring beim Aufsetzen zeigen; sobald gewischt wird, verschwindet er. */
    fun follow(v: View, e: MotionEvent) {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { x0 = v.left + e.x - left; y0 = v.top + e.y - top; up = 0L; on = true; invalidate() }
            MotionEvent.ACTION_MOVE -> if (on && Math.hypot((v.left + e.x - left - x0).toDouble(), (v.top + e.y - top - y0).toDouble()) > 18 * d) { on = false; invalidate() }
            MotionEvent.ACTION_UP -> if (on) { up = SystemClock.uptimeMillis(); invalidate() }
            else -> if (on) { on = false; invalidate() }
        }
    }

    override fun onDraw(c: Canvas) {
        if (!on) return
        val f = if (up == 0L) 0f else (SystemClock.uptimeMillis() - up) / 350f
        if (f >= 1f) { on = false; return }
        line.color = Sport.RED; line.alpha = (230 * (1 - f)).toInt(); dot.color = -1; dot.alpha = (230 * (1 - f)).toInt()
        c.drawCircle(x0, y0, (18 + 8 * f) * d, line); c.drawCircle(x0, y0, 3 * d, dot)
        if (up != 0L) postInvalidateOnAnimation()
    }
}
