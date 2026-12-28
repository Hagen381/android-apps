package com.molloy.vigo

import android.app.Activity
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.net.wifi.WifiManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.Executors

/**
 * Unterbodenlicht: schickt Befehle per WLAN an die Handy-App „Vigo Licht“,
 * die sie per Bluetooth LE an beide Steuergeräte weitergibt.
 */
object LightLink {
    private const val PORT = 47777
    private val pool = Executors.newSingleThreadExecutor()

    fun targets(ctx: Context): List<InetAddress> {
        val list = mutableListOf(InetAddress.getByName("255.255.255.255"))
        try {
            val d = (ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager).dhcpInfo
            if (d != null && d.ipAddress != 0) {
                val bc = (d.ipAddress and d.netmask) or d.netmask.inv()
                list += InetAddress.getByAddress(ByteArray(4) { (bc shr (it * 8) and 0xFF).toByte() })
                if (d.gateway != 0) list += InetAddress.getByAddress(ByteArray(4) { (d.gateway shr (it * 8) and 0xFF).toByte() })
            }
        } catch (_: Exception) { }
        return list
    }

    /** Bittet die Brücke in „Vigo Navi“ (UDP 27185), Vigo Licht auf dem Handy im Hintergrund zu starten. */
    fun wake(ctx: Context, onReply: (String?) -> Unit) {
        val main = Handler(Looper.getMainLooper())
        pool.execute {
            var reply: String? = null
            try {
                DatagramSocket().use { s ->
                    s.broadcast = true; s.soTimeout = 4000
                    val data = "VIGOLICHT-START".toByteArray()
                    for (a in targets(ctx)) try { s.send(DatagramPacket(data, data.size, a, 27185)) } catch (_: Exception) { }
                    val buf = ByteArray(512); val pk = DatagramPacket(buf, buf.size)
                    try { s.receive(pk); reply = String(pk.data, 0, pk.length) } catch (_: Exception) { }
                }
            } catch (_: Exception) { }
            main.post { onReply(reply) }
        }
    }

    /** Sendet einen Befehl; Antwort (oder null) kommt im Hauptthread zurück. */
    fun send(ctx: Context, cmd: String, onReply: ((String?) -> Unit)? = null) {
        val main = Handler(Looper.getMainLooper())
        pool.execute {
            var reply: String? = null
            try {
                DatagramSocket().use { s ->
                    s.broadcast = true; s.soTimeout = 1200
                    val data = "VIGOLICHT $cmd".toByteArray()
                    for (a in targets(ctx)) try { s.send(DatagramPacket(data, data.size, a, PORT)) } catch (_: Exception) { }
                    val buf = ByteArray(2048); val pk = DatagramPacket(buf, buf.size)
                    try {
                        s.receive(pk)
                        reply = String(pk.data, 0, pk.length).removePrefix("VIGOLICHT-ANTWORT ").removePrefix("OK ")
                    } catch (_: Exception) { }
                }
            } catch (_: Exception) { }
            if (onReply != null) main.post { onReply(reply) }
        }
    }
}

/** Nächste der 7 Grundfarben der Steuergeräte: 0 Rot, 1 Grün, 2 Blau, 3 Gelb, 4 Cyan, 5 Magenta, 6 Weiß */
internal fun basic(c: Int): Int {
    val base = intArrayOf(0xFF0000, 0x00FF00, 0x0000FF, 0xFFFF00, 0x00FFFF, 0xFF00FF, 0xFFFFFF)
    fun d(a: Int, b: Int): Int {
        val dr = (a shr 16 and 255) - (b shr 16 and 255); val dg = (a shr 8 and 255) - (b shr 8 and 255); val db = (a and 255) - (b and 255)
        return dr * dr + dg * dg + db * db
    }
    return base.indices.minByOrNull { d(c, base[it]) } ?: 0
}

