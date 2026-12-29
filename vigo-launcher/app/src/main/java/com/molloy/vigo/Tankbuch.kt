package com.molloy.vigo

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.Executors

/** Eine Tankung; [t] ist Zeitpunkt und Kennung zugleich, [odo] der Kilometerstand vom Tacho des Autos. */
class Fill(val t: Long, val liters: Float, val price: Float, val total: Float, val odo: Int, val full: Boolean)

/** Von Volltankung zu Volltankung; Teiltankungen dazwischen sind mitgezählt. */
class Seg(val to: Fill, val km: Int, val liters: Float, val cost: Float) { val cons get() = liters / km * 100f }

class Month(val year: Int, val month: Int, val cost: Float, val liters: Float)

/** Alles, was sich aus dem Tankbuch ausrechnen lässt. Ohne Android, damit es testbar ist. */
class TankData(list: List<Fill>, val odo: Double?, val size: Int, val now: Long) {
    val fills = list.sortedBy { it.t }
    val last = fills.lastOrNull()
    val segs: List<Seg> = ArrayList<Seg>().apply {
        var start: Fill? = null; var l = 0f; var k = 0f
        for (f in fills) {
            val s = start
            if (s != null) { l += f.liters; k += f.total }
            if (f.full) { if (s != null && f.odo > s.odo) add(Seg(f, f.odo - s.odo, l, k)); start = f; l = 0f; k = 0f }
        }
    }
    val km = segs.sumOf { it.km }
    val avg: Float? = if (km > 0) segs.sumOf { it.liters.toDouble() }.toFloat() / km * 100f else null
    val perKm: Float? = if (km > 0) segs.sumOf { it.cost.toDouble() }.toFloat() / km else null
    val best = segs.minByOrNull { it.cons }
    val worst = segs.maxByOrNull { it.cons }
    val liters = fills.sumOf { it.liters.toDouble() }.toFloat()
    val cost = fills.sumOf { it.total.toDouble() }.toFloat()
    val avgPrice: Float? = if (liters > 0) cost / liters else null
    /** Seit der letzten Eintragung gefahren. */
    val since: Double? = if (last != null && odo != null) (odo - last.odo).coerceAtLeast(0.0) else null

    /** Geschätzter Tankinhalt in Litern: voll minus gefahrene km mal Durchschnitt, Teiltankungen dazu. */
    val left: Float? = run {
        val i = fills.indexOfLast { it.full }; val a = avg
        if (i < 0 || a == null || odo == null) return@run null
        var lv = size.toFloat(); var at = fills[i].odo.toDouble()
        for (f in fills.drop(i + 1)) { lv = (lv - ((f.odo - at) * a / 100).toFloat()).coerceAtLeast(0f); lv = (lv + f.liters).coerceAtMost(size.toFloat()); at = f.odo.toDouble() }
        (lv - ((odo - at).coerceAtLeast(0.0) * a / 100).toFloat()).coerceAtLeast(0f)
    }
    fun rangeAt(cons: Float?, rest: Float = 0f): Int? { val l = left; return if (l == null || cons == null || cons <= 0f) null else ((l - rest).coerceAtLeast(0f) / cons * 100f).toInt() }
    /** Bis zur Marke E, wie die Restreichweite im Auto. */
    val range get() = rangeAt(avg, Tankbuch.RESERVE)
    /** Stellung der Tankanzeige von 0 (E) bis 1 (F). */
    val gauge: Float? get() = left?.let { ((it - Tankbuch.RESERVE) / (size - Tankbuch.RESERVE)).coerceIn(0f, 1f) }
    /** Erst ab drei Tagen Tankbuch aussagekräftig. */
    val kmPerDay: Double? = run {
        val f = fills.firstOrNull(); if (f == null || odo == null) return@run null
        val d = (now - f.t) / 86_400_000.0
        if (d < 3 || odo - f.odo < 20) null else (odo - f.odo) / d
    }
    /** Die letzten [n] Monate, ältester zuerst; Monate ohne Tankung mit 0. */
    fun months(n: Int): List<Month> {
        val c = Calendar.getInstance().apply { timeInMillis = now; set(Calendar.DAY_OF_MONTH, 1); add(Calendar.MONTH, -(n - 1)) }
        return List(n) { month(c.get(Calendar.YEAR), c.get(Calendar.MONTH)).also { c.add(Calendar.MONTH, 1) } }
    }
    private fun month(y: Int, m: Int): Month {
        val q = fills.filter { f -> Calendar.getInstance().apply { timeInMillis = f.t }.let { it.get(Calendar.YEAR) == y && it.get(Calendar.MONTH) == m } }
        return Month(y, m, q.sumOf { it.total.toDouble() }.toFloat(), q.sumOf { it.liters.toDouble() }.toFloat())
    }
    fun yearCost(): Float { val y = Calendar.getInstance().apply { timeInMillis = now }.get(Calendar.YEAR)
        return fills.filter { f -> Calendar.getInstance().apply { timeInMillis = f.t }.get(Calendar.YEAR) == y }.sumOf { it.total.toDouble() }.toFloat() }
    /** Die letzte Füllung im Vergleich zu den Füllungen davor, in Prozent. */
    val trend: Float? = if (segs.size < 3) null else { val q = segs.dropLast(1); val m = q.sumOf { it.liters.toDouble() } / q.sumOf { it.km } * 100; ((segs.last().cons / m - 1) * 100).toFloat() }
}

