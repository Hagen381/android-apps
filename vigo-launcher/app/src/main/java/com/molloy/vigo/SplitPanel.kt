package com.molloy.vigo

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** Was die rechte Splitscreen-Hälfte von der Mirror-Seite braucht. */
interface SplitHost {
    fun splitTab(i: Int)
    fun splitGrow()
    fun splitApps()
    fun splitZiel(nr: Int)
    fun splitDetail(key: String)
}

/**
 * Rechte Hälfte des Splitscreens: Start, Tacho, Motor, Musik oder Glow, unten die Auswahl.
 * Jede Auswahl hat eine eigene Anordnung für ein Drittel, die Hälfte und zwei Drittel ([size] 0, 1, 2).
 * Abgefragt wird nur zwischen [start] und [stop] und nur, was die gezeigte Auswahl braucht.
 */
class SplitPanel(private val a: Activity, private val host: SplitHost, private val size: Int, private val tab: Int) : FrameLayout(a) {
    companion object {
        /** Breite dieser Hälfte, Breite des Handybilds (durch 8 teilbar) und der Trennlinie. */
        val WIDTHS = intArrayOf(392, 592, 792)
        val NAVI = intArrayOf(792, 592, 392)
        const val LINE = 8
        /** Glow: 3 = beide Leisten, 1 = Motor, 2 = Unterboden */
        private var zone = 3
    }

    private val w = WIDTHS[size]
    private val h = Handler(Looper.getMainLooper())
    private var running = false
    private var sec = 0
    private val gps = GpsFeed(a) { fromGps() }
    /** Offene Detailseite, wird hier mitversorgt. */
    var detail: DetailPage? = null

    private fun put(v: View, x: Int, y: Int, w: Int, h: Int) =
        addView(v, LayoutParams(if (w < 0) w else a.dp(w), if (h < 0) h else a.dp(h)).apply { leftMargin = a.dp(x); topMargin = a.dp(y) })
    private fun txt(s: String, sp: Float, color: Int, x: Int, y: Int, w: Int, center: Boolean = true, num: Boolean = false): TextView =
        a.sportLabel(s, sp, color, if (num) a.orbitron(true) else a.exo(true)).also { if (center) it.gravity = Gravity.CENTER; put(it, x, y, w, -2) }

    /** Knopf aus Symbol und Text. */
    private class Tile(ctx: Context, icon: Int, s: String, sp: Float, onClick: () -> Unit) : LinearLayout(ctx) {
        val ic = ctx.icon(icon, Sport.RED, 28)
        val tx = ctx.sportLabel(s, sp, Col.WHITE, ctx.exo(true)).apply { setPadding(ctx.dp(10), 0, 0, 0) }
        init {
            orientation = HORIZONTAL; gravity = Gravity.CENTER
            background = ctx.withRipple(ChamferBg(ctx, 14f, false)); isClickable = true; setOnClickListener { onClick() }
            addView(ic); addView(tx)
        }
    }

    // Start
    private var clock: TextView? = null
    private var date: TextView? = null
    private var card: MusicCard? = null
    private var speedTx: TextView? = null
    private var glowTx: TextView? = null
    // Musik
    private var head: Tile? = null
    private var cover: ImageView? = null
    private lateinit var title: TextView
    private lateinit var artist: TextView
    private var album: TextView? = null
    private lateinit var bar: ProgressLine
    private lateinit var tPos: TextView
    private lateinit var tDur: TextView
    private lateinit var play: ImageView
    // Tacho, Motor
    private var tacho: SplitTachoPage? = null
    private var motor: SplitMotorPage? = null

