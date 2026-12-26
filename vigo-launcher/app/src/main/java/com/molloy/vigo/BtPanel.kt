@file:Suppress("DEPRECATION")
package com.molloy.vigo

import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.net.wifi.WifiConfiguration
import android.net.wifi.WifiManager
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Akkufarbe (Hagen 21.12.2026): ab 60 % grün, ab 30 % gelb, darunter rot. */
fun batColor(level: Int) = when { level >= 60 -> Sport.GREEN; level >= 30 -> Sport.YELLOW; else -> 0xFFFF5A4A.toInt() }

/** Kleines Akkusymbol: Umriss mit farbiger Füllung. */
class BatteryIcon(ctx: Context) : View(ctx) {
    var level = -1; set(v) { field = v; invalidate() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(c: Canvas) {
        if (level < 0) return
        val d = resources.displayMetrics.density
        val w = width.toFloat(); val h = height.toFloat()
        val nub = 3 * d; val sw = 1.6f * d
        val body = RectF(sw, sw, w - nub - sw, h - sw)
        p.style = Paint.Style.STROKE; p.strokeWidth = sw; p.color = Sport.PALE
        c.drawRoundRect(body, 3 * d, 3 * d, p)
        p.style = Paint.Style.FILL
        c.drawRect(w - nub - sw, h * 0.32f, w - sw * 0.5f, h * 0.68f, p)
        val inner = RectF(body.left + 2.5f * d, body.top + 2.5f * d, body.right - 2.5f * d, body.bottom - 2.5f * d)
        p.color = batColor(level)
        c.drawRoundRect(RectF(inner.left, inner.top, inner.left + inner.width() * level / 100f, inner.bottom), 1.5f * d, 1.5f * d, p)
    }
}

/** Signalbalken (0–4), aktive Balken grün bzw. hellrot. */
class SignalIcon(ctx: Context, private val bars: Int, private val on: Boolean) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(c: Canvas) {
        val d = resources.displayMetrics.density
        val bw = 5 * d; val gap = 3 * d
        for (i in 0 until 4) {
            val bh = height * (i + 1) / 4f
            p.color = if (i < bars) (if (on) Sport.GREEN else Sport.RED_SOFT) else 0xFF333333.toInt()
            val x = i * (bw + gap)
            c.drawRoundRect(RectF(x, height - bh, x + bw, height.toFloat()), d, d, p)
        }
    }
}

/** An/Aus-Schalter mit Zustandslampe: grün = läuft, gelb = startet oder hängt, grau = aus. */
class SwitchRow(private val a: Activity, private val name: String, onTap: () -> Unit) : LinearLayout(a) {
    private val lamp = View(a)
    private val head = a.sportLabel("", 20f, Col.WHITE, a.exo(true))
    private val sub = a.sportLabel("", 15f, Col.DIM, a.exo())
    private val knob = object : View(a) {
        var on = false; var col = Sport.OFF
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(c: Canvas) {
            val h = height.toFloat(); val w = width.toFloat(); val r = h / 2; val s = a.dpf(2f)
            p.style = Paint.Style.FILL; p.color = if (on) (col and 0x00FFFFFF) or 0x55000000 else 0xFF1C1C1C.toInt(); c.drawRoundRect(RectF(s, s, w - s, h - s), r, r, p)
            p.style = Paint.Style.STROKE; p.strokeWidth = s; p.color = if (on) col else 0xFF6A6A6A.toInt(); c.drawRoundRect(RectF(s, s, w - s, h - s), r, r, p)
            p.style = Paint.Style.FILL; p.color = if (on) col else 0xFFB0B0B0.toInt(); c.drawCircle(if (on) w - r else r, r, r - s * 3, p)
        }
    }
    init {
        orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(a.dp(16), 0, a.dp(16), 0)
        addView(lamp, LayoutParams(a.dp(16), a.dp(16)).apply { rightMargin = a.dp(16) })
        val t = LinearLayout(a).apply { orientation = VERTICAL; addView(head); addView(sub) }
        addView(t, LayoutParams(0, -2, 1f)); addView(knob, LayoutParams(a.dp(76), a.dp(40)))
        setOnClickListener { onTap() }
        state(false, false, "")
    }
    /** [on] = Schalterstellung, [warn] = Übergang oder Störung (gelb). */
    fun state(on: Boolean, warn: Boolean, text: String) {
        val c = if (warn) Sport.YELLOW else if (on) Sport.GREEN else 0xFF6A6A6A.toInt()
        head.text = "$name ${if (on) "an" else "aus"}"; sub.text = text; sub.setTextColor(if (warn) Sport.YELLOW else Col.DIM)
        contentDescription = "$name umschalten"
        lamp.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(c) }
        background = GradientDrawable().apply { setColor(tc(0xFF0B0807.toInt())); cornerRadius = a.dpf(12f); setStroke(a.dp(2), c) }
        knob.on = on; knob.col = c; knob.invalidate()
    }
}

