package com.molloy.licht

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast

/**
 * Lichtsteuerung am Handy – gleich aufgebaut wie die Underglow-Seite am Radio:
 * An/Aus, Leisten, Farben, Regenbogen, Helligkeit, Effekte, Tempo, Speicher, Schlaf-Timer.
 */
class MainActivity : Activity() {
    private object C {
        const val BG = 0xFF0B0B0D.toInt()
        const val RED = 0xFFFF3A24.toInt()
        const val RED_TEXT = 0xFFFF9E92.toInt()
        const val PALE = 0xFFFFD7D0.toInt()
        const val GREEN = 0xFF5DFF8A.toInt()
        const val OFF = 0xFF8A6A66.toInt()
        const val BTN = 0xFF1C1416.toInt()
        const val BTN_EDGE = 0xFF4A2522.toInt()
        const val SEL = 0xFF7A1A12.toInt()
    }

    private val h = Handler(Looper.getMainLooper())
    private lateinit var status: TextView
    private lateinit var lamps: TextView
    private lateinit var btnOn: TextView
    private lateinit var btnOff: TextView
    private lateinit var brBar: SeekBar
    private lateinit var spBar: SeekBar
    private lateinit var sleepBtn: TextView
    private val colorViews = mutableListOf<Pair<Int, View>>()
    private val fxViews = mutableListOf<TextView>()
    private val syncViews = mutableListOf<TextView>()
    private val zoneViews = mutableListOf<TextView>()
    private val favViews = mutableListOf<TextView>()
    private var lastColor = 0xFF0000
    private var zone = 3
    private var altActive = false
    private var touching = false
    private var sleepMin = 0
    private var tickN = 0

    private val orbitron by lazy { resources.getFont(R.font.orbitron_bold) }
    private val exoBold by lazy { resources.getFont(R.font.exo2_semibold) }
    private val exo by lazy { resources.getFont(R.font.exo2_regular) }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private val tick = object : Runnable {
        override fun run() {
            val s = LightService.instance
            val n = LightService.devices.values.count { it.connected }
            status.text = if (s == null) "Dienst aus – tippe einen Knopf" else LightService.status
            status.setTextColor(if (s != null && n > 0) C.GREEN else if (s == null) C.OFF else C.PALE)
            lamps.text = LightService.devices.values.sortedBy { it.address }.mapIndexed { i, l ->
                "Leiste ${if (i == 1) "B" else "A"}: ${if (l.connected) "verbunden" else if (l.connecting) "verbinde …" else "getrennt"}"
            }.joinToString("   ·   ").ifEmpty { "noch keine Leiste gefunden" } +
                (s?.lastError?.takeIf { it.isNotEmpty() && n < 2 }?.let { "\nLetzter Fehler: $it" } ?: "")
            showState()
            if (s != null && tickN++ % 5 == 0) showSleep(s.command("opts"))
            h.postDelayed(this, 700)
        }
    }

    // ---------- Bausteine ----------
    private fun label(t: String, size: Float, c: Int, tf: Typeface) = TextView(this).apply {
        text = t; textSize = size; setTextColor(c); typeface = tf
    }

    private fun btnBg(sel: Boolean) = GradientDrawable().apply {
        cornerRadius = dp(10).toFloat(); setColor(if (sel) C.SEL else C.BTN); setStroke(dp(if (sel) 2 else 1), if (sel) C.RED else C.BTN_EDGE)
    }

    private fun button(t: String, size: Float = 15f, f: () -> Unit) = label(t, size, C.PALE, orbitron).apply {
        gravity = Gravity.CENTER; background = btnBg(false); setPadding(dp(6), 0, dp(6), 0)
        isClickable = true
        setOnClickListener { flash(this); f() }
    }

    /** Kurze Bestätigung beim Antippen. */
    private fun flash(v: View) { v.alpha = 0.45f; v.animate().alpha(1f).setDuration(250).start() }

    private fun TextView.mark(sel: Boolean) { background = btnBg(sel) }