    private fun buildTabs() {
        val g = 8; val b = (w - 24 - g * 4) / 5
        listOf(R.drawable.ic_home to "Start", R.drawable.ic_speed to "Tacho", R.drawable.ic_tune to "Motor", R.drawable.ic_music to "Musik", R.drawable.ic_light to "Glow").forEachIndexed { i, (ic, s) ->
            val on = i == tab
            put(LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                background = a.withRipple(ChamferBg(a, 12f, false)); mark(on)
                contentDescription = s; isClickable = true; setOnClickListener { if (!on) host.splitTab(i) }
                addView(a.icon(ic, if (on) Col.WHITE else Sport.RED, 30))
                addView(a.sportLabel(s, if (size == 0) 14f else 16f, Col.WHITE, a.exo(true)).apply { setPadding(0, a.dp(5), 0, 0) }, LinearLayout.LayoutParams(-2, -2))
            }, 12 + i * (b + g), 630, b, 78)
        }
    }

    // ---------- Start ----------

    private fun buildStart() {
        val x2 = intArrayOf(208, 308, 408)[size]; val half = intArrayOf(172, 272, 372)[size]
        clock = txt("00:00", floatArrayOf(84f, 96f, 112f)[size], Col.WHITE, 14, intArrayOf(20, 26, 24)[size], intArrayOf(364, 400, 536)[size], num = true)
            .apply { setShadowLayer(a.dpf(16f), 0f, 0f, tc(0xFFFF2A14.toInt())) }
        date = txt("", floatArrayOf(20f, 21f, 23f)[size], Sport.RED_TEXT, 14, intArrayOf(124, 148, 160)[size], intArrayOf(364, 400, 536)[size])
        val gym = Tile(a, R.drawable.ic_gym, "Gym", 20f) { host.splitZiel(1) }; val home = Tile(a, R.drawable.ic_home, "Zu Hause", 20f) { host.splitZiel(2) }
        when (size) {
            0 -> { put(gym, 24, 166, 172, 60); put(home, 208, 166, 172, 60) }
            1 -> { put(gym, 424, 30, 156, 56); put(home, 424, 98, 156, 56) }
            else -> { put(gym, 556, 30, 224, 66); put(home, 556, 110, 224, 66) }
        }
        val m = MusicCard(a, size == 0) { host.splitTab(3) }; card = m
        put(m, 24, intArrayOf(242, 200, 210)[size], w - 36, if (size == 0) 196 else 150)
        val y1 = intArrayOf(454, 370, 380)[size]; val h1 = intArrayOf(74, 112, 108)[size]
        val y2 = intArrayOf(540, 498, 504)[size]; val h2 = intArrayOf(74, 112, 108)[size]
        val big = size > 0
        val sp = Tile(a, R.drawable.ic_speed, "0", if (big) 38f else 30f) { host.splitTab(1) }
        sp.tx.typeface = a.orbitron(true); speedTx = sp.tx
        sp.addView(a.sportLabel("km/h", 16f, Sport.RED_TEXT, a.exo(true)).apply { setPadding(a.dp(6), 0, 0, 0) })
        val gl = Tile(a, R.drawable.ic_light, "Glow", if (big) 22f else 18f) { host.splitTab(4) }; glowTx = gl.tx
        val hd = headTile(if (big) 22f else 18f); val mi = Tile(a, R.drawable.ic_cast, if (big) "Mirror-Apps" else "Apps", if (big) 22f else 18f) { host.splitApps() }
        put(sp, 24, y1, half, h1); put(gl, x2, y1, half, h1); put(hd, 24, y2, half, h2); put(mi, x2, y2, half, h2)
    }
    private fun showClock() {
        val now = Date()
        clock?.text = SimpleDateFormat("HH:mm", Locale.GERMANY).format(now)
        val d = SimpleDateFormat(if (size == 0) "EE d. MMM" else if (size == 1) "EEEE, d. MMM" else "EEEE, d. MMMM", Locale.GERMANY).format(now).uppercase(Locale.GERMANY)
        date?.text = d + (Weather.now()?.let { "   $it °C" } ?: "")
    }
    private fun showSpeed() { speedTx?.text = "${gps.speed.roundToInt()}" }

    private fun headTile(sp: Float) = Tile(a, R.drawable.ic_car, "Auto", sp) { head?.tx?.text = "…"; AudioSwitch.toggle(a) }.also { head = it }
    private val onAudio: () -> Unit = { val (i, t, on) = AudioSwitch.look(); head?.let { it.ic.setImageResource(i); it.ic.setColorFilter(if (on) Sport.RED else Sport.OFF); it.tx.text = t } }

    // ---------- Tacho und Motor ----------

    private fun buildTacho() {
        val p = SplitTachoPage(a, size); tacho = p; addView(p, LayoutParams(-1, -1))
        p.taps { d, key, s -> a.dialTap(this, d, s) { host.splitDetail(key) } }
        for (z in p.cells) a.tapBox(this, z.x.toInt() + 2, z.y.toInt() - 6, z.w.toInt() - 4, 72, z.title) { host.splitDetail(z.key) }
    }
    private fun buildMotor() {
        val p = SplitMotorPage(a, size); motor = p; addView(p, LayoutParams(-1, -1))
        p.taps { d, key, s -> a.dialTap(this, d, s) { host.splitDetail(key) } }
        val c = p.codes
        a.tapBox(this, c[0], c[1], c[2], c[3], "Fehlercodes") { a.startActivity(Intent(a, FaultActivity::class.java)) }
        p.corr?.let { z -> a.tapBox(this, z[0], z[1], z[2], z[3], "Einspritzkorrektur") { host.splitDetail("zyl${p.worst()}") } }
    }
    private fun fromGps() {
        showSpeed()
        tacho?.let { it.value("speed", gps.speed); it.value("slope", gps.slopePct.toFloat()); it.slope = gps.slopeText; it.alt = gps.altText; it.trip = SpeedLog.now.meters }
        if (detail?.def?.key == "speed") detail?.value("speed", gps.speed)
    }
    fun refreshDetail() { detail?.let { gps.fill(it); it.refresh() } }

    // ---------- Musik ----------

    private fun buildMusic() {
        txt("MUSIK", floatArrayOf(25f, 28f, 30f)[size], Col.WHITE, 36, 24, 200, false, true).apply { letterSpacing = 0.06f; setShadowLayer(a.dpf(14f), 0f, 0f, tc(0xFFFF2A14.toInt())) }
        put(headTile(18f), intArrayOf(204, 392, 586)[size], 14, intArrayOf(176, 188, 194)[size], if (size == 2) 52 else 48)
        val s = intArrayOf(240, 270, 328)[size]; val cx = if (size == 2) 24 else (w - s) / 2; val cy = intArrayOf(84, 82, 122)[size]
        val im = ImageView(a).apply { setBackgroundColor(Col.COVER) }; cover = im
        put(FrameLayout(a).apply { background = ChamferBg(a, 22f, false); val q = a.dp(10); setPadding(q, q, q, q); addView(im, LayoutParams(-1, -1)) }, cx, cy, s, s)
        val x = intArrayOf(26, 26, 376)[size]; val tw = intArrayOf(350, 540, 404)[size]; val mid = size != 2
        title = txt("", floatArrayOf(30f, 36f, 42f)[size], Col.WHITE, x, intArrayOf(338, 368, 160)[size], tw, mid)
        artist = txt("", floatArrayOf(22f, 24f, 28f)[size], Sport.RED_TEXT, x, intArrayOf(384, 418, 222)[size], tw, mid)
        if (size == 2) album = txt("", 22f, Sport.OFF, x, 268, tw, false)
        val by = intArrayOf(432, 466, 340)[size]; val bx = intArrayOf(36, 60, 376)[size]; val bw = intArrayOf(330, 472, 404)[size]
        bar = ProgressLine(a, 7).apply { trackColor = tc(0x33FF3A24); fillColor = Sport.RED }; put(bar, bx, by, bw, -2)
        tPos = txt("", 17f, Sport.PALE, bx, by + 14, 120, false, true); tDur = txt("", 17f, Sport.PALE, bx + bw - 120, by + 14, 120, false, true).apply { gravity = Gravity.END }
        val kw = intArrayOf(108, 120, 170)[size]; val g = intArrayOf(16, 22, 30)[size]; val ky = intArrayOf(492, 514, 482)[size]; val kh = intArrayOf(112, 102, 124)[size]
        val kx = (w - 3 * kw - 2 * g) / 2
        fun key(i: Int, res: Int, ic: Int, f: () -> Unit) = ImageView(a).apply {
            setImageResource(res); setColorFilter(Col.WHITE); scaleType = ImageView.ScaleType.FIT_CENTER
            val q = a.dp((kh - ic) / 2); setPadding(0, q, 0, q)
            background = a.withRipple(ChamferBg(a, 18f, false)); isClickable = true; setOnClickListener { f() }
        }.also { put(it, kx + i * (kw + g), ky, kw, kh) }
        key(0, R.drawable.ic_prev, 50) { MediaHub.prev(a) }
        play = key(1, R.drawable.ic_pause, 62) { MediaHub.playPause(a) }
        key(2, R.drawable.ic_next, 50) { MediaHub.next(a) }
    }
    private val onMedia: () -> Unit = { card?.refresh(); if (cover != null) showMusic() }
    private fun showMusic() {
        val t = MediaHub.track; val none = t.title.isBlank()
        title.text = if (none) "Keine Musik" else t.title
        artist.text = if (!none) t.artist else if (MediaHub.listenerConnected) "Spiel auf dem Handy etwas ab" else "Musikzugriff erlauben"
        album?.text = if (none) "" else t.album
        val c = cover ?: return; val art = MediaHub.art
        if (art != null) { c.setImageBitmap(art); c.clearColorFilter(); c.setPadding(0, 0, 0, 0); c.scaleType = ImageView.ScaleType.CENTER_CROP }
        else { c.setImageResource(R.drawable.ic_disc); c.setColorFilter(Sport.RED); val q = a.dp(70); c.setPadding(q, q, q, q); c.scaleType = ImageView.ScaleType.FIT_CENTER }
        play.setImageResource(if (MediaHub.playing) R.drawable.ic_pause else R.drawable.ic_play)
        showProgress()
    }
    private fun showProgress() {
        card?.refreshProgress()
        if (cover == null) return
        val d = MediaHub.track.duration; val p = MediaHub.currentPosition().coerceAtMost(if (d > 0) d else Long.MAX_VALUE)
        bar.fraction = if (d > 0) p.toFloat() / d else 0f
        tPos.text = if (d > 0) fmtTime(p) else ""; tDur.text = if (d > 0) fmtTime(d) else ""
    }

    // ---------- Glow ----------

    private lateinit var btnOn: View
    private lateinit var btnOff: View
    private lateinit var brBar: SeekBar
    private lateinit var spBar: SeekBar
    private val zoneViews = mutableListOf<View>()
    private val colorViews = mutableListOf<Pair<Int, View>>()
    private val fxViews = mutableListOf<View>()
    private val lamps = mutableListOf<Pair<LampDot, TextView>>()
    private var lastColor = 0xFF0000
    private var curMode = -1
    private var altActive = false
    private var touching = false
    private var lastState: String? = null
    private var woke = false

    private fun z(c: String) = when (zone) { 1 -> "a:$c"; 2 -> "b:$c"; else -> c }
    private fun altMs(p: Int = spBar.progress) = 2000 - p * 18
    private fun cmd(c: String, show: Boolean = true) = LightLink.send(a, c) { r -> if (show && running) showGlow(r) }

    private fun buildGlow() {
        fun b(s: String, x: Int, y: Int, w: Int, h: Int, sp: Float = 16f, f: () -> Unit) = a.sportButton(s, sp) { f() }.also { it.setPadding(0, 0, 0, 0); put(it, x, y, w, h) }
        val x2 = intArrayOf(208, 312, 410)[size]; val half = intArrayOf(172, 268, 370)[size]
        if (size == 2) { btnOn = b("AN", 24, 16, 176, 76, 24f) { cmd(z("on")) }; btnOff = b("AUS", 212, 16, 176, 76, 24f) { cmd(z("off")) } }
        else { val hh = if (size == 0) 64 else 72; btnOn = b("AN", 24, 16, half, hh, 24f) { cmd(z("on")) }; btnOff = b("AUS", x2, 16, half, hh, 24f) { cmd(z("off")) } }
        val zs = listOf("BEIDE" to 3, "MOTOR" to 1, "BODEN" to 2)
        zs.forEachIndexed { i, (s, n) ->
            zoneViews += when (size) { 0 -> b(s, 24 + i * 122, 92, 112, 54, 14f) { setZone(n) }; 1 -> b(s, 24 + i * 189, 100, 178, 58) { setZone(n) }; else -> b(s, 410 + i * 126, 16, 118, 76, 15f) { setZone(n) } }
        }
        val ly = intArrayOf(160, 172, 106)[size]
        listOf("Motor" to 24, "Unterboden" to x2).forEachIndexed { i, (s, x) ->
            val dot = LampDot(a); val tx = a.sportLabel("…", 18f, Sport.RED_TEXT, a.exo(true))
            lamps += dot to tx
            put(LinearLayout(a).apply {
                gravity = Gravity.CENTER_VERTICAL; background = a.withRipple(ChamferBg(a, 14f, false)); setPadding(a.dp(14), 0, a.dp(8), 0)
                isClickable = true; setOnClickListener { setZone(i + 1) }
                addView(dot, LinearLayout.LayoutParams(a.dp(36), a.dp(36)))
                addView(LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; addView(a.sportLabel(s, 17f, Col.WHITE, a.exo(true))); addView(tx, LinearLayout.LayoutParams(-1, -2).apply { topMargin = a.dp(3) }) },
                    LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = a.dp(12) })
            }, x, ly, half, 64)
        }
        val cs = when (size) { 0 -> listOf(0, 2, 4, 6, 8, 9, 10, 12).map { GLOW_COLORS[it] }; 1 -> GLOW_COLORS - 0x00FFA0; else -> GLOW_COLORS + 0xFF70B0 }
        val n = intArrayOf(4, 6, 7)[size]; val d = intArrayOf(56, 56, 62)[size]; val cy = intArrayOf(242, 252, 190)[size]; val cw = (w - 32f) / n
        cs.forEachIndexed { i, c ->
            val v = View(a).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFF000000.toInt() or c); setStroke(a.dp(2), 0x40FFFFFF) }
                contentDescription = LampState.colorName(c); isClickable = true; setOnClickListener { lastColor = c; altActive = false; cmd(z("color ${rgbText(c)}")) }
            }
            colorViews += c to v; put(v, (20 + cw * (i % n) + cw / 2 - d / 2).toInt(), cy + i / n * (d + 12), d, d)
        }
        put(HueBar(a) { c, final ->
            lastColor = c; altActive = false; h.removeCallbacksAndMessages("hue")
            if (final) cmd(z("color ${rgbText(c)}")) else h.postAtTime({ cmd(z("color ${rgbText(c)}"), false) }, "hue", SystemClock.uptimeMillis() + 120)
        }, 24, intArrayOf(382, 388, 340)[size], w - 36, 54)
        brBar = slider("Helligkeit", intArrayOf(442, 446, 404)[size], 100) { z("bright $it") }
        val names = when (size) { 0 -> mapOf(4 to "PULS", 3 to "FLIESSEND"); 1 -> mapOf(4 to "PULS", 3 to "FLIESSEND", 1 to "SPRUNG"); else -> mapOf(1 to "SPRUNG", 3 to "FLIESSEND", 4 to "PULS", 5 to "BLITZEN") }
        val eff = glowEffects({ z(it) }, { lastColor }, { altMs() })
        val place = names.keys.toList(); val ew = (w - 36 - 12 * (place.size - 1)) / place.size
        eff.forEachIndexed { i, (_, m) ->
            val s = names[i]
            // Effekte ohne eigenen Knopf bekommen einen Platzhalter, damit die Reihenfolge stimmt
            fxViews += if (s == null) View(a) else b(s, 24 + place.indexOf(i) * (ew + 12), intArrayOf(492, 496, 462)[size], ew, intArrayOf(58, 62, 72)[size]) { altActive = false; cmd(m()) }
        }
        spBar = slider("Tempo", intArrayOf(564, 572, 558)[size], 50) { if (altActive) altCmd(lastColor, altMs(it)) else if (curMode >= 100) "speed $it" else z("speed $it") }
        setZone(zone)
    }
    private fun slider(name: String, y: Int, start: Int, f: (Int) -> String): SeekBar {
        txt(name, 18f, Sport.PALE, 28, y + 13, 96, false)
        return SeekBar(a).apply {
            max = 100; progress = start; sporty()
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, p: Int, user: Boolean) { if (user) { h.removeCallbacksAndMessages(name); h.postAtTime({ cmd(f(p), false) }, name, SystemClock.uptimeMillis() + 150) } }
                override fun onStartTrackingTouch(s: SeekBar) { touching = true }
                override fun onStopTrackingTouch(s: SeekBar) { touching = false; h.removeCallbacksAndMessages(name); cmd(f(s.progress)) }
            })
        }.also { put(it, 118, y, w - 130, 48) }
    }
    private fun setZone(n: Int) { zone = n; zoneViews.forEachIndexed { i, v -> v.mark(i == n % 3) }; lastState?.let { applyGlow(it) } }

    private fun askGlow() = LightLink.send(a, "status") { r ->
        if (!running) return@send
        if (r == null && tab == 4 && !woke) { woke = true; lamps.forEach { it.second.text = "starte …" }; LightLink.wake(a) { } } else showGlow(r)
    }
    private fun showGlow(r: String?) {
        val s = r?.substringAfter("|", "")?.takeIf { it.isNotEmpty() }
        if (s != null) woke = false
        glowTx?.let { t ->
            val p = s?.let { LampState.parse(it.trim().split(",")) }
            val on = if (s == null) null else listOfNotNull(LampState.zone(s, "A"), LampState.zone(s, "B")).takeIf { it.isNotEmpty() }?.any { it.second.on } ?: p?.on
            t.text = when (on) { true -> "Glow an"; false -> "Glow aus"; else -> "Glow" }
        }
        if (tab != 4) return
        if (s != null) applyGlow(s) else if (r == null) { lastState = null; for ((d, t) in lamps) { d.set(emptyList(), false); t.text = "kein Handy" } }
    }
    private fun applyGlow(s: String) {
        val all = LampState.parse(s.trim().split(",")) ?: return
        lastState = s
        val za = LampState.zone(s, "A"); val zb = LampState.zone(s, "B")
        listOf(za, zb).forEachIndexed { i, q -> val (d, t) = lamps[i]
            d.set(q?.second?.colors() ?: emptyList(), q != null && q.first && q.second.on)
            t.text = if (q == null) "unbekannt" else if (!q.first) "getrennt" else if (q.second.on) q.second.words() else "aus" }
        val x = za?.second ?: all; val y = zb?.second ?: all
        altActive = x.mode == LampState.ALT
        val sel = when (zone) { 1 -> x; 2 -> y; else -> if (x.looksLike(y)) x else null }
        if (altActive) lastColor = all.color else if (sel != null) lastColor = sel.color
        curMode = sel?.mode ?: -1
        a.applyStateImpl(sel, sel?.on ?: (x.on && y.on), sel?.let { !it.on } ?: (!x.on && !y.on), btnOn, btnOff, colorViews, fxViews, brBar, spBar, touching, altActive)
    }

    // ---------- Laufzeit ----------

    fun start() {
        if (running) return
        running = true; sec = 0; woke = false
        if (tab == 0 || tab == 3) { MediaHub.listen(a, onMedia); AudioSwitch.listeners += onAudio; AudioSwitch.refresh(a) }
        if (tab <= 1) gps.start()
        refresh(); h.post(tick)
    }
    fun stop() {
        if (!running) return
        running = false; h.removeCallbacksAndMessages(null)
        MediaHub.unlisten(a, onMedia); AudioSwitch.listeners -= onAudio; gps.stop()
    }
    private fun refresh() { onAudio(); onMedia(); if (tab == 0) { showClock(); showSpeed() }; tacho?.trip = SpeedLog.now.meters; tacho?.refreshObd(); motor?.refresh() }

    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            if (tab <= 1) { showSpeed(); tacho?.value("speed", gps.speed) }
            when (tab) { 0 -> { showClock(); Weather.askIfOld(a) { showClock() }; showProgress() }; 1 -> tacho?.refreshObd(); 2 -> motor?.refresh(); 3 -> showProgress() }
            if (tab == 4 && sec % 3 == 0 || tab == 0 && sec % 10 == 0) askGlow()
            refreshDetail(); sec++
            h.postDelayed(this, 1000)
        }
    }

    // Aufbau erst hier: vorher sind die Felder oben noch nicht angelegt
    init {
        background = LayerDrawable(arrayOf(GrillBg(a, 0.5f, true), ColorDrawable(0x66000000)))
        isClickable = true; setOnClickListener { host.splitGrow() }
        when (tab) { 0 -> buildStart(); 1 -> buildTacho(); 2 -> buildMotor(); 3 -> buildMusic(); else -> buildGlow() }
        buildTabs()
    }

    /** Beispielwerte für den Bildtest, ohne Netz. */
    fun preview() {
        refresh(); speedTx?.text = "92"; glowTx?.text = "Glow an"
        tacho?.apply { value("speed", 92f); value("slope", 12f); slope = "+12 %"; alt = "86 m"; trip = 47_200.0 }
        if (tab == 4) applyGlow("1,FF0000,100,-1,50,A=1/1/FF0000/100/-1/50,B=1/1/FF0000/100/14/50")
    }
}

