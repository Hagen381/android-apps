package com.molloy.vigo

import android.annotation.SuppressLint
import android.content.Context
import android.os.SystemClock

/** Laufzeit der Klimaanlage. Der Kompressor taktet: Sie gilt als an, wenn er in der letzten Minute lief. */
class AcMeter(var ms: Long = 0) {
    private var last = 0L; private var seen = 0L
    /** [comp] = Kompressor läuft gerade, [run] = Motor läuft; [t] in Millisekunden. */
    fun add(t: Long, comp: Boolean, run: Boolean) {
        val d = t - last; last = t
        if (!run) { seen = 0; return }
        if (comp) seen = t
        if (seen > 0 && t - seen < 60_000 && d in 1..30_000) ms += d
    }
}

/**
 * Stärke der Klimaanlage: Anteil der letzten zwei Minuten, in dem der Kompressor lief. Er kennt nur an oder aus,
 * geregelt wird über die Dauer. Gebläse, Kältemitteldruck und Leistung gibt das Motorsteuergerät nicht aus.
 */
class AcLevel {
    private val q = ArrayDeque<Pair<Long, Boolean>>()
    fun add(t: Long, comp: Boolean, run: Boolean) { if (!run) { q.clear(); return }; q.addLast(t to comp); while (t - q.first().first > 120_000) q.removeFirst() }
    /** 1 = eingeschaltet (Kompressor lief in der letzten Minute), 0 = aus. */
    fun on(t: Long) = if (q.any { it.second && t - it.first < 60_000 }) 1f else 0f
    /** 0…100 %; NaN, solange zu wenige Messungen da sind. */
    fun pct(t: Long): Float = if (on(t) == 0f) 0f else if (q.size < 8) Float.NaN else 100f * q.count { it.second } / q.size
}

/** Zählt seit der letzten Tankung und beginnt bei jeder neuen von vorn. */
@SuppressLint("StaticFieldLeak")
object Klima {
    /** Mehrverbrauch in l/h, gemessen am 02.01.2027 im warmen Leerlauf: 1,03 mit und 0,67 ohne. Unterwegs kann es abweichen. */
    const val EXTRA = 0.36f
    /** Mehrverbrauch in l/h, solange der Kompressor wirklich zieht: 1,34 statt 0,72 im Leerlauf (02.01.2027, 218 Messungen). */
    const val COMP = 0.62f
    private var c: Context? = null; private var m = AcMeter(); private var fill = 0L; private var saved = 0L
    private fun p(x: Context) = x.getSharedPreferences("klima", Context.MODE_PRIVATE)
    @Synchronized fun load(x: Context) { if (c == null) { c = x.applicationContext; val q = p(c!!); m = AcMeter(q.getLong("ms", 0)); fill = q.getLong("fill", 0) }; check() }
    /** Wurde inzwischen getankt? Ein nachträglich geänderter Eintrag behält seine Zeit und zählt nicht als neu. */
    private fun check() { val t = Tankbuch.all(c!!).lastOrNull()?.t ?: 0L; if (t > fill) { if (fill > 0) m.ms = 0; fill = t; save() } }
    private fun save() { saved = SystemClock.elapsedRealtime(); p(c!!).edit().putLong("ms", m.ms).putLong("fill", fill).apply() }
    @Synchronized fun add(comp: Boolean, run: Boolean) {
        if (c == null) return
        val a = m.ms; val t = SystemClock.elapsedRealtime(); m.add(t, comp, run); if (m.ms != a && t - saved > 30_000) { check(); save() }
    }
    /** Zeile für die Tankseite. */
    @Synchronized fun text(x: Context, price: Float?): String {
        load(x); val h = m.ms / 3_600_000f
        return "Klima seit dem Tanken: " + if (m.ms < 60_000) "–" else if (h < 1f) "${m.ms / 60_000} min" + cost(h, price) else FillForm.de(h, 1) + " h" + cost(h, price)
    }
    private fun cost(h: Float, price: Float?) = if (price == null) "" else ", ca. ${Math.round(h * EXTRA * price)} THB"
    /** Wie nach einem Neustart der App. */
    @Synchronized fun forget() { c = null; m = AcMeter(); fill = 0; saved = 0 }
}
