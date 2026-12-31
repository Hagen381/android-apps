package com.molloy.vigo

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import kotlin.math.abs

/** Einstellbare Warnungen je Manometer (Grenze, Ton, Bild). */
object Alarms {
    private fun p(c: Context) = c.applicationContext.getSharedPreferences("alarms", Context.MODE_PRIVATE)
    fun limit(c: Context, d: GaugeDef) = p(c).getFloat("l_${d.key}", d.alarm?.limit ?: 0f)
    fun change(c: Context, d: GaugeDef, dir: Int) {
        val a = d.alarm ?: return
        val v = Math.round((limit(c, d) + dir * a.step) / a.step) * a.step
        p(c).edit().putFloat("l_${d.key}", v.coerceIn(a.lo, a.hi)).apply()
    }
    fun sound(c: Context, d: GaugeDef) = p(c).getBoolean("s_${d.key}", d.key in GUARDED)
    /** Diese Werte überwacht [WarnGuard] dauernd, auch wenn ihre Seite zu ist. */
    val GUARDED = setOf("cool", "atf", "bat", "boost", "iat", "rpm", "zyl1", "zyl2", "zyl3", "zyl4")
    fun image(c: Context, d: GaugeDef) = p(c).getBoolean("i_${d.key}", d.key != "speed")
    fun toggleSound(c: Context, d: GaugeDef) { p(c).edit().putBoolean("s_${d.key}", !sound(c, d)).apply() }
    fun toggleImage(c: Context, d: GaugeDef) { p(c).edit().putBoolean("i_${d.key}", !image(c, d)).apply() }

    fun hit(a: AlarmDef, limit: Float, v: Float) = when { a.abs -> abs(v) > limit; a.below -> v < limit; else -> v > limit }
    fun active(c: Context, d: GaugeDef, v: Float) = d.alarm?.let { hit(it, limit(c, d), v) } ?: false

    // Ton nur beim Überschreiten, nicht dauernd; Beispielwerte piepen nie
    private val on = HashSet<String>()
    fun check(c: Context, d: GaugeDef, v: Float, real: Boolean) {
        val a = d.alarm ?: return
        val l = limit(c, d)
        if (hit(a, l, v)) { if (on.add(d.key) && real && d.key !in GUARDED && sound(c, d)) beep() }
        else if (!hit(a, if (a.below) l + a.step else l - a.step, v)) on.remove(d.key)
    }
    fun beep() = tone(ToneGenerator.TONE_PROP_BEEP2, 400)
    /** Dringend: länger und auffälliger als [beep]. */
    fun alarm() = tone(ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK, 2000)
    private fun tone(kind: Int, ms: Int) {
        try {
            val t = ToneGenerator(AudioManager.STREAM_MUSIC, 90)
            t.startTone(kind, ms)
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ t.release() }, ms + 300L)
        } catch (_: Exception) { }
    }
}