/** Gemeinsamer Rahmen der Schnellwahl-Leisten (Entwurf C): fährt von rechts über die Startseite. */
abstract class SidePanel(protected val a: Activity, title: String) : FrameLayout(a) {
    protected val list = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
    protected val panel = LinearLayout(a).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(a.dp(26), a.dp(22), a.dp(26), a.dp(22))
        background = GradientDrawable().apply { setColor(tc(0xF5080505.toInt())) }
        elevation = a.dpf(16f)
        isClickable = true
    }
    protected val footer = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
    var onShow: (() -> Unit)? = null

    init {
        visibility = GONE
        setBackgroundColor(0x99000000.toInt())
        setOnClickListener { hide() }
        val head = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(a.sportLabel(title, 24f, Col.WHITE, a.orbitron(true)).apply {
            letterSpacing = 0.15f; setShadowLayer(a.dpf(12f), 0f, 0f, tc(0xFFFF2A14.toInt()))
        }, LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(a.sportLabel("✕", 26f, Sport.RED_SOFT, a.exo(true)).apply {
            setPadding(a.dp(16), a.dp(4), a.dp(4), a.dp(4)); setOnClickListener { hide() }
        })
        panel.addView(head)
        panel.addView(ScrollView(a).apply { addView(list) }, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = a.dp(4) })
        panel.addView(footer, LinearLayout.LayoutParams(-1, a.dp(54)).apply { topMargin = a.dp(14) })
        addView(panel, LayoutParams(a.dp(470), -1, Gravity.END))
        addView(View(a).apply { setBackgroundColor(Sport.RED) }, LayoutParams(a.dp(2), -1, Gravity.END).apply { rightMargin = a.dp(470) })
    }

    /** Schalter fest unter der Überschrift, scrollt nicht mit. */
    protected fun mainSwitch(name: String, onTap: () -> Unit) = SwitchRow(a, name) { onTap(); refresh(); for (t in listOf(800L, 2500L, 5000L, 9000L)) postDelayed({ refresh() }, t) }
        .also { panel.addView(it, 1, LinearLayout.LayoutParams(-1, a.dp(78)).apply { topMargin = a.dp(10) }) }

    fun toggle() { if (visibility == VISIBLE) hide() else show() }
    open fun show() {
        onShow?.invoke()
        visibility = VISIBLE; refresh()
        panel.translationX = a.dpf(470f); panel.animate().translationX(0f).setDuration(180).start()
    }
    open fun hide() { visibility = GONE }
    abstract fun refresh()

    protected fun footButton(text: String, onClick: () -> Unit) = footer.addView(
        a.sportLabel(text, 14f, Sport.RED_SOFT, a.orbitron()).apply {
            gravity = Gravity.CENTER; letterSpacing = 0.1f
            background = GradientDrawable().apply { setColor(tc(0xFF0D0908.toInt())); setStroke(a.dp(2), tc(0xFF5A4440.toInt())); cornerRadius = a.dpf(10f) }
            setOnClickListener { onClick() }
        }, LinearLayout.LayoutParams(0, -1, 1f).apply { if (footer.childCount > 0) leftMargin = a.dp(12) })

    protected fun section(s: String) = list.addView(a.sportLabel(s, 13f, Sport.RED_TEXT, a.orbitron()).apply {
        letterSpacing = 0.15f; setPadding(0, a.dp(14), 0, 0)
    })
    protected fun note(s: String) = list.addView(a.sportLabel(s, 19f, Sport.OFF, a.exo()).apply { setPadding(0, a.dp(20), 0, 0) })

    /** Eine Gerätezeile: links Symbol, Mitte Name + Unterzeile, rechts ✓ oder VERBINDEN. */
    protected fun row(lead: View, leadW: Int, name: String, sub: View, on: Boolean, height: Int, onTap: (() -> Unit)?) {
        val r = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(a.dp(16), 0, a.dp(16), 0)
            background = GradientDrawable().apply {
                setColor(tc(0xFF0B0807.toInt())); cornerRadius = a.dpf(12f)
                setStroke(a.dp(if (on) 2 else 1), if (on) Sport.GREEN else tc(0xFF2E201E.toInt()))
            }
        }
        r.addView(lead, LinearLayout.LayoutParams(a.dp(leadW), a.dp(if (leadW > 20) 24 else 16)).apply { rightMargin = a.dp(16) })
        val txt = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        txt.addView(a.sportLabel(name, 21f, Col.WHITE, a.exo(true)))
        txt.addView(sub)
        r.addView(txt, LinearLayout.LayoutParams(0, -2, 1f))
        r.addView(if (on && onTap != null) a.sportLabel("TRENNEN", 14f, Sport.RED, a.orbitron(true)).apply { setPadding(a.dp(14), a.dp(10), a.dp(14), a.dp(10)); background = GradientDrawable().apply { cornerRadius = a.dpf(8f); setStroke(a.dp(1), Sport.RED) } }
            else if (on) a.sportLabel("✓", 22f, Sport.GREEN, a.exo(true)) else a.sportLabel("VERBINDEN", 14f, Sport.RED, a.orbitron(true)))
        if (onTap != null) r.setOnClickListener { onTap() }
        list.addView(r, LinearLayout.LayoutParams(-1, a.dp(height)).apply { topMargin = a.dp(10) })
    }

    protected fun subLine(text: String, color: Int) =
        LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(a.sportLabel(text, 15f, color, a.exo())) }
}