/** Gegenfarbe für das Wechselspiel. */
internal fun complement(c: Int): Int {
    val hsv = FloatArray(3); android.graphics.Color.colorToHSV(0xFF000000.toInt() or c, hsv)
    hsv[0] = (hsv[0] + 180f) % 360f; if (hsv[1] < 0.2f) { hsv[0] = 0f; hsv[1] = 1f }
    return android.graphics.Color.HSVToColor(hsv) and 0xFFFFFF
}

/** Farbtöne der Glow-Seite. */
internal val GLOW_COLORS = listOf(0xFF0000, 0xFF4000, 0xFF9000, 0xFFE000, 0x00FF00, 0x00FFA0, 0x00FFFF, 0x0060FF, 0x0000FF, 0x7000FF, 0xFF00C0, 0xFFB060, 0xFFFFFF)

/** Effekte der Steuergeräte und das Wechselspiel (immer zuletzt); [applyStateImpl] verlässt sich auf diese Reihenfolge. */
internal fun glowEffects(z: (String) -> String, color: () -> Int, altMs: () -> Int): List<Pair<String, () -> String>> = listOf(
    "SPRUNG 3" to { z("mode 7") }, "SPRUNG 7" to { z("mode 8") },
    "FLIESSEND 3" to { z("mode 9") }, "FLIESSEND 7" to { z("mode 10") },
    "PULSIEREN" to { z("mode ${11 + basic(color())}") }, "BLITZEN" to { z("mode ${22 + basic(color())}") }, "BLITZEN BUNT" to { z("mode 21") },
    "ROT ↔ GRÜN" to { z("mode 18") }, "ROT ↔ BLAU" to { z("mode 19") }, "GRÜN ↔ BLAU" to { z("mode 20") },
    "WECHSELSPIEL A/B" to { altCmd(color(), altMs()) })
internal fun rgbText(c: Int) = "${c shr 16 and 255} ${c shr 8 and 255} ${c and 255}"
internal fun altCmd(c: Int, ms: Int) = "alt ${rgbText(c)} ${rgbText(complement(c))} $ms"

class LightActivity : Activity() {
    private var lastColor = 0xFF0000
    /** 3 = beide Leisten, 1 = nur A, 2 = nur B */
    private var zone = 3

    private val cardA by lazy { ZoneCard(this, "MOTOR") { setZone(1) } }
    private val cardB by lazy { ZoneCard(this, "UNTERBODEN") { setZone(2) } }
    private var lastState: String? = null
    private lateinit var status: TextView
    private lateinit var btnOn: View
    private lateinit var btnOff: View
    private lateinit var brBar: SeekBar
    private lateinit var spBar: SeekBar
    private lateinit var hue: HueBar
    private val colorViews = mutableListOf<Pair<Int, View>>()
    private val fxViews = mutableListOf<View>()
    private val syncViews = mutableListOf<View>()
    private var curMode = -1
    private val zoneViews = mutableListOf<View>()
    private val favViews = mutableListOf<TextView>()
    private lateinit var sleepBtn: TextView
    private var opts = mapOf<String, String>()
    private var altActive = false
    private var touching = false
    private val h = Handler(Looper.getMainLooper())