/** Tacho im Splitscreen: ein Drittel und Hälfte mit Tempo, zwei Drittel auch mit Drehzahl als Rundinstrument. */
class SplitTachoPage(ctx: Context, private val size: Int) : DialPage(ctx) {
    override val carbon = true
    override val fieldW = SplitPanel.WIDTHS[size].toFloat()
    class Cell(val key: String, val title: String, val x: Float, val y: Float, val w: Float)

    private val r = floatArrayOf(185f, 258f, 188f)[size]
    private val k = r / 262f
    private val cx = floatArrayOf(196f, 300f, 206f)[size]
    private val cy = floatArrayOf(194f, 264f, 200f)[size]
    private val speed = ledDial(cx, cy, r, Gauges.of("speed"), 0.115f, 0.745f, leds = 60).apply { wash = Theme.SPEED }
    private val tank = subDial(cx, cy + 142f * k, 79f * k, Gauges.of("tank"), 0.21f, listOf("E", "", "½", "", "F"))
    private val rx = 594f
    private val rpm = if (size == 2) ledDial(rx, cy, r, Gauges.of("rpm"), 0.19f, leds = 60).apply { ledZones = LedPainter.RPM } else null
    private val cons = if (size == 2) subDial(rx, cy + 142f * k, 79f * k, Gauges.of("cons"), 0.18f) else null

