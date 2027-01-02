package com.molloy.vigo

import android.annotation.SuppressLint
import android.content.Context
import android.os.SystemClock
import kotlin.math.abs

/**
 * Verbrauchte Liter und Kilometer vom Motorsteuergerät: für diese Fahrt und seit dem letzten Tanken.
 * Wird laufend gesichert, denn das Radio beendet die App beim Ausschalten. Kein Ort wird gespeichert.
 */
@SuppressLint("StaticFieldLeak")
object Sprit {
    var trip = TripFuel(); private set
    var tank = TripFuel(); private set
    private var c: Context? = null; private var last = 0L; private var fill = 0L; private var saved = 0L
    private fun p(x: Context) = x.getSharedPreferences("sprit", Context.MODE_PRIVATE)
    @Synchronized fun load(x: Context) {
        if (c == null) {
            c = x.applicationContext; val q = p(c!!); fun f(k: String) = TripFuel(q.getFloat(k + "L", 0f).toDouble(), q.getFloat(k + "Km", 0f).toDouble())
            trip = f("fahrt"); tank = f("tank"); last = q.getLong("ende", 0); fill = q.getLong("fill", 0)
        }
        check()
    }
    /** Eine neue Tankung setzt den Zähler seit dem Tanken zurück; ein geänderter Eintrag behält seine Zeit und zählt nicht. */
    private fun check() { val t = Tankbuch.all(c ?: return).lastOrNull()?.t ?: 0L; if (t > fill) { if (fill > 0) tank = TripFuel(); fill = t; save() } }
    private fun save() {
        saved = SystemClock.elapsedRealtime()
        p(c ?: return).edit().putFloat("fahrtL", trip.liters.toFloat()).putFloat("fahrtKm", trip.km.toFloat()).putFloat("tankL", tank.liters.toFloat()).putFloat("tankKm", tank.km.toFloat()).putLong("ende", last).putLong("fill", fill).apply()
    }
    /** [t] = Laufzeit, [wall] = Uhrzeit. Nach 30 Minuten ohne laufenden Motor beginnt eine neue Fahrt, ein Tankstopp zählt zur alten. */
    @Synchronized fun add(t: Long, mm3: Float, rpm: Float, kmh: Float, wall: Long = System.currentTimeMillis()) {
        if (rpm > 300f) { if (last == 0L || abs(wall - last) > Peaks.PAUSE) trip = TripFuel(); last = wall }
        trip.add(t, mm3, rpm, kmh); tank.add(t, mm3, rpm, kmh)
        if (SystemClock.elapsedRealtime() - saved > 15_000) { check(); save() }
    }
    /** true = die gezählte Fahrt läuft noch (oder nur kurze Pause), false = es ist die letzte. */
    @Synchronized fun current(wall: Long = System.currentTimeMillis()) = last > 0 && abs(wall - last) <= Peaks.PAUSE
    /** Wie nach einem Neustart der App. */
    @Synchronized fun forget() { c = null; trip = TripFuel(); tank = TripFuel(); last = 0; fill = 0; saved = 0 }
}