    private fun section(root: LinearLayout, t: String) = root.addView(sportLabel(t, 15f, Sport.RED_TEXT, orbitron()),
        LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18); bottomMargin = dp(6) })

    private fun row(root: LinearLayout, hgt: Int, views: List<View>, gap: Int = 14) {
        val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        views.forEachIndexed { i, v -> r.addView(v, LinearLayout.LayoutParams(0, -1, 1f).apply { if (i < views.size - 1) rightMargin = dp(gap) }) }
        root.addView(r, LinearLayout.LayoutParams(-1, dp(hgt)))
    }

    private fun slider(root: LinearLayout, name: String, start: Int, send: (Int) -> String): SeekBar {
        val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        r.addView(sportLabel(name, 22f, Sport.PALE, exo(true)), LinearLayout.LayoutParams(dp(170), -2))
        val bar = SeekBar(this)
        r.addView(bar.apply {
            max = 100; progress = start; sporty()
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                    if (fromUser) { h.removeCallbacksAndMessages(name); h.postAtTime({ cmd(send(p), false) }, name, android.os.SystemClock.uptimeMillis() + 150) }
                }
                override fun onStartTrackingTouch(s: SeekBar) { touching = true }
                override fun onStopTrackingTouch(s: SeekBar) { touching = false; cmd(send(s.progress)) }
            })
        }, LinearLayout.LayoutParams(0, dp(60), 1f))
        root.addView(r, LinearLayout.LayoutParams(-1, -2))
        return bar
    }

    /** Befehl mit Leisten-Auswahl („a:“ / „b:“ davor, wenn nur eine Leiste gewählt ist). */
    private fun z(c: String) = when (zone) { 1 -> "a:$c"; 2 -> "b:$c"; else -> c }
    private fun rgb(c: Int) = rgbText(c)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.background = GrillBg(this, 0.5f, true)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(26), dp(18), dp(30), dp(30)) }
        status = sportLabel("…", 20f, Sport.PALE, exo(true)).apply { gravity = Gravity.END }
        root.addView(sportHeader("UNDERGLOW", status), LinearLayout.LayoutParams(-1, dp(48)))

        // An / Aus und Leisten-Auswahl
        btnOn = sportButton("AN", 28f) { cmd(z("on")) }
        btnOff = sportButton("AUS", 28f) { cmd(z("off")) }
        val zAll = sportButton("BEIDE", 18f) { setZone(3) }
        val zA = sportButton("MOTOR", 18f) { setZone(1) }.apply { setOnLongClickListener { cmd("blink a"); toast("Motor-Leiste blinkt weiß"); true } }
        val zB = sportButton("UNTERBODEN", 18f) { setZone(2) }.apply { setOnLongClickListener { cmd("blink b"); toast("Unterboden blinkt weiß"); true } }
        zoneViews += listOf(zAll, zA, zB)
        root.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(btnOn, LinearLayout.LayoutParams(0, -1, 1.3f).apply { rightMargin = dp(14) })
            addView(btnOff, LinearLayout.LayoutParams(0, -1, 1.3f).apply { rightMargin = dp(28) })
            addView(zAll, LinearLayout.LayoutParams(0, -1, 1f).apply { rightMargin = dp(10) })
            addView(zA, LinearLayout.LayoutParams(0, -1, 1f).apply { rightMargin = dp(10) })
            addView(zB, LinearLayout.LayoutParams(0, -1, 1f))
        }, LinearLayout.LayoutParams(-1, dp(86)).apply { topMargin = dp(14) })
        // Zustand jeder Leiste einzeln; Antippen wählt sie aus
        root.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(cardA, LinearLayout.LayoutParams(0, -1, 1f).apply { rightMargin = dp(14) })
            addView(cardB, LinearLayout.LayoutParams(0, -1, 1f))
        }, LinearLayout.LayoutParams(-1, dp(92)).apply { topMargin = dp(14) })
        root.addView(sportLabel("Motor oder Unterboden lange drücken: die Leiste blinkt weiß, damit du siehst, welche es ist", 15f, Sport.OFF, exo()),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })

        // Farben: feste Töne, Weißtöne und Regenbogen für jede Farbe
        section(root, "FARBE")
        val colors = GLOW_COLORS
        val cr = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        for (c in colors) {
            val cv = View(this)
            colorViews += c to cv
            cr.addView(cv.apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFF000000.toInt() or c); setStroke(dp(2), 0x40FFFFFF) }
                isClickable = true
                setOnClickListener { lastColor = c; altActive = false; cmd(z("color ${rgb(c)}")) }
            }, LinearLayout.LayoutParams(dp(68), dp(68)).apply { setMargins(dp(7), 0, dp(7), 0) })
        }
        root.addView(cr, LinearLayout.LayoutParams(-1, dp(80)))
        hue = HueBar(this) { c, final ->
            lastColor = c; altActive = false
            h.removeCallbacksAndMessages("hue")
            if (final) cmd(z("color ${rgb(c)}")) else h.postAtTime({ cmd(z("color ${rgb(c)}"), false) }, "hue", android.os.SystemClock.uptimeMillis() + 120)
        }
        root.addView(hue, LinearLayout.LayoutParams(-1, dp(64)).apply { topMargin = dp(10) })

        brBar = slider(root, "Helligkeit", 100) { z("bright $it") }

        // Effekte der Steuergeräte (0x80 + n) und das Wechselspiel der App
        section(root, "EFFEKT")
        val effects = glowEffects({ z(it) }, { lastColor }, { altMs() })
        val fxRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        effects.forEachIndexed { i, (name, m) ->
            val b = sportButton(name, 16f) { altActive = i == effects.size - 1; cmd(m()) }
            fxViews += b
            fxRow.addView(b, LinearLayout.LayoutParams(dp(176), -1).apply { if (i < effects.size - 1) rightMargin = dp(12) })
        }
        root.addView(android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(fxRow) },
            LinearLayout.LayoutParams(-1, dp(78)))
        spBar = slider(root, "Tempo", 50) { if (altActive) "alt ${rgb(lastColor)} ${rgb(complement(lastColor))} ${altMs(it)}" else if (curMode >= 100) "speed $it" else z("speed $it") }

        // Speicherplätze: drei feste, fünf eigene (antippen = laden, lange drücken = aktuellen Stand speichern)
        section(root, "SPEICHER  ·  eigene Plätze lange drücken zum Speichern")
        val presets = listOf("ROT PULS" to "on;mode 11;speed 40", "BLAU PULS" to "on;mode 13;speed 40", "WEISS STROBO" to "on;mode 28;speed 100")
        val pv = mutableListOf<View>()
        for ((name, c) in presets) pv += sportButton(name, 15f) { altActive = false; cmd(c) }
        for (i in 0 until 5) {
            val b = sportButton("PLATZ ${i + 1}", 15f) { altActive = false; cmd("fav $i") }
            b.setOnLongClickListener { cmd("fav save $i") { r -> showFavs(r); toast("Platz ${i + 1} gespeichert") }; true }
            favViews += b; pv += b
        }
        row(root, 72, pv, 10)

        // Schlaf-Timer
        section(root, "SCHLAF-TIMER")
        sleepBtn = sportButton("SCHLAF-TIMER AUS", 18f) {
            val cur = opts["schlaf"]?.toIntOrNull() ?: 0
            val next = when { cur == 0 -> 15; cur <= 15 -> 30; cur <= 30 -> 60; else -> 0 }
            cmd("sleep $next") { cmd("opts") { r -> showOpts(r) } }
        }
        row(root, 72, listOf(sleepBtn, View(this), View(this)), 10)
        root.addView(sportLabel("Antippen schaltet weiter: 15, 30, 60 Minuten, aus. Danach gehen die Leuchten aus.", 15f, Sport.OFF, exo()),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        setContentView(android.widget.ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(root) })
        setZone(3)
    }

    /** Tempo-Regler 0–100 → Takt des Wechselspiels 2000–200 ms */
    private fun altMs(p: Int = if (::spBar.isInitialized) spBar.progress else 50) = 2000 - p * 18

    private fun setZone(z: Int) {
        zone = z
        zoneViews.forEachIndexed { i, v -> v.mark(i == when (z) { 1 -> 1; 2 -> 2; else -> 0 }) }
        lastState?.let { applyState(it) }
    }
    private fun toast(s: String) = android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show()

    private val ui = Handler(Looper.getMainLooper())
    private var woke = false
    // Solange die Seite offen ist, alle 3 s den Stand abfragen
    private val poll = object : Runnable {
        override fun run() {
            LightLink.send(this@LightActivity, "status") { r ->
                if (r == null && !woke) wakePhone() else if (r != null || !woke) showReply(r)
            }
            ui.postDelayed(this, 3000)
        }
    }

    /** Vigo Licht antwortet nicht: über die Brücke im Hintergrund starten lassen. */
    private fun wakePhone() {
        woke = true
        status.text = "starte Vigo Licht auf dem Handy …"; status.setTextColor(Sport.PALE)
        LightLink.wake(this) { r ->
            if (r == null) { status.text = "Handy nicht erreichbar (Vigo-Connector an?)"; status.setTextColor(0xFFFF5A4A.toInt()) }
            else if (!r.startsWith("VIGOLICHT OK")) { status.text = "Start fehlgeschlagen"; status.setTextColor(0xFFFF5A4A.toInt()) }
            else { status.text = "Vigo Licht gestartet, verbinde LEDs …"; ui.postDelayed({ loadExtras() }, 2500) }
        }
    }

    private fun loadExtras() {
        LightLink.send(this, "opts") { r -> showOpts(r) }
        LightLink.send(this, "favs") { r -> showFavs(r) }
    }

    override fun onResume() {
        super.onResume()
        status.text = "verbinde …"
        woke = false
        ui.post(poll)
        loadExtras()
    }

    override fun onPause() { super.onPause(); ui.removeCallbacks(poll) }

    private fun cmd(c: String, showStatus: Boolean = true, onReply: ((String?) -> Unit)? = null) =
        LightLink.send(this, c) { r -> if (onReply != null) onReply(r) else if (showStatus) showReply(r) }

    private fun showOpts(r: String?) {
        if (r == null || !r.contains("=")) return
        opts = r.split(",").mapNotNull { it.split("=").takeIf { p -> p.size == 2 }?.let { p -> p[0].trim() to p[1].trim() } }.toMap()
        val s = opts["schlaf"]?.toIntOrNull() ?: 0
        sleepBtn.text = if (s > 0) "SCHLAF: NOCH $s MIN" else "SCHLAF-TIMER AUS"
        sleepBtn.mark(s > 0)
    }

    private fun showFavs(r: String?) {
        if (r == null || !r.contains(";")) return
        val f = r.split(";")
        favViews.forEachIndexed { i, v ->
            val s = f.getOrNull(i + 0)?.takeIf { it.isNotBlank() }
            val c = s?.split(",")?.getOrNull(1)?.toIntOrNull(16)
            v.text = if (s == null) "PLATZ ${i + 1}" else "PLATZ ${i + 1} ●"
            if (c != null) v.setTextColor(0xFF000000.toInt() or c) else v.setTextColor(Col.WHITE)
        }
    }

    private fun showReply(raw: String?) {
        val r = raw?.substringBefore("|")
        raw?.substringAfter("|", "")?.takeIf { it.isNotEmpty() }?.let { applyState(it) }
        if (raw == null) { lastState = null; for (c in listOf(cardA, cardB)) c.show(null, "Handy nicht erreichbar") }
        status.text = r ?: "Handy nicht erreichbar"
        status.setTextColor(if (r == null) 0xFFFF5A4A.toInt() else Sport.GREEN)
    }

    private fun applyState(s: String) {
        val all = LampState.parse(s.trim().split(",")) ?: return
        lastState = s
        val a = LampState.zone(s, "A"); val b = LampState.zone(s, "B")
        cardA.show(a, "Vigo LED auf dem Handy aktualisieren"); cardB.show(b, "Vigo LED auf dem Handy aktualisieren")
        if (a == null || b == null) {   // ältere Handy-App: nur ein gemeinsamer Stand
            if (zone != 3) return
            lastColor = all.color; curMode = all.mode
            applyStateImpl(all, all.on, !all.on, btnOn, btnOff, colorViews, fxViews, brBar, spBar, touching, altActive)
            return
        }
        // Knöpfe und Regler zeigen die gewählte Leiste, bei „Beide“ nur das, was für beide gilt
        val za = a.second; val zb = b.second
        altActive = za.mode == LampState.ALT
        val sel = when (zone) { 1 -> za; 2 -> zb; else -> if (za.looksLike(zb)) za else null }
        if (altActive) lastColor = all.color else if (sel != null) lastColor = sel.color
        curMode = sel?.mode ?: -1
        applyStateImpl(sel, sel?.on ?: (za.on && zb.on), sel?.let { !it.on } ?: (!za.on && !zb.on), btnOn, btnOff, colorViews, fxViews, brBar, spBar, touching, altActive)
    }
}