    private fun section(root: LinearLayout, t: String) = root.addView(label(t, 13f, C.RED_TEXT, orbitron),
        LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(20); bottomMargin = dp(8) })

    private fun note(root: LinearLayout, t: String) = root.addView(label(t, 13f, C.OFF, exo),
        LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })

    /** Knöpfe in Reihen zu je [cols] Stück. */
    private fun grid(root: LinearLayout, views: List<View>, cols: Int, hgt: Int = 52) {
        for (start in views.indices step cols) {
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (i in 0 until cols) {
                val v = views.getOrNull(start + i) ?: View(this)
                r.addView(v, LinearLayout.LayoutParams(0, -1, 1f).apply { if (i < cols - 1) rightMargin = dp(8) })
            }
            root.addView(r, LinearLayout.LayoutParams(-1, dp(hgt)).apply { bottomMargin = dp(8) })
        }
    }

    private fun slider(root: LinearLayout, name: String, start: Int, send: (Int) -> String): SeekBar {
        val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        r.addView(label(name, 16f, C.PALE, exoBold), LinearLayout.LayoutParams(dp(96), -2))
        val bar = SeekBar(this).apply {
            max = 100; progress = start
            progressTintList = android.content.res.ColorStateList.valueOf(C.RED)
            thumbTintList = android.content.res.ColorStateList.valueOf(C.PALE)
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(C.BTN_EDGE)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                    if (fromUser) { h.removeCallbacksAndMessages(name); h.postAtTime({ send(send(p)) }, name, android.os.SystemClock.uptimeMillis() + 150) }
                }
                override fun onStartTrackingTouch(s: SeekBar) { touching = true }
                override fun onStopTrackingTouch(s: SeekBar) { touching = false; send(send(s.progress)) }
            })
        }
        r.addView(bar, LinearLayout.LayoutParams(0, dp(48), 1f))
        root.addView(r, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        return bar
    }

    private fun z(c: String) = when (zone) { 1 -> "a:$c"; 2 -> "b:$c"; else -> c }
    private fun rgb(c: Int) = "${c shr 16 and 255} ${c shr 8 and 255} ${c and 255}"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = C.BG; window.navigationBarColor = C.BG
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(22), dp(16), dp(32)) }

        root.addView(label("UNDERGLOW", 26f, C.RED, orbitron))
        status = label("…", 15f, C.PALE, exoBold).apply { setPadding(0, dp(4), 0, 0) }
        root.addView(status)
        lamps = label("", 13f, C.OFF, exo).apply { setPadding(0, dp(2), 0, dp(6)) }
        root.addView(lamps)
        grid(root, listOf(
            button("NEU SUCHEN", 12f) { LightService.instance?.rescan() ?: start() },
            button("DIENST AUS", 12f) { stopService(Intent(this, LightService::class.java)) }), 2, 40)

        // An / Aus und Leisten
        btnOn = button("AN", 22f) { send(z("on")) }
        btnOff = button("AUS", 22f) { send(z("off")) }
        grid(root, listOf(btnOn, btnOff), 2, 64)
        val zAll = button("BEIDE", 13f) { setZone(3) }
        val zA = button("LEISTE A", 13f) { setZone(1) }.apply { setOnLongClickListener { send("blink a"); toast("Leiste A blinkt weiß"); true } }
        val zB = button("LEISTE B", 13f) { setZone(2) }.apply { setOnLongClickListener { send("blink b"); toast("Leiste B blinkt weiß"); true } }
        zoneViews += listOf(zAll, zA, zB)
        grid(root, zoneViews, 3, 48)
        note(root, "Leiste A oder B lange drücken: sie blinkt weiß, damit du siehst, welche es ist.")

        // Farben
        section(root, "FARBE")
        val colors = listOf(0xFF0000, 0xFF4000, 0xFF9000, 0xFFE000, 0x00FF00, 0x00FFA0, 0x00FFFF, 0x0060FF, 0x0000FF, 0x7000FF, 0xFF00C0, 0xFFB060, 0xFFFFFF)
        for (rowStart in colors.indices step 7) {
            val cr = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
            for (c in colors.drop(rowStart).take(7)) {
                val cv = View(this)
                colorViews += c to cv
                cr.addView(cv.apply {
                    background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFF000000.toInt() or c); setStroke(dp(2), 0x40FFFFFF) }
                    isClickable = true
                    setOnClickListener { flash(this); lastColor = c; altActive = false; send(z("color ${rgb(c)}")) }
                }, LinearLayout.LayoutParams(dp(40), dp(40)).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) })
            }
            root.addView(cr, LinearLayout.LayoutParams(-1, -2))
        }
        root.addView(HueBar(this) { c, final ->
            lastColor = c; altActive = false
            h.removeCallbacksAndMessages("hue")
            if (final) send(z("color ${rgb(c)}")) else h.postAtTime({ send(z("color ${rgb(c)}")) }, "hue", android.os.SystemClock.uptimeMillis() + 120)
        }, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(10) })
        brBar = slider(root, "Helligkeit", 100) { z("bright $it") }

        // Effekte
        section(root, "EFFEKT")
        val effects: List<Pair<String, () -> String>> = listOf(
            "SPRUNG 3" to { z("mode 7") }, "SPRUNG 7" to { z("mode 8") },
            "FLIESSEND 3" to { z("mode 9") }, "FLIESSEND 7" to { z("mode 10") },
            "PULSIEREN" to { z("mode ${11 + basic(lastColor)}") }, "BLITZEN" to { z("mode ${22 + basic(lastColor)}") },
            "BLITZEN BUNT" to { z("mode 21") }, "ROT ↔ GRÜN" to { z("mode 18") },
            "ROT ↔ BLAU" to { z("mode 19") }, "GRÜN ↔ BLAU" to { z("mode 20") },
            "WECHSELSPIEL A/B" to { "alt ${rgb(lastColor)} ${rgb(complement(lastColor))} ${altMs()}" })
        effects.forEachIndexed { i, (name, m) -> fxViews += button(name, 12f) { altActive = i == effects.size - 1; send(m()) } }
        grid(root, fxViews, 2, 48)
        note(root, "Pulsieren und Blitzen nehmen die gewählte Farbe. Wechselspiel: beide Leisten tauschen Farbe und Gegenfarbe.")
        // Synchron: das Handy rechnet den Effekt und schickt ihn an beide Leisten gleichzeitig
        section(root, "SYNCHRON · BEIDE IM GLEICHTAKT")
        listOf("PULSIEREN", "SPRUNG 3", "SPRUNG 7", "FLIESSEND 3", "FLIESSEND 7", "BLITZEN", "BLITZEN BUNT").forEachIndexed { i, name ->
            syncViews += button(name, 12f) { altActive = false; send("sync $i ${rgb(lastColor)}") }
        }
        grid(root, syncViews, 2, 48)
        note(root, "Gilt immer für beide Leisten, sie laufen damit genau gleich. Pulsieren und Blitzen nehmen die gewählte Farbe.")
        spBar = slider(root, "Tempo", 50) { if (altActive) "alt ${rgb(lastColor)} ${rgb(complement(lastColor))} ${altMs(it)}" else if (LightService.stMode >= 100) "speed $it" else z("speed $it") }

        // Speicher
        section(root, "SPEICHER")
        val presets = listOf("ROT PULS" to "on;mode 11;speed 40", "BLAU PULS" to "on;mode 13;speed 40", "WEISS STROBO" to "on;mode 28;speed 100")
        grid(root, presets.map { (name, c) -> button(name, 12f) { altActive = false; send(c) } }, 3, 48)
        for (i in 0 until 5) {
            val b = button("PLATZ ${i + 1}", 12f) { altActive = false; send("fav $i") }
            b.setOnLongClickListener { flash(b); send("fav save $i"); toast("Platz ${i + 1} gespeichert"); true }
            favViews += b
        }
        grid(root, favViews, 3, 48)
        note(root, "Eigene Plätze lange drücken: der aktuelle Stand wird gespeichert. Gilt auch am Radio.")

        // Schlaf-Timer
        section(root, "SCHLAF-TIMER")
        sleepBtn = button("SCHLAF-TIMER AUS", 13f) {
            val next = when { sleepMin == 0 -> 15; sleepMin <= 15 -> 30; sleepMin <= 30 -> 60; else -> 0 }
            send("sleep $next"); LightService.instance?.let { showSleep(it.command("opts")) }
        }
        grid(root, listOf(sleepBtn), 1, 48)
        note(root, "Antippen schaltet weiter: 15, 30, 60 Minuten, aus. Danach gehen die Leuchten aus.")

        section(root, "HINWEIS")
        note(root, "Das Radio steuert die Leuchten über dieses Handy (Hotspot oder gleiches WLAN). " +
            "Lotus Lantern nicht gleichzeitig öffnen: die Leuchten lassen nur eine Verbindung zu.")

        setContentView(ScrollView(this).apply { setBackgroundColor(C.BG); isVerticalScrollBarEnabled = false; addView(root) })
        setZone(3)
        askPermissions()
    }

    // ---------- Anzeige ----------
    private fun setZone(z: Int) { zone = z; zoneViews.forEachIndexed { i, v -> v.mark(i == when (z) { 1 -> 1; 2 -> 2; else -> 0 }) } }

    private fun showState() {
        val isOn = LightService.stOn == 1
        val col = LightService.stColor; val mode = LightService.stMode
        if (zone == 3) lastColor = col
        btnOn.mark(isOn); btnOff.mark(!isOn)
        for ((c, v) in colorViews) {
            val sel = isOn && mode < 0 && !altActive && c == col
            (v.background as? GradientDrawable)?.setStroke(dp(if (sel) 4 else 2), if (sel) Color.WHITE else 0x40FFFFFF)
            v.scaleX = if (sel) 1.15f else 1f; v.scaleY = v.scaleX
        }
        val fi = if (altActive) fxViews.size - 1 else when (mode) { 7 -> 0; 8 -> 1; 9 -> 2; 10 -> 3; in 11..17 -> 4; in 22..28 -> 5; 21 -> 6; 18 -> 7; 19 -> 8; 20 -> 9; else -> -1 }
        fxViews.forEachIndexed { i, v -> v.mark(isOn && i == fi) }
        syncViews.forEachIndexed { i, v -> v.mark(isOn && mode == 100 + i) }
        if (!touching) { brBar.progress = LightService.stBright; if (!altActive) spBar.progress = LightService.stSpeed }
    }

    private fun showSleep(r: String?) {
        sleepMin = r?.substringAfter("schlaf=", "")?.trim()?.toIntOrNull() ?: 0
        sleepBtn.text = if (sleepMin > 0) "SCHLAF: NOCH $sleepMin MIN" else "SCHLAF-TIMER AUS"
        sleepBtn.mark(sleepMin > 0)
    }

    private fun showFavs() {
        val r = LightService.instance?.command("favs")?.removePrefix("OK ") ?: return
        val f = r.split(";")
        favViews.forEachIndexed { i, v ->
            val s = f.getOrNull(i)?.takeIf { it.isNotBlank() }
            val c = s?.split(",")?.getOrNull(1)?.toIntOrNull(16)
            v.text = if (s == null) "PLATZ ${i + 1}" else "PLATZ ${i + 1} ●"
            v.setTextColor(if (c != null) 0xFF000000.toInt() or c else C.PALE)
        }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    // ---------- Hilfen ----------
    /** Nächste der 7 Grundfarben der Steuergeräte: 0 Rot, 1 Grün, 2 Blau, 3 Gelb, 4 Cyan, 5 Magenta, 6 Weiß */
    private fun basic(c: Int): Int {
        val base = intArrayOf(0xFF0000, 0x00FF00, 0x0000FF, 0xFFFF00, 0x00FFFF, 0xFF00FF, 0xFFFFFF)
        fun d(a: Int, b: Int): Int {
            val dr = (a shr 16 and 255) - (b shr 16 and 255); val dg = (a shr 8 and 255) - (b shr 8 and 255); val db = (a and 255) - (b and 255)
            return dr * dr + dg * dg + db * db
        }
        return base.indices.minByOrNull { d(c, base[it]) } ?: 0
    }

    private fun complement(c: Int): Int {
        val hsv = FloatArray(3); Color.colorToHSV(0xFF000000.toInt() or c, hsv)
        hsv[0] = (hsv[0] + 180f) % 360f; if (hsv[1] < 0.2f) { hsv[0] = 0f; hsv[1] = 1f }
        return Color.HSVToColor(hsv) and 0xFFFFFF
    }

    /** Tempo-Regler 0–100 → Takt des Wechselspiels 2000–200 ms */
    private fun altMs(p: Int = if (::spBar.isInitialized) spBar.progress else 50) = 2000 - p * 18

    // ---------- Dienst ----------
    private fun send(cmd: String) {
        val s = LightService.instance
        if (s == null) { start(); h.postDelayed({ LightService.instance?.command(cmd); showFavs() }, 3000) }
        else { s.command(cmd); if (cmd.startsWith("fav save")) showFavs() }
    }

    private fun start() {
        if (!hasPerms()) { askPermissions(); return }
        startForegroundService(Intent(this, LightService::class.java))
    }

    private fun perms(): Array<String> = if (Build.VERSION.SDK_INT >= 31)
        arrayOf("android.permission.BLUETOOTH_SCAN", "android.permission.BLUETOOTH_CONNECT") +
            (if (Build.VERSION.SDK_INT >= 33) arrayOf("android.permission.POST_NOTIFICATIONS") else emptyArray())
    else arrayOf("android.permission.ACCESS_FINE_LOCATION")

    private fun hasPerms() = perms().filter { !it.endsWith("NOTIFICATIONS") }
        .all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    private fun askPermissions() { if (!hasPerms()) requestPermissions(perms(), 1) else start() }

    override fun onRequestPermissionsResult(rc: Int, p: Array<out String>, r: IntArray) { if (hasPerms()) start() }

    override fun onResume() {
        super.onResume(); h.post(tick)
        h.postDelayed({ showFavs() }, 1500)
    }
    override fun onPause() { super.onPause(); h.removeCallbacks(tick) }
}