/** Speicher der Tankungen; liegt nur auf dem Radio. */
object Tankbuch {
    /** Laut Toyota-Handbuch Hilux 08/2008 (OM0K034E); Testbericht zum Prerunner 3.0 Automatik nennt denselben Wert. */
    const val SIZE = 76
    /** So viel ist bei E noch im Tank: Hagen hat bei 23 km Restreichweite rund 62 l getankt, blieben 14 l, davon etwa 2 l bis E. */
    const val RESERVE = 12f
    private fun p(c: Context) = c.applicationContext.getSharedPreferences("tankbuch", Context.MODE_PRIVATE)
    private var cache: List<Fill>? = null

    @Synchronized fun all(c: Context): List<Fill> = cache ?: read(p(c).getString("fills", null)).also { cache = it }
    fun read(s: String?): List<Fill> = if (s == null) emptyList() else JSONArray(s).let { a -> List(a.length()) { i -> a.getJSONObject(i).let {
        Fill(it.getLong("t"), it.getDouble("l").toFloat(), it.getDouble("p").toFloat(), it.getDouble("s").toFloat(), it.getInt("km"), it.getBoolean("voll")) } } }
    fun write(l: List<Fill>): String = JSONArray().apply { for (f in l) put(JSONObject().put("t", f.t).put("l", f.liters.toDouble()).put("p", f.price.toDouble()).put("s", f.total.toDouble()).put("km", f.odo).put("voll", f.full)) }.toString()
    /** Sofort auf den Speicher schreiben: Das Radio beendet die App beim Ausschalten hart. */
    @SuppressLint("ApplySharedPref")
    @Synchronized private fun store(c: Context, l: List<Fill>) { cache = l.sortedBy { it.t }; p(c).edit().putString("fills", write(cache!!)).commit() }

    /** Neue Tankung oder, mit [old], eine geänderte. Der jüngste Eintrag stellt den Kilometerzähler. */
    fun save(c: Context, f: Fill, old: Long? = null) {
        store(c, all(c).filter { it.t != old && it.t != f.t } + f)
        if (all(c).last().t == f.t) Km.set(c, f.odo, fresh = old == null)
    }
    fun delete(c: Context, t: Long) = store(c, all(c).filter { it.t != t })
    fun size(c: Context) = p(c).getInt("size", SIZE)
    fun resize(c: Context, d: Int) { p(c).edit().putInt("size", (size(c) + d).coerceIn(40, 150)).apply() }
    fun data(c: Context) = TankData(all(c), Km.now(c), size(c), System.currentTimeMillis())
    fun forget() { cache = null }
}

/** Zählt nur echte Fahrt: Im Stand bleibt der Bezugspunkt stehen, damit GPS-Wackeln keine Meter ergibt. */
class KmFilter {
    private val sf = SpeedFilter()
    private var at = 0L
    var move = false; private set
    /** Gefiltertes Tempo in km/h. */
    var speed = 0f; private set
    val moving get() = speed > 0f
    /** [d] Meter seit dem Bezugspunkt. Liefert die zu zählenden Meter; [move] = Bezugspunkt nachziehen. */
    fun add(kmh: Float, t: Long, acc: Float, d: Float): Float {
        move = false
        if (acc > 50f) return 0f
        val v = sf.add(kmh, t, acc); speed = v
        if (at == 0L) { at = t; move = true; return 0f }
        if (v <= 0f) return 0f
        val sec = (t - at) / 1000f; at = t; move = true
        return if (d <= sec * 55f + 50f) d else 0f
    }
}

