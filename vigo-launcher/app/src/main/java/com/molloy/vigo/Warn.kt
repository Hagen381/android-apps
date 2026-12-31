package com.molloy.vigo

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.util.Locale
import kotlin.math.abs

/** Eine Warnung; [gauge] = Instrument, dessen Ton/Bild-Schalter gilt; [phone] = auch aufs Handy. */
data class Warning(val key: String, val red: Boolean, val title: String, val advice: String, val value: String, val gauge: String? = null, val phone: Boolean = true)

/** Was gerade bedenklich ist. Ohne Android, damit es testbar ist. */
class WarnLogic(private val get: (String) -> Float, private val limit: (String) -> Float) {
    /** [hold]: so lange muss es andauern; Temperaturen und Spannung kommen nur etwa alle 16 s, darum gilt dort erst der zweite Messwert. */
    private class Rule(val key: String, val hold: Long, val hit: (slack: Float) -> Warning?)
    private fun f(v: Float, d: Int = 0) = "%.${d}f".format(Locale.GERMANY, v)
    private fun on(x: Boolean, w: () -> Warning) = if (x) w() else null
    // Vergleiche mit NaN sind falsch: Fehlt ein Wert, wird nicht gewarnt
    private val running get() = get("rpm") > 500f
    private val SLOW = 20_000L
    var stored: List<String> = emptyList(); var pending: List<String> = emptyList(); var lamp = false

    private val rules: List<Rule> = listOf(
        Rule("cool", SLOW) { s -> on(get("cool") > limit("cool") - 2 * s) { Warning("cool", true, "Motor zu heiß", "Anhalten und abkühlen lassen. Kühlerdeckel nicht öffnen.", f(get("cool")) + " °C", "cool") } },
        Rule("warm", SLOW) { s -> on(get("cool") > limit("cool") - 5 - 2 * s) { Warning("warm", false, "Motor wird zu warm", "Klima aus und Last wegnehmen.", f(get("cool")) + " °C", "cool") } },
        Rule("atf", SLOW) { s -> on(get("atf") > limit("atf") - 3 * s) { Warning("atf", true, "Getriebeöl zu heiß", "Anhalten und abkühlen lassen.", f(get("atf")) + " °C", "atf") } },
        // Auf der ersten Fahrt lag die Spannung bei laufendem Motor immer zwischen 13,2 und 13,9 V
        Rule("charge", 35_000) { s -> on(running && get("run") > 60f && get("bat") < 12.8f + 0.2f * s) { Warning("charge", true, "Batterie wird nicht geladen", "Verbraucher aus. Lichtmaschine bald prüfen lassen.", f(get("bat"), 1) + " V", "bat") } },
        Rule("over", SLOW) { s -> on(get("bat") > 15.2f - 0.3f * s) { Warning("over", true, "Bordspannung zu hoch", "Lichtmaschine bald prüfen lassen.", f(get("bat"), 1) + " V", "bat") } },
        Rule("bat", SLOW) { s -> on(!running && get("bat") < limit("bat") + 0.2f * s) { Warning("bat", false, "Batterie wird leer", "Radio und Zündung aus oder Motor starten.", f(get("bat"), 1) + " V", "bat") } },
        Rule("boost", 6_000) { s -> on(get("boost") > limit("boost") - 0.1f * s) { Warning("boost", false, "Ladedruck zu hoch", "Gas wegnehmen. Turbo prüfen lassen.", f(get("boost"), 2) + " bar", "boost") } },
        Rule("iat", SLOW) { s -> on(get("iat") > limit("iat") - 3 * s) { Warning("iat", false, "Ansaugluft sehr heiß", "Last wegnehmen. Ladeluftkühler prüfen, falls es bleibt.", f(get("iat")) + " °C", "iat") } },
        // Auf der ersten Fahrt lag der Druck höchstens 81 bar unter dem Sollwert
        Rule("rail", 15_000) { s -> on(running && get("railSoll") - get("rail") > 200f - 50f * s) { Warning("rail", false, "Raildruck zu niedrig", "Dieselfilter und Einspritzung prüfen lassen.", f(get("railSoll") - get("rail")) + " bar unter Soll") } },
        Rule("rpm", 800) { s -> on(get("rpm") > limit("rpm") - 200 * s) { Warning("rpm", false, "Drehzahl zu hoch", "Gas wegnehmen.", f(get("rpm")) + " U/min", "rpm", phone = false) } },
        Rule("code", 0) { on(lamp || stored.isNotEmpty()) { Warning("code", lamp, if (stored.isEmpty()) "Motorlampe ist an" else "Fehlercode gespeichert", "Im Menü Fehlercodes nachsehen.", stored.take(2).joinToString(" ")) } },
        Rule("vorl", 0) { on(pending.isNotEmpty()) { Warning("vorl", false, "Vorläufiger Fehlercode", "Im Menü Fehlercodes nachsehen.", pending.take(2).joinToString(" ")) } },
    ) + (1..4).map { n -> Rule("zyl$n", SLOW) { s ->
        // Laut Handbuch gilt die Grenze im Leerlauf bei warmem Motor
        on(get("rpm") in 500f..1000f && get("kmh") < 1f && get("cool") >= 60f && abs(get("zyl$n")) > limit("zyl$n") - 0.3f * s) { Warning("zyl$n", false, "Einspritzdüse $n auffällig", "Einspritzdüse prüfen lassen.", f(get("zyl$n"), 1) + " mm³", "zyl$n") } } }