    val cells: List<Cell> = when (size) {
        0 -> listOf(Cell("rpm", "Drehzahl", 20f, 392f, 180f), Cell("cons", "Verbrauch", 206f, 392f, 180f), Cell("slope", "Steigung", 20f, 472f, 180f), Cell("speed", "Strecke", 206f, 472f, 180f))
        1 -> listOf("rpm" to "Drehzahl", "cons" to "Verbrauch", "slope" to "Steigung", "speed" to "Strecke").mapIndexed { i, (a, b) -> Cell(a, b, 4f + i * 146f, 546f, 146f) }
        else -> listOf("avg" to "Ø Fahrt", "avgTank" to "Seit Tanken", "cost" to "Spritkosten", "slope" to "Steigung", "speed" to "Strecke", "height" to "Höhe").mapIndexed { i, (a, b) -> Cell(a, b, 20f + i % 3 * 252f, 408f + i / 3 * 88f, 248f) }
    }
    var trip = 0.0
    var slope = "0 %"
    var alt = "– m"

    fun taps(f: (Dial, String, String) -> Unit) { f(speed, "speed", "Tempo"); f(tank, "tank", "Tank"); rpm?.let { f(it, "rpm", "Drehzahl") }; cons?.let { f(it, "cons", "Verbrauch") } }
    fun refreshObd() { for (q in listOf("rpm", "tank", "cons", "avg", "avgTank", "cost")) { val x = tb.value(q) ?: Obd.get(q); value(q, x); Alarms.check(context, Gauges.of(q), x, tb.real(q)) }; if (tb.changed()) redrawBase() else invalidate() }
    private val tb = TankLive(ctx)

