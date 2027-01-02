package com.molloy.vigo

import android.annotation.SuppressLint
import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.driver.UsbSerialProber
import java.io.File
import java.util.Date
import java.util.Locale
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** Hält die Verbindung zum USB-Adapter, solange das Radio läuft. Alles auf einem eigenen Faden. */
@SuppressLint("StaticFieldLeak")
object ObdLink {
    enum class Job { SCAN, SERIES, RECONNECT }
    private const val PERMISSION = "com.molloy.vigo.USB"
    private lateinit var c: Context
    private var thread: Thread? = null
    private val wake = LinkedBlockingQueue<Job>()
    private var asked: String? = null
    /** Vergebliche Versuche, den Adapter anzusprechen. Ohne Strom vom Auto schweigt er, darum nie ganz aufgeben. */
    @Volatile private var fails = 0
    @Volatile var status = "Kein Adapter am USB-Anschluss"; private set
    @Volatile var info = ""; private set
    @Volatile var stop = false
    @Volatile var busy = false; private set

    @Synchronized fun start(ctx: Context) {
        if (thread != null) return
        c = ctx.applicationContext
        val f = IntentFilter().apply { addAction(PERMISSION); addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED); addAction(UsbManager.ACTION_USB_DEVICE_DETACHED) }
        val r = object : BroadcastReceiver() { override fun onReceive(x: Context, i: Intent) { if (i.action != PERMISSION) { asked = null; fails = 0 }; wake.offer(Job.RECONNECT) } }
        if (Build.VERSION.SDK_INT >= 33) c.registerReceiver(r, f, Context.RECEIVER_EXPORTED) else c.registerReceiver(r, f)
        thread = Thread({ loop() }, "obd").apply { isDaemon = true; priority = Thread.MIN_PRIORITY + 1; start() }
    }
    fun run(j: Job) { if (busy) return; if (j == Job.RECONNECT) { asked = null; fails = 0 }; stop = false; wake.offer(j) }

    private fun loop() {
        while (true) {
            var pause = 15L
            try { pause = once() } catch (e: Exception) { log("Fehler: ${e.javaClass.simpleName} ${e.message}"); status = "Verbindung zum Adapter abgerissen" }
            busy = false; Obd.link(Obd.OFF)
            // Ein Auftrag ohne Verbindung verfällt, er weckt nur
            try { wake.poll(pause, TimeUnit.SECONDS) } catch (_: InterruptedException) { }
        }
    }

    /** Eine Verbindung von Anfang bis Ende; liefert die Pause bis zum nächsten Versuch in Sekunden. */
    private fun once(): Long {
        val usb = c.getSystemService(Context.USB_SERVICE) as UsbManager
        val drv = UsbSerialProber.getDefaultProber().findAllDrivers(usb).firstOrNull()
        if (drv == null) { status = "Kein Adapter am USB-Anschluss"; info = usb.deviceList.values.joinToString("\n") { "USB-Gerät ${id(it)}" }; return 60 }
        val dev = drv.device; info = "USB-Gerät ${id(dev)}, ${drv.javaClass.simpleName.removeSuffix("SerialDriver")}"
        if (!usb.hasPermission(dev)) {
            // nur einmal je Einstecken fragen
            if (asked != dev.deviceName) { asked = dev.deviceName; log("Frage nach USB-Erlaubnis, $info")
                usb.requestPermission(dev, PendingIntent.getBroadcast(c, 0, Intent(PERMISSION).setPackage(c.packageName), if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)) }
            status = "USB-Erlaubnis fehlt – am Radio auf OK tippen"; return 30
        }
        val con = usb.openDevice(dev) ?: run { status = "USB-Gerät lässt sich nicht öffnen"; return 15 }
        val port = drv.ports[0]
        try {
            port.open(con); status = "Adapter wird gesucht …"
            val s = ObdSession(Elm(PortWire(port), ::log).also { elm = it }, Obd, ::log)
            s.trace = ::trace; elm?.quiet = fails > 0
            if (!s.adapter()) { if (fails++ == 0) log("Adapter antwortet nicht, versuche es weiter ($info)"); status = "Adapter antwortet nicht. Steckt er im Auto?"; return if (fails < 10) 5 else 30 }
            if (fails > 0) log("Adapter antwortet wieder nach $fails Versuchen"); fails = 0; elm?.quiet = false
            return talk(s)
        } finally { elm = null; try { port.close() } catch (_: Exception) { }; try { con.close() } catch (_: Exception) { } }
    }
    private var elm: Elm? = null
    private var ids: List<Int> = emptyList()
    private fun id(d: UsbDevice) = "%04X:%04X".format(d.vendorId, d.productId)

    private fun talk(s: ObdSession): Long {
        Obd.link(Obd.ADAPTER)
        var tries = 0
        while (true) {
            // Bei ausgeschalteter Zündung antwortet das Auto nicht: weiter versuchen, aber nur die ersten Male mitschreiben
            elm?.quiet = tries >= 3
            val f = File(c.getExternalFilesDir(null), "obd.txt")
            if (f.exists()) {
                val l = f.readLines(); f.delete(); busy = true; stop = false; status = "${s.name}: Startversuche laufen …"
                elm?.let { Probe.run(it, l, ::log) { !stop } }; busy = false
                if (!s.adapter()) return 3
            }
            status = "${s.name}: suche Motorsteuergerät …"
            if (!s.ecu(tries % 4 == 3)) {
                Obd.link(Obd.ADAPTER); val v = s.volt() ?: s.volt()
                if (v == null) return 5
                Obd.put("bat", v); status = "${s.name}: Auto antwortet nicht. Zündung an? (${"%.1f".format(Locale.GERMANY, v)} V)"; tries++
                if (wake.poll(if (tries < 5) 5 else 10, TimeUnit.SECONDS) == Job.RECONNECT) return 0
                continue
            }
            tries = 0; Peaks.load(c); Obd.link(Obd.ECU); Obd.price = Tankbuch.all(c).lastOrNull()?.price ?: Float.NaN
            status = "Verbunden über ${s.proto}, ${s.pids.size + s.blocks.size} Werte gemeldet"
            s.ids21 = ids; s.codes(); var codesAt = SystemClock.elapsedRealtime()
            elm?.quiet = true
            while (s.misses < 5) {
                val j = wake.poll()
                if (j == Job.RECONNECT) return 0
                if (j != null) {
                    // Beides braucht die Leitung für sich allein, darum nur im Stand
                    if (Obd.get("kmh") > 0f) { status = "Volltest und Messreihe gehen nur im Stand"; continue }
                    busy = true; stop = false; elm?.quiet = false
                    val done = arrayOf(status)
                    val say = { x: String -> status = x; done[0] = x }
                    if (j == Job.SCAN) s.scan(say) { !stop } else s.series(60_000, say) { !stop }
                    if (stop) log("Abgebrochen")
                    ids = s.ids21; busy = false
                    // Adressen und Köpfe wieder auf den Normalbetrieb stellen
                    if (!s.adapter() || !s.ecu()) return 3
                    s.ids21 = ids; status = if (stop) "Abgebrochen, wieder verbunden" else done[0]; elm?.quiet = true
                }
                s.step(Obd.fast)
                if (SystemClock.elapsedRealtime() - codesAt > 300_000) { s.codes(); codesAt = SystemClock.elapsedRealtime(); Obd.price = Tankbuch.all(c).lastOrNull()?.price ?: Float.NaN }
            }
            log("Auto antwortet nicht mehr"); Obd.link(Obd.ADAPTER)
        }
    }

    private class PortWire(private val p: UsbSerialPort) : Wire {
        override fun baud(b: Int) { p.setParameters(b, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE); try { p.dtr = true; p.rts = true } catch (_: Exception) { } }
        override fun write(b: ByteArray) = p.write(b, 1000)
        override fun read(buf: ByteArray, ms: Int) = p.read(buf, ms)
    }

    // ---------- Protokoll ----------
    fun file(x: Context) = File(x.getExternalFilesDir(null), "obd.log")
    /** Rohwerte der Fahrt, ohne Ort. Höchstens zwei Dateien zu 5 MB, die ältere fällt weg. */
    private fun trace(s: String) { try { val f = File(c.getExternalFilesDir(null), "fahrt.log"); if (f.length() > 5_000_000) f.renameTo(File(f.path + ".alt")); f.appendText("%tF %<tT.%<tL ".format(Locale.US, Date()) + s + "\n") } catch (_: Exception) { } }
    private val tail = ArrayDeque<String>()
    fun lines(): List<String> = synchronized(tail) { tail.toList() }
    fun log(s: String) {
        val l = "%tF %<tT ".format(Locale.US, Date()) + s
        synchronized(tail) { tail.addLast(l.substring(11)); while (tail.size > 60) tail.removeFirst() }
        try { val f = file(c); if (f.length() > 2_000_000) f.renameTo(File(f.path + ".alt")); f.appendText(l + "\n") } catch (_: Exception) { }
    }
}

