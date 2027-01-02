package com.molloy.temp

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import kotlin.math.roundToInt

/**
 * Zeichnet die Temperatur als Widget-Bild: schwarze Kachel, große Ziffern im
 * Sieben-Segment-/Racing-Look (leicht kursiv), Farbe nach der angezeigten Zahl.
 */
object SevenSeg {

    // Welche Segmente (a,b,c,d,e,f,g) je Ziffer leuchten
    private val SEGMENTS = mapOf(
        '0' to "abcdef", '1' to "bc", '2' to "abged", '3' to "abgcd",
        '4' to "fgbc", '5' to "afgcd", '6' to "afgecd", '7' to "abc",
        '8' to "abcdefg", '9' to "abcdfg", '-' to "g",
        'C' to "afed"
    )

    /** Farbe nach der angezeigten (gerundeten) Gradzahl. */
    fun colorFor(displayed: Int): Int = when {
        displayed <= 38 -> Color.rgb(0x29, 0x79, 0xFF) // blau
        displayed <= 40 -> Color.rgb(0x00, 0xE6, 0x76) // grün
        displayed <= 42 -> Color.rgb(0xFF, 0xEA, 0x00) // gelb
        displayed <= 44 -> Color.rgb(0xFF, 0x91, 0x00) // orange
        else -> Color.rgb(0xFF, 0x17, 0x44)            // rot (ab 45)
    }

    /**
     * @param tenths Temperatur in Zehntel-Grad, oder null wenn unbekannt.
     */
    fun render(tenths: Int?): Bitmap {
        val w = 560
        val h = 320
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)

        val displayed = tenths?.let { (it / 10.0).roundToInt() }
        val color = if (displayed != null) colorFor(displayed) else Color.rgb(0x60, 0x60, 0x60)

        // schwarze Kachel mit dezentem Rand in der aktuellen Farbe
        val inset = 10f
        val radius = 46f
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = Color.BLACK }
        c.drawRoundRect(RectF(inset, inset, w - inset, h - inset), radius, radius, bg)
        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 4f; this.color = color; alpha = 70
        }
        c.drawRoundRect(RectF(inset, inset, w - inset, h - inset), radius, radius, border)

        val number = displayed?.toString() ?: "--"

        // Maße der großen Ziffern
        val cellH = 168f
        val th = cellH * 0.15f
        val cellW = cellH * 0.60f
        val gap = cellW * 0.32f
        // Platz rechts für „°C“
        val degW = cellH * 0.34f
        val totalW = number.length * cellW + (number.length - 1) * gap + degW + gap
        val startX = (w - totalW) / 2f + degW * 0.1f
        val top = (h - cellH) / 2f

        // leichter Racing-Schräglauf
        c.save()
        c.skew(-0.10f, 0f)
        c.translate(cellH * 0.09f, 0f)

        val seg = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
        var x = startX
        for (ch in number) {
            drawDigit(c, x, top, cellW, cellH, th, seg, ch)
            x += cellW + gap
        }

        // Gradzeichen (Ring) + kleines C
        val ringR = th * 0.75f
        val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = th * 0.7f; this.color = color
        }
        c.drawCircle(x + ringR, top + ringR * 1.4f, ringR, ring)
        val cH = cellH * 0.5f
        val cTh = th * 0.8f
        drawDigit(c, x + ringR * 0.4f, top + cellH - cH, cellW * 0.7f, cH, cTh, seg, 'C')

        c.restore()
        return bmp
    }

    /** Ein Zeichen als Sieben-Segment-Anzeige (nur leuchtende Segmente). */
    private fun drawDigit(c: Canvas, left: Float, top: Float, w: Float, h: Float, th: Float, p: Paint, ch: Char) {
        val on = SEGMENTS[ch] ?: return
        val r = th * 0.32f
        val midY = top + h / 2f
        fun bar(x0: Float, y0: Float, x1: Float, y1: Float) =
            c.drawRoundRect(RectF(x0, y0, x1, y1), r, r, p)

        val g = th * 0.22f // kleiner Abstand zwischen Segmenten
        if ('a' in on) bar(left + th + g, top, left + w - th - g, top + th)
        if ('g' in on) bar(left + th + g, midY - th / 2, left + w - th - g, midY + th / 2)
        if ('d' in on) bar(left + th + g, top + h - th, left + w - th - g, top + h)
        if ('f' in on) bar(left, top + th + g, left + th, midY - g)
        if ('b' in on) bar(left + w - th, top + th + g, left + w, midY - g)
        if ('e' in on) bar(left, midY + g, left + th, top + h - th - g)
        if ('c' in on) bar(left + w - th, midY + g, left + w, top + h - th - g)
    }
}