    override fun drawBase(c: Canvas) {
        led.background(c, listOfNotNull(speed, rpm), 0x59, fieldW)
        for (d in listOfNotNull(speed, rpm, tank, cons)) led.face(c, d)
        dp.text(c, "km/h ›", cx, cy + 20f * k, 18f * k, Dc.SUB); dp.text(c, if (Obd.live && !tb.on) "Tank ›" else "km ›", cx, cy + 166f * k, 14f * k, Dc.SUB)
        if (rpm != null) { dp.text(c, "U/min ›", rx, cy + 20f * k, 18f * k, Dc.SUB); dp.text(c, "l/100 ›", rx, cy + 166f * k, 14f * k, Dc.SUB) }
        for (z in cells) dp.text(c, "${z.title} ›", z.x + z.w / 2, z.y + 15f, 18f, Dc.SUB)
        if (!Obd.live) { if (size == 1) dp.text(c, "gelb = Beispiel", 14f, 26f, 16f, Dc.YELLOW, android.graphics.Paint.Align.LEFT) else dp.text(c, "gelb = Beispielwert (kein OBD)", fieldW / 2, if (size == 0) 580f else 604f, 17f, Dc.YELLOW) }
    }
    override fun drawLive(c: Canvas) {
        val demo = if (Obd.live) Dc.WHITE else Dc.YELLOW
        led.live(c, speed, v("speed")); led.live(c, tank, v("tank"))
        led.num(c, "${v("speed").roundToInt()}", cx - 4f * k, cy - 10f * k, 78f * k, maxW = 190f * k, glow = true)
        led.num(c, tb.range ?: if (Obd.live) "–" else "540", cx - 1f, cy + 148f * k, 18f * k, if (tb.on) Dc.WHITE else demo, maxW = 58f * k)
        if (rpm != null && cons != null) {
            led.live(c, rpm, v("rpm")); led.live(c, cons, v("cons"))
            dp.text(c, "Gang", rx, cy - 72f * k, 22f * k, Dc.SUB, android.graphics.Paint.Align.RIGHT); led.num(c, Obd.gear(), rx + 9f * k, cy - 70f * k, 38f * k, demo, android.graphics.Paint.Align.LEFT)
            led.num(c, dp.tens(v("rpm")), rx - 2f, cy - 13f * k, 46f * k, demo, maxW = 190f * k, glow = true)
            led.num(c, dp.num(v("cons"), 1), rx - 1f, cy + 149f * k, 20f * k, demo, maxW = 56f * k)
        }
        else dp.text(c, "Gang ${Obd.gear()}", cx, cy - 84f * k, 23f * k, demo)
        for (z in cells) {
            val (s, u, col) = when (z.key) {
                "rpm" -> Triple(dp.tens(v("rpm")), "U/min", demo)
                "slope" -> Triple(slope.removeSuffix(" %"), "%", Dc.WHITE)
                "speed" -> Triple(dp.num((trip / 1000).toFloat(), 1), "km", Dc.WHITE)
                "height" -> Triple(alt.removeSuffix(" m"), "m", Dc.WHITE)
                "cost" -> Triple(dp.num(v("cost"), 0), "THB", demo)
                else -> Triple(dp.num(v(z.key), 1), "l/100", if (tb.real(z.key)) Dc.WHITE else demo)
            }
            led.numUnit(c, s, u, z.x + z.w / 2, z.y + 49f, 28f, col)
        }
        val sp = Gauges.of("speed")
        if (Alarms.image(context, sp) && Alarms.active(context, sp, v("speed"))) {
            dp.box(c, cx - 160f, 4f, 320f, 40f, 0xFFD8141C.toInt(), 0xFF96090F.toInt(), Dc.WHITE)
            dp.text(c, "Tempo über ${Alarms.limit(context, sp).roundToInt()} km/h", cx, 32f, 21f, Dc.WHITE)
        }
    }
}