/** Regenbogen-Leiste: jede Farbe frei wählbar (Wischen = live, Loslassen = endgültig). */
class HueBar(ctx: Context, private val pick: (Int, Boolean) -> Unit) : View(ctx) {
    private val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    private val mark = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { style = android.graphics.Paint.Style.STROKE; color = 0xFFFFFFFF.toInt() }
    private var pos = -1f
    private fun colorAt(x: Float): Int {
        val f = (x / width).coerceIn(0f, 1f)
        return android.graphics.Color.HSVToColor(floatArrayOf(f * 360f, 1f, 1f)) and 0xFFFFFF
    }
    override fun onDraw(c: android.graphics.Canvas) {
        val hues = IntArray(13) { android.graphics.Color.HSVToColor(floatArrayOf(it * 30f, 1f, 1f)) }
        p.shader = android.graphics.LinearGradient(0f, 0f, width.toFloat(), 0f, hues, null, android.graphics.Shader.TileMode.CLAMP)
        val r = height / 2f
        c.drawRoundRect(0f, height * 0.15f, width.toFloat(), height * 0.85f, r, r, p)
        if (pos >= 0) { mark.strokeWidth = height * 0.08f; c.drawCircle(pos.coerceIn(r, width - r), height / 2f, height * 0.42f, mark) }
    }
    override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
        parent?.requestDisallowInterceptTouchEvent(true)
        pos = e.x; invalidate()
        when (e.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_MOVE -> pick(colorAt(e.x), false)
            android.view.MotionEvent.ACTION_UP -> pick(colorAt(e.x), true)
        }
        return true
    }
}