/**
 * Kilometerstand: zuletzt eingetragener Stand vom Auto plus gefahrene Strecke.
 * Läuft im Dauerdienst mit dem GPS des Radios, unabhängig von der offenen Seite. Es wird nur die Strecke gespeichert, kein Ort.
 */
object Km {
    private fun p(c: Context) = c.applicationContext.getSharedPreferences("km", Context.MODE_PRIVATE)
    private val pool = Executors.newSingleThreadExecutor()
    private var base = -1
    private var meters = 0.0
    private var saved = 0.0
    private var savedAt = 0L
    private var on = false
    @Volatile private var lastFix = 0L
    /** true, solange das Radio-GPS brauchbare Ortungen liefert. */
    fun active() = lastFix > 0 && SystemClock.elapsedRealtime() - lastFix < 5000

    @Synchronized private fun load(c: Context) { if (base < 0) { base = p(c).getInt("base", 0); meters = p(c).getFloat("m", 0f).toDouble(); saved = meters } }
    @Synchronized fun reload() { base = -1 }
    /** null, solange noch nie ein Kilometerstand eingetragen wurde. */
    @Synchronized fun now(c: Context): Double? { load(c); return if (base <= 0) null else base + meters / 1000 }
    /** [fresh] = gerade getankt: ab hier neu zählen. Bei einer Korrektur bleibt die Strecke seitdem erhalten. */
    @SuppressLint("ApplySharedPref")
    @Synchronized fun set(c: Context, odo: Int, fresh: Boolean) {
        load(c); base = odo; if (fresh) meters = 0.0; saved = meters
        p(c).edit().putInt("base", base).putFloat("m", meters.toFloat()).commit()
    }
    @SuppressLint("ApplySharedPref")
    @Synchronized private fun count(c: Context, m: Float, stop: Boolean) {
        load(c); meters += m
        val t = SystemClock.elapsedRealtime()
        // Beim Anhalten und sonst alle 30 s sichern – das Radio geht ohne Vorwarnung aus
        if (meters - saved < 1 || (!stop && t - savedAt < 30_000)) return
        saved = meters; savedAt = t; val v = meters.toFloat(); val b = base
        pool.execute { synchronized(this) { if (b == base) p(c).edit().putFloat("m", v).commit() } }
    }

    @SuppressLint("MissingPermission")
    fun start(ctx: Context) {
        if (on) return
        val c = ctx.applicationContext; val f = KmFilter(); var ref: Location? = null
        try {
            (c.getSystemService(Context.LOCATION_SERVICE) as LocationManager).requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, object : LocationListener {
                override fun onLocationChanged(l: Location) {
                    val t = l.elapsedRealtimeNanos / 1_000_000; val r = ref
                    val d = r?.distanceTo(l) ?: 0f
                    val kmh = if (l.hasSpeed()) l.speed * 3.6f else if (r != null) d / ((t - r.elapsedRealtimeNanos / 1_000_000).coerceAtLeast(500) / 1000f) * 3.6f else 0f
                    val m = f.add(kmh, t, if (l.hasAccuracy()) l.accuracy else 20f, d)
                    if (f.move) ref = l
                    count(c, m, !f.moving)
                    if (!l.hasAccuracy() || l.accuracy <= 50f) { lastFix = SystemClock.elapsedRealtime(); SpeedLog.now.add(f.speed, kmh, m.toDouble(), lastFix) }
                }
                @Deprecated("") override fun onStatusChanged(p: String?, s: Int, e: Bundle?) {}
                override fun onProviderEnabled(p: String) {}
                override fun onProviderDisabled(p: String) {}
            })
            on = true
        } catch (_: Exception) { }
    }
}

/**
 * Eingabe einer Tankung. Von Liter, Preis und Summe gelten die beiden zuletzt getippten; der dritte Wert wird gerechnet.
 */