/** Motorwerte im Splitscreen: fünf große Instrumente, je nach Platz dazu vier oder acht kleine. */
class SplitMotorPage(ctx: Context, private val size: Int) : DialPage(ctx) {
    override val carbon = true
    override val frameMs = 80L
    override val fieldW = SplitPanel.WIDTHS[size].toFloat()
    private class G(val key: String, val title: String, val d: Dial, val small: Boolean, val ty: Float) { val def = Gauges.of(key) }

    private val gs: List<G> = run {
        val cw = floatArrayOf(188f, 188f, 154f)[size]; val d = floatArrayOf(154f, 166f, 148f)[size]; val cols = intArrayOf(2, 3, 5)[size]
        val ys = listOf(floatArrayOf(8f, 192f, 376f), floatArrayOf(8f, 204f), floatArrayOf(8f))[size]
        val big = listOf("boost" to "Ladedruck", "cool" to "Kühlmittel", "atf" to "Getriebeöl", "rail" to "Raildruck × 100", "bat" to "Batterie").mapIndexed { i, (k, t) ->
            val x = 14f + cw * (i % cols) + cw / 2; val y = ys[i / cols]
            G(k, t, ledDial(x, y + d / 2, d / 2, Gauges.of(k), 0.14f, 0.745f, 0.53f, 40, div = if (k == "rail") 100f else 1f), false, y + d + 17f)
        }
        val sub = intArrayOf(5, 4, 7, 5, 5, 5, 5, 5)
        val small = listOf("load" to "Motorlast", "inj" to "Einspritzung", "maf" to "Luftmasse", "iat" to "Ansaugluft", "pedal" to "Gaspedal", "fuelT" to "Dieseltemp.", "vnt" to "Turbo", "alt" to "Lichtmaschine")
            .take(intArrayOf(0, 4, 8)[size]).mapIndexed { i, (k, t) ->
                val x = if (size == 1) 87f + i * 143f else 88f + i % 4 * 144f; val y = if (size == 1) 462f else if (i < 4) 256f else 414f; val q = Gauges.of(k)
                G(k, t, ledDial(x, y, if (size == 1) 59f else 61f, q, 0.18f, 0.74f, 0.52f, 30, step = q.max / 2, sub = sub[i]), true, y + 80f)
            }
        big + small
    }
    /** Lage der Kästen: x, y, Breite, Höhe. */
    val codes = arrayOf(intArrayOf(210, 384, 172, 146), intArrayOf(400, 212, 176, 150), intArrayOf(598, 194, 184, 132))[size]
    val corr = if (size == 2) intArrayOf(598, 340, 184, 172) else null
    private val zyl = (1..4).map { "zyl$it" }
    private val order = zyl + gs.map { it.key }
    /** Zylinder mit der größten Korrektur. */
    fun worst() = (1..4).maxByOrNull { kotlin.math.abs(v("zyl$it")).let { x -> if (x.isNaN()) -1f else x } } ?: 1