/** Bluetooth (Entwurf C): gekoppelte Geräte, aktives grün mit Akku; Tippen verbindet dieses Gerät. */
class BtPanel(a: Activity) : SidePanel(a, "BLUETOOTH") {
    private var busy: String? = null
    private var busyUntil = 0L
    private val sw = mainSwitch("Bluetooth") { BtWatch.toggle(a) }

    init {
        footButton("+ NEU KOPPELN · SYSTEM") {
            hide()
            try { a.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) { }
        }
    }

    override fun refresh() {
        if (visibility != VISIBLE) return
        list.removeAllViews()
        val ad = try { BluetoothAdapter.getDefaultAdapter() } catch (_: Exception) { null }
        val st = ad?.state ?: BluetoothAdapter.STATE_OFF
        val active = if (st == BluetoothAdapter.STATE_ON) PhoneInfo.connectedAddr() else null
        when {
            st == BluetoothAdapter.STATE_ON -> sw.state(true, false, if (active != null) "läuft · Handy verbunden" else "läuft · kein Handy verbunden")
            st == BluetoothAdapter.STATE_TURNING_ON || BtWatch.restarting -> sw.state(true, true, "schaltet ein …")
            st == BluetoothAdapter.STATE_TURNING_OFF -> sw.state(false, true, "schaltet aus …")
            BtWatch.wanted(a) -> sw.state(false, true, "hängt · antippen zum Neustart")
            else -> sw.state(false, false, "antippen zum Einschalten")
        }
        if (ad == null || !ad.isEnabled) return
        val devs = try { ad.bondedDevices.toList() } catch (_: Exception) { emptyList() }
            .sortedWith(compareBy({ it.address != active }, { -PhoneInfo.lastSeen(a, it.address) }))
        if (devs.isEmpty()) { note("Noch kein Gerät gekoppelt"); return }
        if (busy != null && (System.currentTimeMillis() > busyUntil || busy == active)) busy = null
        for (d in devs) {
            val on = d.address == active
            val name = try { d.name?.takeIf { it.isNotBlank() } ?: d.address } catch (_: Exception) { "Gerät" }
            val sub = subLine(when { busy == d.address -> "verbinde …"; on -> "verbunden"; PhoneInfo.manualOff == d.address -> "getrennt · antippen zum Verbinden"; else -> "gekoppelt" },
                if (busy == d.address) Sport.YELLOW else Col.DIM)
            val bat = if (on) PhoneInfo.battery() else -1
            if (bat >= 0) {
                sub.addView(BatteryIcon(a).apply { level = bat }, LinearLayout.LayoutParams(a.dp(30), a.dp(15)).apply { leftMargin = a.dp(14); rightMargin = a.dp(6) })
                sub.addView(a.sportLabel("$bat %", 15f, batColor(bat), a.exo(true)))
            }
            val dot = View(a).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(if (on) Sport.GREEN else 0xFF333333.toInt()) }
            }
            row(dot, 16, name, sub, on, 92, if (on) ({
                PhoneInfo.disconnect(a, d)
                for (t in listOf(1500L, 4000L)) postDelayed({ refresh() }, t)
            }) else ({
                busy = d.address; busyUntil = System.currentTimeMillis() + 15_000
                PhoneInfo.connectTo(a, d)
                refresh()
                for (t in listOf(4000L, 9000L, 15500L)) postDelayed({ refresh() }, t)
            }))
        }
    }
}