/** Markiert die aktuelle Auswahl: Rahmen und rötliche Füllung über dem Knopf. */
internal fun View.mark(sel: Boolean) {
    // Ausgewählt: Knopf rot gefüllt (Farbfilter über dem Kanten-Hintergrund)
    val bg = background
    val ch = bg as? ChamferBg ?: (bg as? android.graphics.drawable.LayerDrawable)?.let { l -> (0 until l.numberOfLayers).map { l.getDrawable(it) }.filterIsInstance<ChamferBg>().firstOrNull() }
    ch?.active = sel; bg?.invalidateSelf()
    invalidate()
}

/** Zeigt einen Zustand auf Knöpfen und Reglern an; null = Motor und Unterboden sind verschieden eingestellt. */
internal fun Context.applyStateImpl(s: LampState?, isOn: Boolean, isOff: Boolean, on: View, off: View, colors: List<Pair<Int, View>>, fx: List<View>, br: SeekBar, sp: SeekBar, touching: Boolean, alt: Boolean) {
    val col = s?.color ?: -1
    val mode = s?.mode ?: -1
    on.mark(isOn); off.mark(isOff)
    val d = resources.displayMetrics.density
    for ((c, v) in colors) {
        val sel = isOn && mode < 0 && !alt && c == col
        (v.background as? GradientDrawable)?.setStroke(((if (sel) 6 else 2) * d).toInt(), if (sel) 0xFFFFFFFF.toInt() else 0x40FFFFFF)
        v.scaleX = if (sel) 1.12f else 1f; v.scaleY = v.scaleX
    }
    val fi = if (alt) fx.size - 1 else when (mode) { 7 -> 0; 8 -> 1; 9 -> 2; 10 -> 3; in 11..17 -> 4; in 22..28 -> 5; 21 -> 6; 18 -> 7; 19 -> 8; 20 -> 9; else -> -1 }
    fx.forEachIndexed { i, v -> v.mark(isOn && i == fi) }
    if (!touching && s != null) { br.progress = s.bright; if (!alt) sp.progress = s.speed }
}