    fun taps(f: (Dial, String, String) -> Unit) { for (g in gs) f(g.d, g.key, g.title) }
    fun refresh() { for (k in order) { val x = Obd.get(k); value(k, x); Alarms.check(context, Gauges.of(k), x, Obd.live) } }

    override fun drawBase(c: Canvas) {
        led.background(c, gs.filter { !it.small }.map { it.d }, 0x30, fieldW)
        for (g in gs) { led.face(c, g.d); dp.text(c, g.title, g.d.x, g.ty, if (g.small) 16f else 17f, Dc.WHITE) }
        fun box(b: IntArray) = led.box(c, b[0].toFloat(), b[1].toFloat(), b[2].toFloat(), b[3].toFloat())
        box(codes); val mx = codes[0] + codes[2] / 2f; val y = codes[1] + codes[3] / 2f
        dp.text(c, "Fehlercodes", mx, y - 24f, 19f, Dc.WHITE); dp.text(c, codesText().first, mx, y + 6f, 18f, Dc.SUB, maxW = codes[2] - 12f); dp.text(c, "Menü ›", mx, y + 38f, 18f, Dc.WHITE)
        corr?.let { box(it); dp.text(c, "Einspritzkorrektur ›", it[0] + it[2] / 2f, it[1] + 27f, 17f, Dc.SUB) }
        if (!Obd.live && size == 2) dp.text(c, "Nur Beispielwerte", 690f, 540f, 17f, Dc.YELLOW)
    }
    override fun drawLive(c: Canvas) {
        for (g in gs) {
            val x = v(g.key); val d = g.d; led.live(c, d, x)
            val col = when (Gauges.colorOf(g.key, d, x)) { Dc.YELLOW -> Dc.YELLOW; Dc.RED -> Dc.RED_HI; else -> Dc.WHITE }
            led.num(c, dp.num(x, g.def.dec), d.x - 1f, d.y + d.f * 0.07f, d.f * (if (g.small) 0.30f else 0.31f), col, maxW = d.f * d.ri * 1.78f)
            dp.text(c, g.def.unit, d.x, d.y + d.f * 0.29f, d.f * (if (g.small) 0.2f else 0.15f), Dc.SUB)
        }
        corr?.let { b -> for (i in 1..4) {
            val x = v("zyl$i"); val y = b[1] + 32f + i * 31f
            dp.text(c, "Zyl $i", b[0] + 22f, y, 18f, Dc.SUB, android.graphics.Paint.Align.LEFT)
            val col = when (Gauges.of("zyl$i").zones.firstOrNull { x >= it.from && x < it.to }?.color) { Dc.RED -> Dc.RED_HI; Dc.YELLOW -> Dc.YELLOW; else -> Dc.WHITE }
            dp.text(c, (if (x > 0) "+" else "") + dp.num(x, 1), b[0] + b[2] - 22f, y, 19f, col, android.graphics.Paint.Align.RIGHT)
        } }
        val warn = firstWarning(context, dp, order) { v(it) }
        if (warn != null) {
            // Schmal nur das Wichtigste, sonst wird die Schrift zu klein
            val s = when (size) { 0 -> warn.substringBefore(" –").substringBefore(" außerhalb"); 1 -> warn.substringBefore(" –"); else -> warn }
            dp.box(c, 20f, 560f, fieldW - 32f, 48f, 0xFFD8141C.toInt(), 0xFF96090F.toInt(), Dc.WHITE)
            dp.text(c, "!", 42f, 595f, 30f, Dc.WHITE, bold = true)
            dp.text(c, if (Obd.live) s else "Beispiel: $s", 62f, 591f, 20f, Dc.WHITE, android.graphics.Paint.Align.LEFT, maxW = fieldW - 90f)
        } else if (!Obd.live && size < 2) dp.text(c, "Nur Beispielwerte (kein OBD)", fieldW / 2, 592f, 17f, Dc.YELLOW)
    }
}