    private val since = HashMap<String, Long>(); private val gone = HashMap<String, Long>()
    private val active = LinkedHashMap<String, Warning>()

    /** Ein Durchgang; liefert alle laufenden Warnungen, rote zuerst. */
    fun step(t: Long): List<Warning> {
        for (r in rules) {
            val was = active[r.key]
            val w = r.hit(if (was != null) 1f else 0f)
            if (w != null) {
                gone.remove(r.key)
                if (was != null || t - since.getOrPut(r.key) { t } >= r.hold) active[r.key] = w
            } else {
                since.remove(r.key)
                // erst nach 10 s Ruhe aufheben, sonst meldet sie sich an der Grenze immer wieder neu
                if (was != null && t - gone.getOrPut(r.key) { t } >= 10_000) { active.remove(r.key); gone.remove(r.key) }
            }
        }
        val hot = "cool" in active
        return active.values.filter { !(hot && it.key == "warm") }.sortedBy { !it.red }
    }
}

/** Wacht über die Motorwerte, egal welche Seite offen ist: Balken und Ton am Radio, Meldung auf dem Handy. */
@SuppressLint("StaticFieldLeak")
object WarnGuard {
    private const val PORT = 27186
    private val h = Handler(Looper.getMainLooper())
    private lateinit var app: Context
    private var on = false
    private var view: WarnView? = null
    private val seen = HashMap<String, Long>()       // Beginn der Warnung (Balken und Ton)
    private val done = HashSet<String>()             // weggetippt
    private val told = HashMap<String, Long>()       // zuletzt aufs Handy geschickt
    private val pool = java.util.concurrent.Executors.newSingleThreadExecutor()
    private var testUntil = 0L
    private var beepAt = 0L
    private val logic = WarnLogic({ Obd.get(it) }, { Alarms.limit(app, Gauges.of(it)) })

    fun start(c: Context) { if (on) return; on = true; app = c.applicationContext
        h.postDelayed(object : Runnable { override fun run() { try { tick() } catch (e: Exception) { ObdLink.log("Warnung: ${e.message}") }; h.postDelayed(this, 1000) } }, 5000) }

    /** Zeigt eine Probewarnung im Auto und auf dem Handy. */
    fun test() { seen.remove("test"); done.remove("test"); told.remove("test"); testUntil = SystemClock.elapsedRealtime() + 15_000; tick() }

    private fun tick() {
        val t = SystemClock.elapsedRealtime()
        // Beispielwerte warnen nie
        logic.stored = if (Obd.live) Obd.stored else emptyList(); logic.pending = if (Obd.live) Obd.pending else emptyList(); logic.lamp = Obd.live && Obd.lampOn
        var all = if (Obd.live) logic.step(t) else emptyList()
        if (t < testUntil) all = listOf(Warning("test", true, "Testwarnung", "So sieht eine Warnung aus. Tippen schließt sie.", "")) + all
        val keys = all.map { it.key }
        seen.keys.retainAll(keys); done.retainAll(keys)
        for (w in all) {
            if (seen.put(w.key, seen[w.key] ?: t) == null) {
                ObdLink.log("Warnung: ${w.title} ${w.value}")
                if (snd(w)) { if (w.red) Alarms.alarm() else Alarms.beep(); beepAt = t }
                if (img(w)) Saver.normal()
                // Dieselbe Warnung höchstens alle 10 Minuten aufs Handy
                if (w.phone && t - (told[w.key] ?: -600_000L) >= 600_000L) { told[w.key] = t; tell(w, t) }
            }
        }
        // Rot erinnert alle 30 s, bis es weggetippt ist oder aufhört; Gelb verschwindet nach 20 s
        val top = all.firstOrNull { it.key !in done && img(it) && (it.red || t - seen[it.key]!! < 20_000) }
        if (t - beepAt >= 30_000 && all.any { it.red && it.key !in done && snd(it) }) { Alarms.alarm(); beepAt = t }
        show(if (ReverseService.reverseActive) null else top)
    }
    private fun snd(w: Warning) = w.gauge == null || Alarms.sound(app, Gauges.of(w.gauge))
    private fun img(w: Warning) = w.gauge == null || Alarms.image(app, Gauges.of(w.gauge))