/** WLAN (wie Entwurf C): verbunden, gespeichert, gefunden; eigenes Passwortfenster für neue Netze. */
class WifiPanel(a: Activity) : SidePanel(a, "WLAN") {
    private val wm = a.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private var pw: View? = null
    private var busy: String? = null
    private var busyUntil = 0L
    private val sw = mainSwitch("WLAN") {
        try { val on = !wm.isWifiEnabled; WifiKick.hold = !on; wm.isWifiEnabled = on } catch (_: Exception) { }
    }

    init {
        footButton("↻ SUCHEN") { try { wm.startScan() } catch (_: Exception) { }; postDelayed({ refresh() }, 3500) }
    }

    override fun show() { try { wm.startScan() } catch (_: Exception) { }; super.show(); postDelayed({ refresh() }, 3500) }
    override fun hide() { closePw(); super.hide() }

    private fun q(s: String) = "\"$s\""
    private fun unq(s: String?) = (s ?: "").removeSurrounding("\"")

    override fun refresh() {
        if (visibility != VISIBLE) return
        list.removeAllViews()
        val en = try { wm.isWifiEnabled } catch (_: Exception) { false }
        val ws = try { wm.wifiState } catch (_: Exception) { WifiManager.WIFI_STATE_UNKNOWN }
        if (!en) {
            when (ws) { WifiManager.WIFI_STATE_ENABLING -> sw.state(true, true, "schaltet ein …"); WifiManager.WIFI_STATE_DISABLING -> sw.state(false, true, "schaltet aus …"); else -> sw.state(false, false, "antippen zum Einschalten") }
            return
        }
        val info = try { wm.connectionInfo } catch (_: Exception) { null }
        val cur = unq(info?.ssid).takeIf { (info?.networkId ?: -1) != -1 && it.isNotBlank() && it != "<unknown ssid>" }
        sw.state(true, false, if (cur != null) "läuft · verbunden mit $cur" else "läuft · nicht verbunden")
        if (busy != null && (System.currentTimeMillis() > busyUntil || busy == cur)) busy = null
        val scans = try { wm.scanResults } catch (_: Exception) { emptyList() }
            .filter { it.SSID.isNotBlank() }.groupBy { it.SSID }.mapValues { e -> e.value.maxByOrNull { it.level }!! }
        val saved = try { wm.configuredNetworks ?: emptyList() } catch (_: Exception) { emptyList<WifiConfiguration>() }
        val savedNames = saved.map { unq(it.SSID) }.toSet()
        fun bars(ssid: String) = scans[ssid]?.let { WifiManager.calculateSignalLevel(it.level, 5).coerceIn(0, 4) } ?: 0
        fun locked(ssid: String) = scans[ssid]?.capabilities?.let { it.contains("WPA") || it.contains("WEP") || it.contains("PSK") || it.contains("EAP") } ?: true

        section("VERBUNDEN")
        if (cur != null) {
            val hot = cur.contains("S22", true) || cur.contains("Hagen", true)
            row(SignalIcon(a, bars(cur).coerceAtLeast(if (scans[cur] == null) 3 else 0), true), 30, cur,
                subLine(if (hot) "Internet über dein Handy" else "verbunden", Col.DIM), true, 78, null)
        } else note("nicht verbunden")

        val inRange = saved.filter { unq(it.SSID) != cur && scans.containsKey(unq(it.SSID)) }
        if (inRange.isNotEmpty()) {
            section("GESPEICHERT")
            for (c in inRange.sortedByDescending { scans[unq(it.SSID)]?.level ?: -100 }) {
                val s = unq(c.SSID)
                row(SignalIcon(a, bars(s), false), 30, s + if (locked(s)) "  🔒" else "",
                    subLine(if (busy == s) "verbinde …" else "in Reichweite", if (busy == s) Sport.YELLOW else Col.DIM), false, 78) { connectSaved(c) }
            }
        }
        val found = scans.values.filter { it.SSID != cur && it.SSID !in savedNames }.sortedByDescending { it.level }.take(12)
        if (found.isNotEmpty()) {
            section("GEFUNDEN")
            for (r in found) {
                val lk = locked(r.SSID)
                val eap = r.capabilities.contains("EAP")
                row(SignalIcon(a, bars(r.SSID), false), 30, r.SSID + if (lk) "  🔒" else "",
                    subLine(if (busy == r.SSID) "verbinde …" else if (eap) "Firmen-WLAN · System" else if (lk) "Passwort nötig" else "offen",
                        if (busy == r.SSID) Sport.YELLOW else Col.DIM), false, 78) {
                    when { eap -> openSystem(); lk -> askPw(r.SSID, r.capabilities.contains("WEP")); else -> addAndConnect(r.SSID, null, false) }
                }
            }
        }
        if (cur == null && inRange.isEmpty() && found.isEmpty()) note("Keine Netze gefunden")
    }

