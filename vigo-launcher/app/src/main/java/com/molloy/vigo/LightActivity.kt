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
                    val buf = ByteArray(256); val pk = DatagramPacket(buf, buf.size)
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

class LightActivity : Activity() {
    private var lastColor = 0xFF0000

    /** Nächste der 7 Grundfarben der Steuergeräte: 0 Rot, 1 Grün, 2 Blau, 3 Gelb, 4 Cyan, 5 Magenta, 6 Weiß */
    private fun basic(c: Int): Int {
        val base = intArrayOf(0xFF0000, 0x00FF00, 0x0000FF, 0xFFFF00, 0x00FFFF, 0xFF00FF, 0xFFFFFF)
        fun d(a: Int, b: Int): Int {
            val dr = (a shr 16 and 255) - (b shr 16 and 255); val dg = (a shr 8 and 255) - (b shr 8 and 255); val db = (a and 255) - (b and 255)
            return dr * dr + dg * dg + db * db
        }
        return base.indices.minByOrNull { d(c, base[it]) } ?: 0
    }

    private lateinit var status: TextView
    private lateinit var btnOn: View
    private lateinit var btnOff: View
    private lateinit var brBar: SeekBar
    private lateinit var spBar: SeekBar
    private val colorViews = mutableListOf<Pair<Int, View>>()
    private val fxViews = mutableListOf<View>()
    private var touching = false
    private val h = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.background = GrillBg(this, 0.5f, true)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(26), dp(18), dp(30), dp(26))
            background = GrillBg(this@LightActivity, 0.5f, true)
        }
        status = sportLabel("…", 20f, Sport.PALE, exo(true)).apply { gravity = Gravity.END }
        root.addView(sportHeader("UNDERGLOW", status), LinearLayout.LayoutParams(-1, dp(48)))

        // An / Aus
        val pw = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btnOn = sportButton("AN", 30f) { cmd("on") }
        btnOff = sportButton("AUS", 30f) { cmd("off") }
        pw.addView(btnOn, LinearLayout.LayoutParams(0, -1, 1f).apply { rightMargin = dp(20) })
        pw.addView(btnOff, LinearLayout.LayoutParams(0, -1, 1f))
        root.addView(pw, LinearLayout.LayoutParams(-1, dp(96)).apply { topMargin = dp(16) })

        // Farben
        val colors = listOf(0xFF0000, 0xFF5000, 0xFFB000, 0x00FF00, 0x00FFFF, 0x0000FF, 0x7000FF, 0xFF00C0, 0xFFFFFF)
        val cr = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        for (c in colors) {
            val cv = View(this)
            colorViews += c to cv
            cr.addView(cv.apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFF000000.toInt() or c); setStroke(dp(2), 0x40FFFFFF) }
                isClickable = true
                setOnClickListener { lastColor = c; cmd("color ${c shr 16 and 255} ${c shr 8 and 255} ${c and 255}") }
            }, LinearLayout.LayoutParams(dp(84), dp(84)).apply { setMargins(dp(12), 0, dp(12), 0) })
        }
        root.addView(cr, LinearLayout.LayoutParams(-1, dp(96)).apply { topMargin = dp(16) })

        // Helligkeit
        val br = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        br.addView(sportLabel("Helligkeit", 22f, Sport.PALE, exo(true)), LinearLayout.LayoutParams(dp(170), -2))
        brBar = SeekBar(this)
        br.addView(brBar.apply {
            max = 100; progress = 100; sporty()
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                    if (fromUser) { h.removeCallbacksAndMessages("br"); h.postAtTime({ cmd("bright $p", false) }, "br", android.os.SystemClock.uptimeMillis() + 150) }
                }
                override fun onStartTrackingTouch(s: SeekBar) { touching = true }
                override fun onStopTrackingTouch(s: SeekBar) { touching = false; cmd("bright ${s.progress}") }
            })
        }, LinearLayout.LayoutParams(0, dp(60), 1f))
        root.addView(br, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        // Effekte
        val fx = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        // Effektnummern der BLEDDM-Steuergeräte (0x80 + n): 0x88 Sprung 7 Farben, 0x8A fließend 7 Farben,
        // 0x8B–0x91 Pulsieren in Rot/Grün/Blau/Gelb/Cyan/Magenta/Weiß, 0x95 Blitzen bunt, 0x96–0x9C Blitzen einfarbig
        val effects: List<Pair<String, () -> Int>> = listOf(
            "Farbwechsel" to { 8 }, "Fließend" to { 10 },
            "Pulsieren" to { 11 + basic(lastColor) }, "Blitzen" to { 22 + basic(lastColor) }, "Blitzen bunt" to { 21 })
        effects.forEachIndexed { i, (name, m) ->
            val b = sportButton(name.uppercase(), 16f) { cmd("mode ${m()}") }
            fxViews += b
            fx.addView(b, LinearLayout.LayoutParams(0, -1, 1f).apply {
                if (i < effects.size - 1) rightMargin = dp(16)
            })
        }
        root.addView(fx, LinearLayout.LayoutParams(-1, dp(80)).apply { topMargin = dp(10) })

        // Geschwindigkeit der Effekte
        val sp = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        sp.addView(sportLabel("Tempo", 22f, Sport.PALE, exo(true)), LinearLayout.LayoutParams(dp(170), -2))
        spBar = SeekBar(this)
        sp.addView(spBar.apply {
            max = 100; progress = 50; sporty()
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                    if (fromUser) { h.removeCallbacksAndMessages("sp"); h.postAtTime({ cmd("speed $p", false) }, "sp", android.os.SystemClock.uptimeMillis() + 150) }
                }
                override fun onStartTrackingTouch(s: SeekBar) { touching = true }
                override fun onStopTrackingTouch(s: SeekBar) { touching = false; cmd("speed ${s.progress}") }
            })
        }, LinearLayout.LayoutParams(0, dp(60), 1f))
        root.addView(sp, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        // Speicherplätze (fest belegt): Effekt 11 = Rot pulsieren, 13 = Blau pulsieren, 28 = Weiß blitzen
        val pr = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val presets = listOf("ROT PULS 40" to "on;mode 11;speed 40", "BLAU PULS 40" to "on;mode 13;speed 40", "WEISS STROBO" to "on;mode 28;speed 100")
        presets.forEachIndexed { i, (name, c) ->
            pr.addView(sportButton(name, 16f) { cmd(c) }, LinearLayout.LayoutParams(0, -1, 1f).apply { if (i < presets.size - 1) rightMargin = dp(16) })
        }
        root.addView(pr, LinearLayout.LayoutParams(-1, dp(72)).apply { topMargin = dp(10) })

        setContentView(root)
    }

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
            else status.text = "Vigo Licht gestartet, verbinde LEDs …"
        }
    }

    override fun onResume() {
        super.onResume()
        status.text = "verbinde …"
        woke = false
        ui.post(poll)
    }

    override fun onPause() { super.onPause(); ui.removeCallbacks(poll) }

    private fun cmd(c: String, showStatus: Boolean = true) =
        LightLink.send(this, c) { if (showStatus) showReply(it) }

    private fun showReply(raw: String?) {
        val r = raw?.substringBefore("|")
        raw?.substringAfter("|", "")?.takeIf { it.isNotEmpty() }?.let { applyState(it) }
        status.text = r ?: "Handy nicht erreichbar"
        status.setTextColor(if (r == null) 0xFFFF5A4A.toInt() else Sport.GREEN)
    }

    private fun applyState(s: String) { s.split(",").getOrNull(1)?.toIntOrNull(16)?.let { lastColor = it }; applyStateImpl(s, btnOn, btnOff, colorViews, fxViews, brBar, spBar, touching) }

    private fun bigButton(t: String, bg: Int, size: Float = 32f, f: () -> Unit) = TextView(this).apply {
        text = t; textSize = size; gravity = Gravity.CENTER; setTextColor(Col.WHITE)
        background = pressable(bg, 22); isClickable = true; setOnClickListener { f() }
    }
}