    private fun show(w: Warning?) {
        val wm = app.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        if (w == null) { view?.let { try { wm.removeView(it) } catch (_: Exception) { } }; view = null; return }
        view?.let { it.w = w; it.invalidate(); return }
        if (!Settings.canDrawOverlays(app)) return
        val v = WarnView(app, w) { k -> done += k; tick() }
        val m = app.resources.displayMetrics
        val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_SYSTEM_ALERT
        val lp = WindowManager.LayoutParams(WindowManager.LayoutParams.MATCH_PARENT, (WarnView.H * m.widthPixels / 1280f).toInt(), type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT).apply { gravity = android.view.Gravity.TOP }
        try { wm.addView(v, lp); view = v } catch (e: Exception) { ObdLink.log("Warnbalken: ${e.message}") }
    }

    /** Ans Handy schicken, bis es bestätigt; nach 5 Minuten aufgeben. */
    private fun tell(w: Warning, first: Long) {
        pool.execute {
            val r = try { DatagramSocket().use { s -> s.broadcast = true; s.soTimeout = 1500
                val q = message(w).toByteArray(); for (a in LightLink.targets(app)) try { s.send(DatagramPacket(q, q.size, a, PORT)) } catch (_: Exception) { }
                val p = DatagramPacket(ByteArray(64), 64); s.receive(p); String(p.data, 0, p.length) } } catch (_: Exception) { null }
            if (r != null && r.startsWith("VIGONAVI-WARN")) ObdLink.log("Warnung ${w.key} am Handy: ${r.removePrefix("VIGONAVI-WARN ")}")
            else if (SystemClock.elapsedRealtime() - first < 300_000) h.postDelayed({ tell(w, first) }, 5000)
            else ObdLink.log("Warnung ${w.key}: Handy nicht erreicht")
        }
    }
    /** Nur Kennung, Stufe und Wert; den Text setzt das Handy selbst zusammen. */
    fun message(w: Warning) = "VIGONAVI-WARN ${w.key} ${if (w.red) "rot" else "gelb"} ${w.value}".trim()
}

/** Balken am oberen Rand, über allen Apps. Tippen schließt ihn. */
@SuppressLint("ViewConstructor")
class WarnView(ctx: Context, var w: Warning, private val close: (String) -> Unit) : View(ctx) {
    companion object { const val H = 108f }
    private val dp = DialPainter(ctx)
    override fun onDraw(c: Canvas) {
        val k = width / 1280f; c.save(); c.scale(k, k)
        val fg = if (w.red) Dc.WHITE else 0xFF141414.toInt()
        dp.box(c, 8f, 6f, 1264f, 94f, if (w.red) 0xFFD8141C.toInt() else 0xFFFFC21A.toInt(), if (w.red) 0xFF96090F.toInt() else 0xFFE59A00.toInt(), fg)
        dp.text(c, "!", 52f, 76f, 64f, fg, bold = true)
        dp.text(c, w.title + if (w.value.isEmpty()) "" else "  ·  ${w.value}", 96f, 48f, 34f, fg, android.graphics.Paint.Align.LEFT, bold = true, maxW = 960f)
        dp.text(c, w.advice, 96f, 82f, 23f, fg, android.graphics.Paint.Align.LEFT, maxW = 960f)
        dp.text(c, "OK", 1180f, 66f, 34f, fg, bold = true)
        c.restore()
    }
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean { if (e.action == MotionEvent.ACTION_UP) close(w.key); return true }
}