    private fun mark(ssid: String) { busy = ssid; busyUntil = System.currentTimeMillis() + 15_000; refresh()
        for (t in listOf(3000L, 7000L, 12000L, 15500L)) postDelayed({ refresh() }, t) }

    private fun openSystem() {
        hide()
        try { a.startActivity(Intent(Settings.ACTION_WIFI_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) { }
    }

    /** Gespeichertes Netz: Android 8.1 lässt das nur für Netze zu, die diese App selbst angelegt hat – sonst kurz ins System. */
    private fun connectSaved(c: WifiConfiguration) {
        val ok = try { wm.enableNetwork(c.networkId, true) && wm.reconnect() } catch (_: Exception) { false }
        if (ok) mark(unq(c.SSID)) else openSystem()
    }

    private fun addAndConnect(ssid: String, pass: String?, wep: Boolean) {
        val c = WifiConfiguration().apply {
            SSID = q(ssid)
            when {
                pass == null -> allowedKeyManagement.set(WifiConfiguration.KeyMgmt.NONE)
                wep -> { allowedKeyManagement.set(WifiConfiguration.KeyMgmt.NONE); wepKeys[0] = q(pass); wepTxKeyIndex = 0 }
                else -> preSharedKey = q(pass)
            }
        }
        val id = try { wm.addNetwork(c) } catch (_: Exception) { -1 }
        if (id == -1) { openSystem(); return }
        try { wm.enableNetwork(id, true); wm.reconnect() } catch (_: Exception) { }
        mark(ssid)
    }

    private fun closePw() {
        pw?.let { v ->
            try { (a.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(v.windowToken, 0) } catch (_: Exception) { }
            removeView(v)
        }
        pw = null
    }

    /** Eigenes Passwortfenster links neben der Leiste. */
    private fun askPw(ssid: String, wep: Boolean) {
        closePw()
        val box = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL; isClickable = true
            setPadding(a.dp(22), a.dp(20), a.dp(22), a.dp(20))
            background = GradientDrawable().apply { setColor(tc(0xF80A0606.toInt())); setStroke(a.dp(2), Sport.RED); cornerRadius = a.dpf(14f) }
            elevation = a.dpf(20f)
        }
        box.addView(a.sportLabel("PASSWORT FÜR „$ssid“", 16f, Col.WHITE, a.orbitron(true)).apply { letterSpacing = 0.08f })
        val field = EditText(a).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setTextColor(Col.TEXT); textSize = 22f; typeface = a.exo(true); setSingleLine()
            setPadding(a.dp(16), 0, a.dp(16), 0)
            background = GradientDrawable().apply { setColor(tc(0xFF0D0908.toInt())); setStroke(a.dp(2), tc(0xFF5A4440.toInt())); cornerRadius = a.dpf(10f) }
        }
        val fr = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        fr.addView(field, LinearLayout.LayoutParams(0, a.dp(56), 1f))
        var shown = false
        fr.addView(a.sportLabel("zeigen", 16f, Col.DIM, a.exo()).apply {
            setPadding(a.dp(14), a.dp(10), a.dp(4), a.dp(10))
            setOnClickListener {
                shown = !shown; text = if (shown) "verbergen" else "zeigen"
                field.inputType = InputType.TYPE_CLASS_TEXT or (if (shown) InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD else InputType.TYPE_TEXT_VARIATION_PASSWORD)
                field.setSelection(field.text.length)
            }
        })
        box.addView(fr, LinearLayout.LayoutParams(-1, -2).apply { topMargin = a.dp(14) })
        val btns = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
        fun b(t: String, main: Boolean, f: () -> Unit) = btns.addView(a.sportLabel(t, 15f, if (main) Col.WHITE else Sport.RED_SOFT, a.orbitron(true)).apply {
            gravity = Gravity.CENTER
            background = GradientDrawable().apply { setColor(if (main) tc(0xFF2A0D09.toInt()) else tc(0xFF0D0908.toInt())); setStroke(a.dp(2), if (main) Sport.RED else tc(0xFF5A4440.toInt())); cornerRadius = a.dpf(10f) }
            setOnClickListener { f() }
        }, LinearLayout.LayoutParams(0, a.dp(54), 1f).apply { if (btns.childCount > 0) leftMargin = a.dp(14) })
        b("ABBRECHEN", false) { closePw() }
        b("VERBINDEN", true) {
            val p = field.text.toString()
            if (p.length < (if (wep) 5 else 8)) { field.error = "zu kurz"; return@b }
            closePw(); addAndConnect(ssid, p, wep)
        }
        box.addView(btns, LinearLayout.LayoutParams(-1, -2).apply { topMargin = a.dp(16) })
        addView(box, LayoutParams(a.dp(560), -2, Gravity.TOP or Gravity.START).apply { leftMargin = a.dp(40); topMargin = a.dp(110) })
        pw = box
        field.requestFocus()
        field.postDelayed({ try { (a.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(field, 0) } catch (_: Exception) { } }, 150)
    }
}
