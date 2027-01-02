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

/** Eine Tankung; [t] ist Zeitpunkt und Kennung zugleich, [odo] der Kilometerstand vom Tacho des Autos, 0 = nicht bekannt. */
class Fill(val t: Long, val liters: Float, val price: Float, val total: Float, val odo: Int, val full: Boolean)

/** Von Volltankung zu Volltankung; Teiltankungen dazwischen sind mitgezählt. */
class Seg(val to: Fill, val km: Int, val liters: Float, val cost: Float) { val cons get() = liters / km * 100f }

/** Von der Tankuhr im Auto abgelesener Füllstand in Litern (mit Reserve) beim Kilometerstand [odo]. */
class Level(val t: Long, val liters: Float, val odo: Int)

class Month(val year: Int, val month: Int, val cost: Float, val liters: Float)

/** Alles, was sich aus dem Tankbuch ausrechnen lässt. Ohne Android, damit es testbar ist. */
class TankData(list: List<Fill>, val odo: Double?, val size: Int, val now: Long, val level: Level? = null) {
    val fills = list.sortedBy { it.t }
    val last = fills.lastOrNull()
    val segs: List<Seg> = ArrayList<Seg>().apply {
        var start: Fill? = null; var l = 0f; var k = 0f
        for (f in fills) {
            val s = start
            if (s != null) { l += f.liters; k += f.total }
            // Ohne Kilometerstand zählt die Tankung nur als Menge; ausgewertet wird bis zur nächsten vollen mit Kilometerstand
            if (f.full && f.odo > 0) { if (s != null && f.odo > s.odo) add(Seg(f, f.odo - s.odo, l, k)); start = f; l = 0f; k = 0f }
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
    val since: Double? = if (last != null && last.odo > 0 && odo != null) (odo - last.odo).coerceAtLeast(0.0) else null

    /** Verbrauch für die Schätzung: aus dem Tankbuch, sonst die Annahme, sobald ein Füllstand abgelesen wurde. */
    val rate: Float? = avg ?: if (level != null) Tankbuch.GUESS else null

    /** Geschätzter Tankinhalt in Litern: letzte Volltankung oder späterer abgelesener Stand, minus gefahrene km mal Verbrauch, Teiltankungen dazu. */
    val left: Float? = run {
        val i = fills.indexOfLast { it.full }; val a = rate
        if (a == null || odo == null) return@run null
        val mark = level?.takeIf { i < 0 || it.t > fills[i].t }
        if (mark == null && (i < 0 || fills[i].odo <= 0)) return@run null
        var lv = mark?.liters ?: size.toFloat(); var at = (mark?.odo ?: fills[i].odo).toDouble()
        for (f in if (mark != null) fills.filter { it.t > mark.t } else fills.drop(i + 1)) { if (f.odo <= 0) { lv = (lv + f.liters).coerceAtMost(size.toFloat()); continue }; lv = (lv - ((f.odo - at) * a / 100).toFloat()).coerceAtLeast(0f); lv = (lv + f.liters).coerceAtMost(size.toFloat()); at = f.odo.toDouble() }
        (lv - ((odo - at).coerceAtLeast(0.0) * a / 100).toFloat()).coerceAtLeast(0f)
    }
    fun rangeAt(cons: Float?, rest: Float = 0f): Int? { val l = left; return if (l == null || cons == null || cons <= 0f) null else ((l - rest).coerceAtLeast(0f) / cons * 100f).toInt() }
    /** Nutzbare Liter bis E; darunter 0. */
    val toE: Float? get() = left?.let { (it - Tankbuch.RESERVE).coerceAtLeast(0f) }
    /** Nutzbare Liter von F bis E, so viel passt bei Anzeige „leer“ hinein. */
    val usable get() = size - Tankbuch.RESERVE.toInt()
    /** Bis zur Marke E, wie die Restreichweite im Auto. */
    val range get() = rangeAt(rate, Tankbuch.RESERVE)
    /** Stellung der Tankanzeige von 0 (E) bis 1 (F). */
    val gauge: Float? get() = left?.let { ((it - Tankbuch.RESERVE) / (size - Tankbuch.RESERVE)).coerceIn(0f, 1f) }
    /** Erst ab drei Tagen Tankbuch aussagekräftig. */
    val kmPerDay: Double? = run {
        val f = fills.firstOrNull { it.odo > 0 }; if (f == null || odo == null) return@run null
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
    /** Unter E, rechnerisch: 76 l laut Handbuch minus 63 l, die Hagen am 23.12.2026 bei Anzeige „leer“ getankt hat. Angezeigt wird immer nur, was bis E nutzbar ist. */
    const val RESERVE = 13f
    /** Annahme in l/100 km bis zur zweiten Volltankung; gemessen auf der Fahrt am 01.01.2027, rund 9,0. */
    const val GUESS = 9f
    private fun p(c: Context) = c.applicationContext.getSharedPreferences("tankbuch", Context.MODE_PRIVATE)
    private var cache: List<Fill>? = null

    @Synchronized fun all(c: Context): List<Fill> = cache ?: read(p(c).getString("fills", null)).also { cache = it }
    fun read(s: String?): List<Fill> = if (s == null) emptyList() else JSONArray(s).let { a -> List(a.length()) { i -> a.getJSONObject(i).let {
        Fill(it.getLong("t"), it.getDouble("l").toFloat(), it.getDouble("p").toFloat(), it.getDouble("s").toFloat(), it.getInt("km"), it.getBoolean("voll")) } } }
    fun write(l: List<Fill>): String = JSONArray().apply { for (f in l) put(JSONObject().put("t", f.t).put("l", f.liters.toDouble()).put("p", f.price.toDouble()).put("s", f.total.toDouble()).put("km", f.odo).put("voll", f.full)) }.toString()
    /** Sofort auf den Speicher schreiben: Das Radio beendet die App beim Ausschalten hart. */
    @SuppressLint("ApplySharedPref")
    @Synchronized private fun store(c: Context, l: List<Fill>) { cache = l.sortedBy { it.t }; p(c).edit().putString("fills", write(cache!!)).commit() }

    /** Neue Tankung oder, mit [old], eine geänderte. Der jüngste Eintrag mit Kilometerstand stellt den Zähler. */
    fun save(c: Context, f: Fill, old: Long? = null) {
        store(c, all(c).filter { it.t != old && it.t != f.t } + f)
        if (f.odo > 0 && all(c).last { it.odo > 0 }.t == f.t) Km.set(c, f.odo, f.t)
    }
    fun delete(c: Context, t: Long) = store(c, all(c).filter { it.t != t })
    fun size(c: Context) = p(c).getInt("size", SIZE)
    fun resize(c: Context, d: Int) { p(c).edit().putInt("size", (size(c) + d).coerceIn(40, 150)).apply() }
    fun level(c: Context): Level? = p(c).let { if (it.contains("standT")) Level(it.getLong("standT", 0), it.getFloat("standL", 0f), it.getInt("standKm", 0)) else null }
    /** Füllstand merken oder mit null vergessen. */
    @SuppressLint("ApplySharedPref")
    fun setLevel(c: Context, v: Level?) { p(c).edit().apply { if (v == null) remove("standT").remove("standL").remove("standKm") else putLong("standT", v.t).putFloat("standL", v.liters).putInt("standKm", v.odo) }.commit() }
    /** Abgelesenen Stand aus stand.txt übernehmen (Liter mit Reserve, „weg“ = vergessen); wird beim Öffnen der Tankseite gelesen und dann gelöscht. */
    fun readStand(c: Context) {
        val f = java.io.File(c.getExternalFilesDir(null), "stand.txt"); if (!f.exists()) return
        val s = f.readText().trim(); val l = s.replace(',', '.').toFloatOrNull(); val km = Km.now(c)
        if (s == "weg") setLevel(c, null) else if (l != null && km != null) setLevel(c, Level(System.currentTimeMillis(), l.coerceIn(0f, size(c).toFloat()), km.toInt())) else return
        f.delete()
    }
    fun data(c: Context) = TankData(all(c), Km.now(c), size(c), System.currentTimeMillis(), level(c))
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
    private val clock = System::currentTimeMillis
    private var loaded = false
    /** Gezählte Meter seit der Installation; läuft nur vorwärts. */
    private var total = 0.0
    /** Bekannter Tachostand [odo] und die gezählten Meter zu diesem Zeitpunkt. */
    private var odo = 0; private var odoAt = 0.0
    /** Verlauf Zeit → gezählte Meter, damit auch ein früheres Datum seinen Kilometerstand bekommt. */
    private val trail = ArrayList<Pair<Long, Double>>()
    private var ecu = -1; private var ecuAt = 0.0
    private var saved = 0.0
    private var savedAt = 0L
    private var on = false
    @Volatile private var lastFix = 0L
    /** true, solange das Radio-GPS brauchbare Ortungen liefert. */
    fun active() = lastFix > 0 && SystemClock.elapsedRealtime() - lastFix < 5000

    @Synchronized fun reload() { loaded = false }
    private fun load(c: Context) {
        if (loaded) return
        val q = p(c); total = q.getString("total", null)?.toDoubleOrNull() ?: 0.0; odo = q.getInt("odo", 0); odoAt = q.getString("odoAt", null)?.toDoubleOrNull() ?: 0.0
        ecu = q.getInt("ecu", -1); ecuAt = q.getString("ecuAt", null)?.toDoubleOrNull() ?: 0.0
        trail.clear(); q.getString("trail", "")!!.split(';').forEach { val a = it.split(','); if (a.size == 2) trail.add(a[0].toLong() to a[1].toDouble()) }
        if (trail.isEmpty()) trail.add(clock() to total)
        saved = total; loaded = true
    }
    private fun edit(c: Context) = p(c).edit().putString("total", "%.0f".format(Locale.US, total)).putInt("odo", odo).putString("odoAt", "%.0f".format(Locale.US, odoAt))
        .putInt("ecu", ecu).putString("ecuAt", "%.0f".format(Locale.US, ecuAt)).putString("trail", trail.joinToString(";") { "${it.first},${"%.0f".format(Locale.US, it.second)}" })

    /** Kilometerstand jetzt; null, solange noch nie einer eingetragen wurde. */
    @Synchronized fun now(c: Context): Double? { load(c); return if (odo <= 0) null else odo + (total - odoAt) / 1000 }
    /** Kilometerstand zu einem früheren Zeitpunkt; null, wenn er vor der Aufzeichnung liegt. */
    @Synchronized fun at(c: Context, t: Long): Double? {
        load(c); if (odo <= 0) return null
        if (t >= clock() - 60_000) return now(c)
        return if (t < trail.first().first) null else odo + (metersAt(t) - odoAt) / 1000
    }
    private fun metersAt(t: Long): Double {
        val i = trail.indexOfLast { it.first <= t }; if (i < 0) return trail.first().second
        val a = trail[i]; val b = trail.getOrNull(i + 1) ?: (clock() to total)
        return if (b.first <= a.first) a.second else a.second + (b.second - a.second) * ((t - a.first).toDouble() / (b.first - a.first)).coerceIn(0.0, 1.0)
    }
    /** Tachostand [v] zum Zeitpunkt [t] eintragen. Vor Beginn der Aufzeichnung nur, wenn noch keiner bekannt ist. */
    @SuppressLint("ApplySharedPref")
    @Synchronized fun set(c: Context, v: Int, t: Long) {
        load(c); if (odo > 0 && t < trail.first().first) return
        odo = v; odoAt = if (t >= clock() - 60_000) total else metersAt(t); edit(c).commit()
    }
    /**
     * Streckenzähler des Motorsteuergeräts („Distance from DTC Cleared“, ganze km). Er zählt auch bei ausgeschaltetem Radio
     * und füllt Lücken des GPS. Kleinerer Wert als zuvor = Fehlercodes wurden gelöscht, dann neuer Bezug.
     */
    @Synchronized fun engine(c: Context, d: Int) {
        load(c)
        if (ecu < 0 || d < ecu) { ecu = d; ecuAt = total; edit(c).apply(); return }
        val want = ecuAt + (d - ecu) * 1000.0
        if (want - total > 1500) { trail.add(clock() to total); total = want; trail.add(clock() to total); edit(c).apply() }
    }
    @SuppressLint("ApplySharedPref")
    @Synchronized fun count(c: Context, m: Float, stop: Boolean) {
        load(c); total += m
        val t = SystemClock.elapsedRealtime()
        // Beim Anhalten und sonst alle 30 s sichern – das Radio geht ohne Vorwarnung aus
        if (total - saved < 1 || (!stop && t - savedAt < 30_000)) return
        saved = total; savedAt = t
        val n = clock()
        if (total - trail.last().second >= 500) { trail.add(n to total); thin(n) }
        val e = edit(c); pool.execute { e.commit() }
    }
    /** Älter als zehn Tage: nur noch der letzte Punkt je Tag, nach zwei Jahren weg. */
    private fun thin(n: Long) {
        val old = n - 10 * 86_400_000L; if (trail.size < 400 || trail.first().first > old) return
        val tz = java.util.TimeZone.getDefault(); fun day(t: Long) = (t + tz.getOffset(t)) / 86_400_000L
        val k = trail.filterIndexed { i, p -> i == 0 || p.first > old || trail.getOrNull(i + 1)?.let { day(it.first) != day(p.first) } != false }.filter { it.first > n - 730 * 86_400_000L }
        if (k.isNotEmpty()) { trail.clear(); trail.addAll(k) }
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
                    if (!l.hasAccuracy() || l.accuracy <= 50f) { lastFix = SystemClock.elapsedRealtime(); val car = Obd.speed(); SpeedLog.now.add(car ?: f.speed, car ?: kmh, m.toDouble(), lastFix) }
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
class FillForm(lastPrice: Float?, private val odoAt: (Long) -> Int?, private val old: Fill? = null) {
    companion object { const val L = 0; const val P = 1; const val S = 2; const val KM = 3
        fun de(v: Float, dec: Int) = String.format(Locale.GERMANY, "%.${dec}f", v) }
    val s = arrayOf("", lastPrice?.let { de(it, 2) } ?: "", "", "")
    var sel = L; private set
    var full = old?.full ?: true
    var time = old?.t ?: System.currentTimeMillis()
    private var typed = listOf(S, P)      // zuletzt getippt steht hinten
    private var replace = true
    /** Der Kilometerstand kommt automatisch, bis man ihn selbst tippt. */
    var kmTyped = old != null && old.odo > 0; private set
    fun shift(ms: Long) { time += ms; autoKm() }
    fun autoKm() { if (!kmTyped) s[KM] = odoAt(time)?.toString() ?: "" }
    /** Gerechnetes Feld. */
    val auto get() = (0..2).first { it !in typed }

    init { if (old != null) { s[L] = de(old.liters, 2).trimEnd('0').trimEnd(','); s[P] = de(old.price, 2); s[S] = de(old.total, 2).removeSuffix(",00"); s[KM] = if (old.odo > 0) old.odo.toString() else "" }; typed = listOf(L, P); autoKm() }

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
        s[sel] = t; if (sel == KM) kmTyped = t.isNotEmpty()
        if (sel != KM) { typed = (typed - sel + sel).takeLast(2); calc() }
    }
    private fun calc() {
        val l = v(L); val p = v(P); val t = v(S)
        when (auto) { S -> s[S] = if (l > 0 && p > 0) de(l * p, 2) else ""; P -> s[P] = if (l > 0 && t > 0) de(t / l, 2) else ""; else -> s[L] = if (p > 0 && t > 0) de(t / p, 2) else "" }
    }
    fun fill() = Fill(time, v(L), v(P), v(S), km, full)

    /** Fehler, der das Speichern verhindert, oder null. */
    fun error(all: List<Fill>): String? {
        val o = all.filter { it.t != old?.t && it.odo > 0 }
        val a = o.filter { it.t < time }.maxByOrNull { it.t }; val b = o.filter { it.t > time }.minByOrNull { it.t }
        return when {
            v(L) <= 0f -> "Liter fehlen"
            v(P) <= 0f -> "Preis fehlt"
            km <= 0 -> null
            a != null && km <= a.odo -> "Kilometerstand muss über ${a.odo} liegen"
            b != null && km >= b.odo -> "Kilometerstand muss unter ${b.odo} liegen"
            else -> null
        }
    }
    /** Unwahrscheinliche Angabe, die man bestätigen kann, oder null. */
    fun doubt(all: List<Fill>, size: Int): String? {
        if (v(L) > size) return "${s[L]} l passen nicht in $size l"
        if (km <= 0) return "Ohne Kilometerstand kein Verbrauch"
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
    fun real(k: String) = Obd.live || (on && (k == "tank" || (k == "avgTank" && d.avg != null))) || (k == "avgTank" && !Sprit.tank.average.isNaN())
    fun value(k: String): Float? { if (k == "tank") d = Tankbuch.data(ctx); if (k == "avgTank" && !Sprit.tank.average.isNaN()) return Sprit.tank.average; return if (!on) null else when (k) { "tank" -> d.gauge!! * 4f; "avgTank" -> d.avg; else -> null } }
    /** true, wenn aus Beispielwerten gerade echte wurden oder umgekehrt. */
    fun changed() = (on != was).also { was = on }
}