/** Regenbogen-Leiste: jede Farbe frei wählbar (Wischen = live, Loslassen = endgültig). */
class HueBar(ctx: Context, private val pick: (Int, Boolean) -> Unit) : View(ctx) {
    private val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    private val ring = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { style = android.graphics.Paint.Style.STROKE; color = Color.WHITE }
    private var pos = -1f
    private fun colorAt(x: Float) = Color.HSVToColor(floatArrayOf((x / width).coerceIn(0f, 1f) * 360f, 1f, 1f)) and 0xFFFFFF
    override fun onDraw(c: android.graphics.Canvas) {
        val hues = IntArray(13) { Color.HSVToColor(floatArrayOf(it * 30f, 1f, 1f)) }
        p.shader = android.graphics.LinearGradient(0f, 0f, width.toFloat(), 0f, hues, null, android.graphics.Shader.TileMode.CLAMP)
        val r = height / 2f
        c.drawRoundRect(0f, height * 0.15f, width.toFloat(), height * 0.85f, r, r, p)
        if (pos >= 0) { ring.strokeWidth = height * 0.08f; c.drawCircle(pos.coerceIn(r, width - r), height / 2f, height * 0.42f, ring) }
    }
    override fun onTouchEvent(e: MotionEvent): Boolean {
        parent?.requestDisallowInterceptTouchEvent(true)
        pos = e.x; invalidate()
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> pick(colorAt(e.x), false)
            MotionEvent.ACTION_UP -> pick(colorAt(e.x), true)
        }
        return true
    }
}