class FillForm(lastPrice: Float?, odo: Int?, private val old: Fill? = null) {
    companion object { const val L = 0; const val P = 1; const val S = 2; const val KM = 3
        fun de(v: Float, dec: Int) = String.format(Locale.GERMANY, "%.${dec}f", v) }
    val s = arrayOf("", lastPrice?.let { de(it, 2) } ?: "", "", odo?.toString() ?: "")
    var sel = L; private set
    var full = old?.full ?: true
    var time = old?.t ?: System.currentTimeMillis()
    private var typed = listOf(S, P)      // zuletzt getippt steht hinten
    private var replace = true
    /** Gerechnetes Feld. */
    val auto get() = (0..2).first { it !in typed }

    init { if (old != null) { s[L] = de(old.liters, 2).trimEnd('0').trimEnd(','); s[P] = de(old.price, 2); s[S] = de(old.total, 2).removeSuffix(",00"); s[KM] = old.odo.toString(); }; typed = listOf(L, P) }

    fun v(i: Int): Float = s[i].replace(',', '.').toFloatOrNull() ?: 0f
    val km get() = s[KM].toIntOrNull() ?: 0
    fun pick(i: Int) { sel = i; replace = true }
    fun key(k: String) {
        var t = if (replace && k != "⌫") "" else s[sel]
        replace = false
        when (k) {
            "⌫" -> t = t.dropLast(1)
            "," -> if (sel != KM && ',' !in t) t = t.ifEmpty { "0" } + ","
            else -> { val dec = t.substringAfter(',', "-")
                if (dec != "-" && dec.length >= 2) return
                if (dec == "-" && t.length >= if (sel == KM) 6 else 5) return
                t = if (t == "0") k else t + k }
        }
        s[sel] = t
        if (sel != KM) { typed = (typed - sel + sel).takeLast(2); calc() }
    }
    private fun calc() {
        val l = v(L); val p = v(P); val t = v(S)
        when (auto) { S -> s[S] = if (l > 0 && p > 0) de(l * p, 2) else ""; P -> s[P] = if (l > 0 && t > 0) de(t / l, 2) else ""; else -> s[L] = if (p > 0 && t > 0) de(t / p, 2) else "" }
    }
    fun fill() = Fill(time, v(L), v(P), v(S), km, full)

    /** Fehler, der das Speichern verhindert, oder null. */
    fun error(all: List<Fill>): String? {
        val o = all.filter { it.t != old?.t }
        val a = o.filter { it.t < time }.maxByOrNull { it.t }; val b = o.filter { it.t > time }.minByOrNull { it.t }
        return when {
            v(L) <= 0f -> "Liter fehlen"
            v(P) <= 0f -> "Preis fehlt"
            km <= 0 -> "Kilometerstand fehlt"
            a != null && km <= a.odo -> "Kilometerstand muss über ${a.odo} liegen"
            b != null && km >= b.odo -> "Kilometerstand muss unter ${b.odo} liegen"
            else -> null
        }
    }
    /** Unwahrscheinliche Angabe, die man bestätigen kann, oder null. */
    fun doubt(all: List<Fill>, size: Int): String? {
        if (v(L) > size) return "${s[L]} l passen nicht in $size l"
        val f = fill(); val g = TankData(all.filter { it.t != old?.t } + f, null, size, time).segs.firstOrNull { it.to.t == f.t } ?: return null
        return if (g.cons < 4f || g.cons > 20f) "Ergibt ${de(g.cons, 1)} l/100 km" else null
    }
}

/** Echte Werte aus dem Tankbuch für den Tacho; bis zur zweiten Volltankung bleiben dort die Beispielwerte. */
class TankLive(private val ctx: Context) {
    private var d = Tankbuch.data(ctx)
    private var was = on
    val on get() = d.left != null
    val range get() = d.range?.toString()
    fun real(k: String) = Obd.live || (on && (k == "tank" || k == "avgTank"))
    fun value(k: String): Float? { if (k == "tank") d = Tankbuch.data(ctx); return if (!on) null else when (k) { "tank" -> d.gauge!! * 4f; "avgTank" -> d.avg; else -> null } }
    /** true, wenn aus Beispielwerten gerade echte wurden oder umgekehrt. */
    fun changed() = (on != was).also { was = on }
}