/** Markiert die aktuelle Auswahl: Rahmen und rötliche Füllung über dem Knopf. */
private fun View.mark(sel: Boolean) {
    // Ausgewählt: Knopf rot gefüllt (Farbfilter über dem Kanten-Hintergrund)
    val bg = background
    val ch = bg as? ChamferBg ?: (bg as? android.graphics.drawable.LayerDrawable)?.let { l -> (0 until l.numberOfLayers).map { l.getDrawable(it) }.filterIsInstance<ChamferBg>().firstOrNull() }
    ch?.active = sel; bg?.invalidateSelf()
    invalidate()
}

/** Zustand vom Handy: an,FARBE,helligkeit,effekt,tempo – zeigt ihn auf der Seite an. */
private fun LightActivity.applyStateImpl(s: String, on: View, off: View, colors: List<Pair<Int, View>>, fx: List<View>, br: SeekBar, sp: SeekBar, touching: Boolean) {
    val p = s.trim().split(",")
    if (p.size < 5) return
    val isOn = p[0] == "1"
    val col = p[1].toIntOrNull(16) ?: return
    val mode = p[3].toIntOrNull() ?: -1
    on.mark(isOn); off.mark(!isOn)
    val d = resources.displayMetrics.density
    for ((c, v) in colors) {
        val sel = isOn && mode < 0 && c == col
        (v.background as? GradientDrawable)?.setStroke(((if (sel) 6 else 2) * d).toInt(), if (sel) 0xFFFFFFFF.toInt() else 0x40FFFFFF)
        v.scaleX = if (sel) 1.12f else 1f; v.scaleY = v.scaleX
    }
    val fi = when (mode) { 8 -> 0; 10 -> 1; in 11..17 -> 2; in 22..28 -> 3; 21 -> 4; else -> -1 }
    fx.forEachIndexed { i, v -> v.mark(isOn && i == fi) }
    if (!touching) { p[2].toIntOrNull()?.let { br.progress = it }; p[4].toIntOrNull()?.let { sp.progress = it } }
}