/** Android startet diese Seite beim Einstecken des Adapters; dadurch bleibt die USB-Erlaubnis bestehen. Sie zeigt nichts. */
class UsbActivity : Activity() {
    override fun onCreate(b: Bundle?) { super.onCreate(b); ReverseService.start(this); ObdLink.start(this); ObdLink.run(ObdLink.Job.RECONNECT); finish() }
}

/** Zustand der Verbindung, Volltest und Messreihe. Liest nur, stellt am Auto nichts um. */
class ObdActivity : Activity() {
    private val h = Handler(Looper.getMainLooper())
    private lateinit var top: TextView
    private lateinit var log: TextView
    private lateinit var scroll: ScrollView
    private lateinit var halt: TextView
    private var was = ""

    override fun onCreate(b: Bundle?) {
        super.onCreate(b); ObdLink.start(this)
        val root = android.widget.FrameLayout(this).apply { setBackgroundColor(Col.BG) }
        place(root, whiteHome(), 24, 12, 60, 46); place(root, plateButton("‹ Zurück") { finish() }, 96, 12, 120, 46); placeBadge(root)
        fun tx(size: Float, col: Int) = TextView(this).apply { textSize = size; setTextColor(col); typeface = exo(false) }
        place(root, tx(24f, Col.WHITE).apply { text = "OBD-Adapter"; typeface = exo(true); gravity = Gravity.CENTER_VERTICAL }, 236, 12, 400, 46)
        top = tx(20f, Col.WHITE); place(root, top, 26, 76, 1228, 92)
        val row = LinearLayout(this)
        fun btn(s: String, f: () -> Unit) = plateButton(s, f).also { row.addView(it, LinearLayout.LayoutParams(0, -1, 1f).apply { rightMargin = dp(12) }) }
        btn("Neu verbinden") { ObdLink.run(ObdLink.Job.RECONNECT) }
        btn("Volltest (nur lesen)") { ObdLink.run(ObdLink.Job.SCAN) }
        btn("Messreihe 60 s") { ObdLink.run(ObdLink.Job.SERIES) }
        btn("Warnung testen") { WarnGuard.start(this); WarnGuard.test() }
        halt = btn("Abbrechen") { ObdLink.stop = true }
        place(root, row, 26, 176, 1240, 60)
        log = tx(15f, 0xFFDDDDDD.toInt()).apply { typeface = android.graphics.Typeface.MONOSPACE }
        scroll = ScrollView(this).apply { addView(log) }; place(root, scroll, 26, 250, 1228, 456)
        setContentView(root)
    }
    private val tick = object : Runnable { override fun run() {
        top.text = ObdLink.status + "\n" + ObdLink.info + (if (ObdLink.busy) "" else "\nVolltest nur im Stand. Er liest nur und löscht nichts."); halt.alpha = if (ObdLink.busy) 1f else 0.4f
        val s = ObdLink.lines().joinToString("\n"); if (s != was) { was = s; log.text = s; scroll.post { scroll.fullScroll(android.view.View.FOCUS_DOWN) } }
        h.postDelayed(this, 500) } }
    override fun onResume() { super.onResume(); h.post(tick) }
    override fun onPause() { super.onPause(); h.removeCallbacks(tick) }
}
