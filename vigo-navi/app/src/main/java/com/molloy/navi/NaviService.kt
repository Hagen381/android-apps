package com.molloy.navi

import android.net.LocalSocket
import android.net.LocalSocketAddress
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipFile
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/**
 * Läuft über Shizuku mit Shell-Rechten in einem eigenen Prozess.
 *
 * Wartet im WLAN auf das Radio (TCP 27183 Video, 27184 Steuerung, UDP 27185 Suche).
 * Meldet sich das Radio, startet es den scrcpy-Server mit einem eigenen unsichtbaren
 * Bildschirm (1280 × 720) und reicht Video und Steuerung zwischen Radio und scrcpy durch.
 */
class NaviService(private val ctx: android.content.Context?) : INaviService.Stub() {
    constructor() : this(null)

    init {
        // Absturz festhalten, damit man nach einem Neustart sieht, woran es lag
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try { File(CRASH).appendText("\n" + Date() + " [" + t.name + "] " + e.stackTraceToString().take(3000)) } catch (_: Exception) { }
            exitProcess(1)
        }
    }

    companion object {
        const val SCRCPY_VERSION = "5.1"
        /** Bildrate des Mirrors im Kühlmodus (normal 30). */
        const val COOL_FPS = 15
        const val PORT_VIDEO = 27183
        const val PORT_CTRL = 27184
        const val PORT_FIND = 27185
        const val PORT_APPS = 27186
        const val PORT_UPDATE = 27187
        const val OWN_PKG = "com.molloy.navi"
        const val LICHT_PKG = "com.molloy.licht"
        /** Apps, die per WLAN aktualisiert werden dürfen (nur mit gleicher Signatur wie installiert). */
        val UPDATABLE = setOf(OWN_PKG, LICHT_PKG)

        /** Apps für „Mirror“, in dieser Reihenfolge (Name ohne Leerzeichen, klein). Gesperrte Apps kommen nicht rein. */
        val MIRROR_APPS = listOf("maps", "claude", "whatsapp", "outlook", "youtube", "spotify", "tubee", "greentuber", "duckduckgo")
        const val JAR = "/data/local/tmp/vigo-scrcpy.jar"
        const val LOGF = "/data/local/tmp/vigo-navi.log"
        const val CRASH = "/data/local/tmp/vigo-navi-crash.log"
    }

    @Volatile private var running = false
    @Volatile private var proc: Process? = null
    private val open = mutableListOf<java.io.Closeable>()
    private var videoSrv: ServerSocket? = null
    private var ctrlSrv: ServerSocket? = null
    private var findSock: DatagramSocket? = null
    private var appsSrv: ServerSocket? = null
    private var updSrv: ServerSocket? = null
    private var fahrtSrv: ServerSocket? = null
    /** Motorwerte der Fahrten vom Radio, kein Ort; der eigene Rechner holt sie ab. */
    private val fahrten by lazy { Fahrten(File("/data/local/tmp/vigo-fahrten"), ::log) }
    @Volatile private var appsCache: String? = null
    @Volatile private var appsTime = 0L
    private val log = ArrayDeque<String>()

    private fun log(s: String) = synchronized(log) {
        val line = SimpleDateFormat("HH:mm:ss", Locale.GERMANY).format(Date()) + "  " + s
        log.addLast(line)
        try { val f = File(LOGF); if (f.length() > 300_000) f.delete(); f.appendText(line + "\n") } catch (_: Exception) { }
        while (log.size > 40) log.removeFirst()
    }

    override fun destroy() { stop(); exitProcess(0) }

    override fun status(): String = synchronized(log) {
        (if (running) "BRÜCKE LÄUFT (Prozess als Benutzer ${android.os.Process.myUid()})\n" else "Brücke gestoppt\n") +
            log.joinToString("\n")
    }

    override fun start(apkPath: String): String {
        if (running) return "läuft schon"
        try {
            ZipFile(apkPath).use { z ->
                val e = z.getEntry("assets/scrcpy-server.jar") ?: return "scrcpy-Server fehlt in der App"
                z.getInputStream(e).use { i -> File(JAR).outputStream().use { o -> i.copyTo(o) } }
            }
        } catch (e: Exception) { return "Entpacken fehlgeschlagen: ${e.message}" }
        try {
            videoSrv = ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(PORT_VIDEO)) }
            ctrlSrv = ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(PORT_CTRL)) }
            findSock = DatagramSocket(null).apply { reuseAddress = true; broadcast = true; bind(InetSocketAddress(PORT_FIND)) }
            appsSrv = ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(PORT_APPS)) }
            updSrv = ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(PORT_UPDATE)) }
            fahrtSrv = ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(Fahrten.PORT)) }
        } catch (e: Exception) { closeServers(); return "Ports belegt: ${e.message}" }
        running = true
        log("Brücke gestartet, warte auf das Radio …")
        // Benachrichtigungs-Leser (Navi-Pfeil aus Maps) freischalten – nur die eigene App, nur Lesen
        thread { val r = sh2("cmd notification allow_listener com.molloy.navi/com.molloy.navi.NavListener 2>&1").trim(); log("Navi-Leser freigegeben" + if (r.isNotEmpty()) " ($r)" else "") }
        thread(name = "navwatch") { navWatch() }
        thread { for (p in listOf("ACCESS_FINE_LOCATION", "ACCESS_COARSE_LOCATION", "ACCESS_BACKGROUND_LOCATION")) sh2("pm grant com.molloy.navi android.permission.$p 2>&1") }
        thread(name = "find") { findLoop() }
        thread(name = "accept") { acceptLoop() }
        thread(name = "apps") { appsLoop() }
        thread(name = "updates") { updateLoop() }
        thread(name = "fahrten") { fahrtLoop() }
        thread(name = "btwache") { btWatchLoop() }
        thread(name = "kopfwache", isDaemon = true) { headWatchLoop() }
        thread(name = "hitze") { heatLoop() }
        return "gestartet"
    }

    override fun stop() {
        running = false
        endSession()
        closeServers()
        log("Brücke gestoppt")
    }

    /** Navi-Leser (Pfeil + Handy-GPS) gebunden halten: nach Updates bindet Android ihn manchmal nicht neu. */
    private fun navAlive(): Boolean = try {
        java.net.DatagramSocket().use { s -> s.soTimeout = 1500
            val q = "VIGONAVI-NAV?".toByteArray(); s.send(DatagramPacket(q, q.size, java.net.InetAddress.getLoopbackAddress(), NavListener.PORT))
            s.receive(DatagramPacket(ByteArray(64), 64)); true }
    } catch (_: Exception) { false }

    private fun navWatch() {
        Thread.sleep(20_000)
        var tries = 0
        while (running) {
            if (navAlive()) tries = 0
            else {
                tries++
                if (tries <= 4) sh2("cmd notification disallow_listener com.molloy.navi/com.molloy.navi.NavListener; sleep 1; cmd notification allow_listener com.molloy.navi/com.molloy.navi.NavListener 2>&1")
                if (tries <= 5) log("Navi-Leser nicht gebunden – binde neu (Versuch $tries)")
            }
            Thread.sleep(if (tries in 1..4) 15_000 else 60_000)
        }
    }

    private fun closeServers() {
        try { videoSrv?.close() } catch (_: Exception) { }
        try { ctrlSrv?.close() } catch (_: Exception) { }
        try { findSock?.close() } catch (_: Exception) { }
        try { appsSrv?.close() } catch (_: Exception) { }
        try { updSrv?.close() } catch (_: Exception) { }
        try { fahrtSrv?.close() } catch (_: Exception) { }
        videoSrv = null; ctrlSrv = null; findSock = null; appsSrv = null; updSrv = null; fahrtSrv = null
    }

    /** Antwortet auf die Suche des Radios, damit es die Adresse des Handys kennt. */
    private fun findLoop() {
        val buf = ByteArray(256)
        while (running) {
            try {
                val p = DatagramPacket(buf, buf.size)
                findSock?.receive(p) ?: break
                if (p.address.isLoopbackAddress && String(p.data, 0, p.length).startsWith("VIGONAVI-RADIO?")) {
                    // Für den Ruhemodus des Connectors: Auto an = Radio-Bluetooth verbunden oder Radio in den letzten 90 s gemeldet
                    val on = radioBtWasConnected || radioQuietMs() < 90_000
                    val b = "RADIO ${if (on) 1 else 0}".toByteArray()
                    try { findSock?.send(DatagramPacket(b, b.size, p.address, p.port)) } catch (_: Exception) { }
                    continue
                }
                if (p.address.isLoopbackAddress && String(p.data, 0, p.length).startsWith("VIGONAVI-PAUSE")) { radioTapAt = android.os.SystemClock.elapsedRealtime(); continue }
                lastRadioAt = android.os.SystemClock.elapsedRealtime()
                if (String(p.data, 0, p.length).startsWith("VIGONAVI-HALLO")) {
                    val hold = String(p.data, 0, p.length).trim().endsWith("1")
                    if (hold != btHold) { btHold = hold; log(if (hold) "Radio: Bluetooth aus oder von Hand getrennt – ich versuche nicht zu verbinden" else "Radio: Bluetooth wieder automatisch") }
                }
                radioSeen(p.address)
                if (String(p.data, 0, p.length).startsWith("VIGONAVI-HALLO")) { lichtWarm(); continue }
                // Feste Aktion ohne Parameter: Regenradar auf dem Mirror-Display öffnen
                if (String(p.data, 0, p.length).trim() == "VIGONAVI-RADAR") { thread { val vd = vdId; sh(if (vd >= 0) "am start --display $vd -n com.molloy.navi/.RadarActivity" else "am start -n com.molloy.navi/.RadarActivity"); log("Regenradar geöffnet (Display $vd)") }; continue }
                if (String(p.data, 0, p.length).trim() == "VIGONAVI-BT") { thread { btTries = 0; log("Radio: Bluetooth ist wieder da"); try { nudgeBt() } catch (_: Throwable) { } }; continue }
                if (String(p.data, 0, p.length).startsWith("VIGONAVI-RADIOAUS")) { thread { hotspotByUs = true; locByUs = true; log("Test: Radio aus"); radioOff() }; continue }
                if (String(p.data, 0, p.length).trim() == "VIGONAVI-KUEHL") { thread { coolTest = true; if (!startCool("Test")) { coolTest = false; log("Kühlmodus-Test: kein Mirror oder schon sparsam") } }; continue }
                if (String(p.data, 0, p.length).startsWith("VIGONAVI-HOTSPOT")) { thread { startHotspot(); log("Hotspot-Diagnose: " + sh2("cmd wifi help 2>&1 | grep -A8 \"start-softap\" | head -24; echo ===; dumpsys package com.android.shell | grep -iE \"TETHER|NETWORK_STACK|NETWORK_SETTINGS|WRITE_SETTINGS\" | head; echo ===; cmd wifi status 2>&1 | head -5").replace("\n", " | ").take(3000)) }; continue }
                val cmd = String(p.data, 0, p.length).trim()
                // Feste Aktionen ohne Parameter: Navigation zu Schnellziel 1 oder 2 auf der Mirror-Anzeige
                if (cmd == "VIGONAVI-ZIEL1" || cmd == "VIGONAVI-ZIEL2") {
                    val addr = p.address; val port = p.port
                    thread(name = "ziel") {
                        val b = startZiel(cmd.last() - '0').toByteArray()
                        try { findSock?.send(DatagramPacket(b, b.size, addr, port)) } catch (_: Exception) { }
                    }
                    continue
                }
                // Feste Aktionen ohne Parameter: Kopfhörer lauter / leiser
                if (cmd == "VIGONAVI-LAUTER" || cmd == "VIGONAVI-LEISER") {
                    val key = "${p.address.hostAddress}:${p.port}"
                    val now = android.os.SystemClock.elapsedRealtime()
                    // Das Radio schickt jedes Paket an mehrere Adressen – gleicher Absender-Port = derselbe Tastendruck
                    if (volSeen.put(key, now)?.let { now - it < 3000 } == true) continue
                    volSeen.values.removeAll { now - it > 3000 }
                    val b = headVolume(cmd == "VIGONAVI-LAUTER").toByteArray()
                    try { findSock?.send(DatagramPacket(b, b.size, p.address, p.port)) } catch (_: Exception) { }
                    continue
                }
                // Feste Aktion ohne Parameter: Einfügen-Taste auf der Radio-Anzeige
                if (cmd == "VIGONAVI-EINFUEGEN") {
                    val addr = p.address; val port = p.port
                    thread(name = "einfuegen") {
                        val b = paste().toByteArray()
                        try { findSock?.send(DatagramPacket(b, b.size, addr, port)) } catch (_: Exception) { }
                    }
                    continue
                }
                if (String(p.data, 0, p.length).startsWith("VIGONAVI-AUDIO ")) {
                    val arg = String(p.data, 0, p.length, Charsets.UTF_8).removePrefix("VIGONAVI-AUDIO ")
                    val addr = p.address; val port = p.port
                    // Das Radio schickt an mehrere Adressen: gleicher Absender-Port = derselbe Tastendruck
                    // Nachfragen (Antwort verloren gegangen) bekommen dieselbe Antwort noch einmal, geschaltet wird nur einmal
                    val key = "${addr.hostAddress}:$port $arg"; val now = android.os.SystemClock.elapsedRealtime()
                    audioSeen.entries.removeAll { now - it.value.first > 60_000 }
                    val old = audioSeen[key]
                    if (old != null) {
                        val b = old.second.toByteArray()
                        if (b.isNotEmpty()) try { findSock?.send(DatagramPacket(b, b.size, addr, port)) } catch (_: Exception) { }
                        continue
                    }
                    audioSeen[key] = now to ""
                    // Eigener Thread: Kopfhörer neu verbinden dauert einige Sekunden, die Brücke muss solange weiter antworten
                    thread(name = "audio") {
                        val r = audio(arg); audioSeen[key] = now to r
                        val b = r.toByteArray()
                        try { findSock?.send(DatagramPacket(b, b.size, addr, port)) } catch (_: Exception) { }
                    }
                } else                 if (String(p.data, 0, p.length).startsWith("VIGONAVI-STOP ")) {
                    // App beenden – nur Apps aus der Mirror-Liste, nichts anderes
                    val pkg = String(p.data, 0, p.length).removePrefix("VIGONAVI-STOP ").trim()
                    if (pkg.matches(Regex("[A-Za-z0-9_.]+")) && appsCache?.contains("\t$pkg\t") == true) {
                        sh("am force-stop $pkg"); log("App beendet: $pkg")
                    } else log("Beenden abgelehnt: $pkg")
                } else                 if (String(p.data, 0, p.length).startsWith("VIGONAVI-AKKU?")) {
                    if (btName.isEmpty()) btName = sh2("settings get secure bluetooth_name").trim().let { if (it == "null") "" else it }
                    val b = "AKKU ${akku()}\t$btName\t$heatLevel $heatTemp".toByteArray()
                    try { findSock?.send(DatagramPacket(b, b.size, p.address, p.port)) } catch (_: Exception) { }
                } else if (String(p.data, 0, p.length).startsWith("VIGONAVI-NAV?")) {
                    val addr = p.address; val port = p.port
                    thread(name = "navi") {
                        val b = navInfo().toByteArray(Charsets.UTF_8)
                        try { findSock?.send(DatagramPacket(b, b.size, addr, port)) } catch (_: Exception) { }
                    }
                } else                 if (String(p.data, 0, p.length).startsWith("VIGOLICHT-START")) {
                    val addr = p.address; val port = p.port
                    thread(name = "licht") {
                        val r = startLicht()
                        try { val b = r.toByteArray(); findSock?.send(DatagramPacket(b, b.size, addr, port)) } catch (_: Exception) { }
                    }
                } else                 if (String(p.data, 0, p.length).startsWith("VIGONAVI-LOG?")) {
                    val crash = try { File(CRASH).takeIf { it.exists() }?.readText()?.takeLast(2500) } catch (_: Exception) { null }
                    val prev = try { File(LOGF).readLines().let { z -> val ton = Regex("Kopfh|Ton |Audio|Musik|Bluetooth|Wiedergabe"); z.dropLast(25).filter { ton.containsMatchIn(it) && "Diagnose" !in it }.map { it.take(200) }.takeLast(45) + "---" + z.takeLast(25) }.joinToString("\n") } catch (_: Exception) { "" }
                    val r = (status() + "\n--- Datei-Protokoll ---\n" + prev + (if (crash != null) "\n--- Absturz ---\n" + crash else "")).toByteArray().let { if (it.size > 8000) it.copyOfRange(it.size - 8000, it.size) else it }
                    findSock?.send(DatagramPacket(r, r.size, p.address, p.port))
                } else                 if (String(p.data, 0, p.length).startsWith("VIGONAVI?")) {
                    val r = "VIGONAVI $PORT_VIDEO $PORT_CTRL FLEX TAKT".toByteArray()   // FLEX: Bildgröße lässt sich im Betrieb ändern; TAKT: Berührungen mit Zeit
                    findSock?.send(DatagramPacket(r, r.size, p.address, p.port))
                }
            } catch (_: Exception) { if (!running) break }
        }
    }



    /**
     * Update übers WLAN: Laptop schickt 8 Byte Länge + APK. Installiert wird nur eine APK von
     * Vigo Navi selbst, die mit demselben Schlüssel signiert ist wie die installierte App.
     */
    private fun updateLoop() {
        while (running) {
            val s = try { updSrv?.accept() ?: break } catch (_: Exception) { break }
            thread(name = "update") {
                var ok = false
                var updPkg = ""
                val f = File("/data/local/tmp/vigo-navi-update.apk")
                try {
                    s.use { sock ->
                        sock.soTimeout = 30000
                        val inp = java.io.DataInputStream(sock.getInputStream())
                        val out = sock.getOutputStream()
                        val len = inp.readLong()
                        if (len <= 0 || len > 60L * 1024 * 1024) { out.write("FEHLER Größe\n".toByteArray()); return@thread }
                        f.outputStream().use { o ->
                            val buf = ByteArray(64 * 1024); var left = len
                            while (left > 0) { val n = inp.read(buf, 0, minOf(buf.size.toLong(), left).toInt()); if (n < 0) throw java.io.EOFException(); o.write(buf, 0, n); left -= n }
                        }
                        val err = checkApk(f)
                        updPkg = lastPkg
                        if (err != null) { out.write("FEHLER $err\n".toByteArray()); log("Update abgelehnt: $err") }
                        else { out.write("OK installiere\n".toByteArray()); ok = true }
                        out.flush()
                    }
                } catch (e: Exception) { log("Update: ${e.message}") }
                if (ok) {
                    log("Update geprüft, installiere …")
                    val after = if (updPkg == OWN_PKG) "am start -n $OWN_PKG/.MainActivity" else "true"
                    sh("pm install -r ${f.path} > /data/local/tmp/vigo-navi-update.log 2>&1; rm -f ${f.path}; $after")
                    log("Update von $updPkg installiert")
                } else f.delete()
            }
        }
    }

    @Volatile private var lastPkg = ""

    private var awakeMode = ""
    /** Nummer der virtuellen Anzeige fürs Radio (-1 = keine). Sie hat einen eigenen Wach-Zustand. */
    @Volatile private var vdId = -1
    /** Handy wach halten, OHNE das Display wieder einzuschalten: Nutzeraktivität mit
     *  USER_ACTIVITY_FLAG_NO_CHANGE_LIGHTS. Klappt das nicht, notfalls wie bisher per Aufwachen-Taste. */
    private fun keepAwake() {
        // Nur die Radio-Anzeige wach halten. Das Handy selbst bleibt frei: man kann es normal benutzen,
        // und es geht danach wie gewohnt wieder aus.
        val vid = vdId
        if (vid >= 0 && displayActivity(vid)) return
        val ok = try {
            val pm = ctx?.getSystemService(android.os.PowerManager::class.java) ?: throw IllegalStateException("kein Context")
            android.os.PowerManager::class.java.getMethod("userActivity", Long::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
                .invoke(pm, android.os.SystemClock.uptimeMillis(), 0, 1)
            true
        } catch (e: Throwable) {
            if (awakeMode != "taste") log("Wachhalten ohne Licht geht nicht (${(e.cause ?: e).message}), nutze Aufwachen-Taste")
            false
        }
        // Die virtuelle Anzeige hat eine eigene Anzeigegruppe und schläft sonst nach der Bildschirmzeit ein (Bild schwarz).
        // Aufwachen-Taste gezielt an DIESE Anzeige: weckt nur sie, das Handy-Display bleibt aus.
        val id = vdId
        if (id >= 0 && !displayActivity(id)) sh("input -d $id keyevent KEYCODE_WAKEUP")
        if (!ok) { awakeMode = "taste"; sh("input keyevent KEYCODE_WAKEUP") }
        else if (awakeMode != "leise") { awakeMode = "leise"; log("Handy bleibt wach, Display bleibt aus") }
    }

    private var dispMode = ""
    /** Nutzeraktivität nur für die Anzeige [id] (IPowerManager.userActivity(displayId, …), ab Android 13).
     *  Hält ihre Anzeigegruppe wach, ohne das Handy-Display einzuschalten. */
    private fun displayActivity(id: Int): Boolean = try {
        val pm = ctx?.getSystemService(android.os.PowerManager::class.java) ?: throw IllegalStateException("kein Context")
        val fld = android.os.PowerManager::class.java.getDeclaredField("mService").apply { isAccessible = true }
        val svc = fld.get(pm)!!
        svc.javaClass.getMethod("userActivity", Int::class.javaPrimitiveType, Long::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
            .invoke(svc, id, android.os.SystemClock.uptimeMillis(), 0, 0)
        if (dispMode != "leise") { dispMode = "leise"; log("Radio-Anzeige $id bleibt wach (ohne Handy-Display)") }
        true
    } catch (e: Throwable) {
        if (dispMode != "taste") { dispMode = "taste"; log("Radio-Anzeige wach halten per Taste (${(e.cause ?: e).javaClass.simpleName}: ${(e.cause ?: e).message})") }
        false
    }

    private var mainlineInit = false
    /** Bluetooth-Adapter. Im Brücken-Prozess (app_process) fehlt die Mainline-Initialisierung, die Android
     *  sonst beim App-Start macht – ohne sie liefert Bluetooth null. Deshalb einmal nachholen. */
    @Synchronized private fun btAdapter(): android.bluetooth.BluetoothAdapter? {
        if (!mainlineInit) {
            mainlineInit = true
            try { Class.forName("android.app.ActivityThread").getDeclaredMethod("initializeMainlineModules").apply { isAccessible = true }.invoke(null) }
            catch (e: Throwable) { log("Bluetooth-Init: ${(e.cause ?: e).message}") }
        }
        return try { android.bluetooth.BluetoothManager::class.java.getDeclaredConstructor(android.content.Context::class.java).newInstance(ctx).adapter } catch (_: Throwable) { null }
            ?: android.bluetooth.BluetoothAdapter.getDefaultAdapter()
    }

    /** Fehlersuche: was steht der Brücke für Bluetooth und Audio zur Verfügung? */
    private fun audioDiag(): String {
        val sb = StringBuilder()
        fun t(name: String, f: () -> Any?) { sb.append(name).append("=").append(try { f()?.toString()?.take(1500) ?: "null" } catch (e: Throwable) { "!" + (e.cause ?: e).javaClass.simpleName + ":" + (e.cause ?: e).message?.take(80) }).append("\n") }
        t("ctx") { ctx?.packageName }
        t("svc") { ctx?.getSystemService("bluetooth") }
        t("def") { android.bluetooth.BluetoothAdapter.getDefaultAdapter() }
        t("bm") { android.bluetooth.BluetoothManager::class.java.getDeclaredConstructor(android.content.Context::class.java).newInstance(ctx).adapter }
        t("ad") { btAdapter() }
        t("geraete") { btAdapter()?.bondedDevices?.joinToString { (it.name ?: "?") + "(" + (try { it.javaClass.getMethod("isConnected").invoke(it) } catch (e: Throwable) { "!" + (e.cause ?: e).javaClass.simpleName }) + ")" } }
        t("aktiv") { btAdapter()?.let { a -> a.javaClass.getMethod("getActiveDevices", Int::class.javaPrimitiveType).invoke(a, 2) } }
        t("sm") { Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, "bluetooth_manager") }
        t("looper") { android.os.Looper.getMainLooper() }
        t("cmd") { sh2("cmd bluetooth_manager help 2>&1 | head -40").replace("\n", " | ") }
        t("audio") { sh2("cmd audio help 2>&1 | head -60").replace("\n", " | ").take(1500) }
        log("Audio-Diagnose:\n$sb")
        return "AUDIO DIAG " + sb.toString().take(400)
    }

    /** Audio-Ausgabe des Handys: „auto“ = Radio, „kopf“ = andere Bluetooth-Kopfhörer, „?“ = nur abfragen.
     *  Format: "<modus> <Radio-Name>". Antwort: "AUDIO <auto|kopf|?> <0|1 Kopfhörer verbunden> <Kopfhörer-Name>" oder "AUDIO FEHLER …". */
    @Suppress("MissingPermission")
    private fun audio(arg: String): String {
        val mode = arg.substringBefore(" ").trim(); val radioName = arg.substringAfter(" ", "").trim()
        if (radioName.isNotEmpty() && radioName != "x") try { File(File(LOGF).parentFile, "radio_bt").writeText(radioName) } catch (_: Exception) { }
        if (mode == "diag") return audioDiag()
        return try {
            val c = ctx ?: return "AUDIO FEHLER kein Context"
            val ad = btAdapter() ?: return "AUDIO FEHLER kein Bluetooth"
            fun connected(d: android.bluetooth.BluetoothDevice) = try { d.javaClass.getMethod("isConnected").invoke(d) as Boolean } catch (_: Throwable) { false }
            val con = ad.bondedDevices.filter { connected(it) }
            fun isRadio(d: android.bluetooth.BluetoothDevice) = radioName.isNotEmpty() && (d.name ?: "").equals(radioName, true)
            val radio = con.firstOrNull { isRadio(it) }
            val koepfe = con.filter { !isRadio(it) && it.bluetoothClass?.majorDeviceClass == android.bluetooth.BluetoothClass.Device.Major.AUDIO_VIDEO }
            // Mehrere Audiogeräte: das mit stehendem Musikkanal zuerst
            val kopf = koepfe.firstOrNull { musicOn(ad, it) == true } ?: koepfe.firstOrNull()
            val active = try {
                (ad.javaClass.getMethod("getActiveDevices", Int::class.javaPrimitiveType).invoke(ad, 2) as? List<*>)?.firstOrNull() as? android.bluetooth.BluetoothDevice
            } catch (_: Throwable) { null }
            if (mode == "auto" || mode == "kopf") {
                audioWishAt = android.os.SystemClock.elapsedRealtime()
                val target = if (mode == "auto") radio else kopf
                if (target == null) return if (mode == "kopf") "AUDIO FEHLER keine Kopfhörer verbunden" else "AUDIO FEHLER Radio nicht per Bluetooth verbunden"
                try {
                    val ok = synchronized(switchLock) { if (mode == "auto") toRadio(ad, target) else toHead(ad, target, true) }
                    log("Audio auf ${target.name}: ${if (ok) "umgeschaltet" else "NICHT umgeschaltet"} – ${musicState(ad)}")
                    if (!ok) return if (mode == "kopf") "AUDIO FEHLER Kopfhörer nehmen keine Musik an" else if (musicOn(ad, target) == false) "AUDIO FEHLER Musikverbindung zum Auto steht noch nicht – gleich noch mal tippen" else "AUDIO FEHLER Auto nimmt keine Musik an"
                } catch (e: Throwable) {
                    val m = "${(e.cause ?: e).javaClass.simpleName}: ${(e.cause ?: e).message}"
                    log("Audio umschalten verweigert: $m"); return "AUDIO FEHLER $m".take(300)
                }
            }
            val now = try { (ad.javaClass.getMethod("getActiveDevices", Int::class.javaPrimitiveType).invoke(ad, 2) as? List<*>)?.firstOrNull() as? android.bluetooth.BluetoothDevice } catch (_: Throwable) { active }
            val st = when { now == null -> "?"; isRadio(now) -> "auto"; else -> "kopf" }
            "AUDIO $st ${if (kopf != null) 1 else 0} ${kopf?.name ?: ""}".trim()
        } catch (e: Throwable) { "AUDIO FEHLER ${(e.cause ?: e).message}".take(300) }
    }

    // Schnellziele: nur im Speicher; die App liefert sie bei jedem Verbinden neu. Inhalt nie ins Protokoll schreiben (das ist im WLAN abrufbar).
    private val ziele = java.util.concurrent.ConcurrentHashMap<Int, String>()
    override fun ziel(nr: Int, ziel: String?) { if (nr in 1..2) ziele[nr] = (ziel ?: "").filter { !it.isISOControl() }.take(300) }

    /** Maps-Navigation zum gespeicherten Ziel auf der Mirror-Anzeige starten.
     *  Antwort: "ZIEL OK", "ZIEL LEER" (nicht festgelegt), "ZIEL KEINBILD" (Mirror noch nicht bereit) oder "ZIEL FEHLER". */
    private fun ortungAn(wer: String) {
        if (sh2("cmd location is-location-enabled").trim() == "true") return
        sh2("cmd location set-location-enabled true"); locByUs = true; log("$wer: Ortung eingeschaltet"); Thread.sleep(1500)
    }
    private fun startZiel(nr: Int): String {
        val z = ziele[nr].orEmpty()
        if (z.isEmpty()) { log("Schnellziel $nr: nicht festgelegt"); return "ZIEL LEER" }
        // Routen-Link statt google.navigation: Letzteres ignoriert Maps auf der Radio-Anzeige (getestet am 24.12.2026).
        // Labels wie „Zuhause“ löst Maps im Link nicht auf, es sucht sonst irgendeinen Ort dieses Namens – deshalb genaue Position.
        val uri = "https://www.google.com/maps/dir/?api=1&destination=" + android.net.Uri.encode(z) + "&travelmode=driving&dir_action=navigate"
        val vd = vdId
        if (vd < 0) return "ZIEL KEINBILD"
        val maps = "com.google.android.apps.maps"
        return try {
            // Ohne Ortung startet Maps keine Navigation. Sie geht mit „Radio aus“ wieder aus.
            ortungAn("Schnellziel $nr")
            // Einzelne Argumente statt Shell-Zeile: der gespeicherte Text kann keine Befehle auslösen
            val pr = ProcessBuilder("am", "start", "--display", "$vd", "-f", "0x10008000", "-a", "android.intent.action.VIEW", "-d", uri, "-p", maps).redirectErrorStream(true).start()
            val aus = pr.inputStream.bufferedReader().readText(); pr.waitFor()
            aus.lines().filter { it.startsWith("Warning") && "http" !in it }.forEach { log("Schnellziel $nr: " + it.take(160)) }
            val bad = aus.contains("Error")
            if (bad) { log("Schnellziel $nr: Maps startet nicht"); return "ZIEL FEHLER" }
            thread(name = "zielholen") {
                // Lief Maps schon auf dem Handy-Display, landet es manchmal dort: auf die Radio-Anzeige holen
                Thread.sleep(1500)
                topTasks()[0]?.takeIf { it.second.startsWith(maps) }?.let { sh2("am display move-stack ${it.first} $vd 2>&1"); log("Maps auf die Radio-Anzeige geholt") }
            }
            log("Schnellziel $nr gestartet (Display $vd)"); "ZIEL OK"
        } catch (e: Exception) { log("Schnellziel $nr: ${e.javaClass.simpleName}"); "ZIEL FEHLER" }
    }

    private val volSeen = HashMap<String, Long>()
    private val audioSeen = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, String>>()

    /** Medienlautstärke einen Schritt ändern – nur wenn der Ton wirklich auf den Kopfhörern liegt.
     *  Antwort: "LAUT <Stand> <Höchstwert>", "LAUTNEIN <auto|?>" oder "LAUTFEHLER …". */
    private fun headVolume(up: Boolean): String {
        val name = try { File(File(LOGF).parentFile, "radio_bt").readText().trim() } catch (_: Exception) { "" }
        if (name.isEmpty()) return "LAUTNEIN ?"
        val st = audio("? $name")
        if (!st.startsWith("AUDIO kopf")) return "LAUTNEIN " + (if (st.startsWith("AUDIO auto")) "auto" else "?")
        val out = sh2("cmd media_session volume --stream 3 --adj ${if (up) "raise" else "lower"} 2>&1; cmd media_session volume --stream 3 --get 2>&1")
        val m = Regex("""volume is (\d+) in range \[(\d+)\.\.(\d+)]""").findAll(out).lastOrNull()
        if (m == null) { log("Kopfhörer-Lautstärke: " + out.replace("\n", " | ").take(300)); return "LAUTFEHLER" }
        return "LAUT ${m.groupValues[1]} ${m.groupValues[3]}"
    }

    /** Genauer Akkustand in Prozent (-1 = unbekannt), plus „L“ wenn das Handy lädt. */
    private fun akku(): String = try {
        val p = ProcessBuilder("sh", "-c", "dumpsys battery").redirectErrorStream(true).start()
        val t = p.inputStream.bufferedReader().readText().also { p.waitFor() }
        val lvl = Regex("""\n\s*level: (\d+)""").find(t)?.groupValues?.get(1) ?: "-1"
        val ac = Regex("""powered: true""").containsMatchIn(t)
        lvl + (if (ac) " L" else "")
    } catch (_: Exception) { "-1" }

    // ---------- Hitzeschutz ----------
    // Alle 20 s Akkutemperatur und Wärmestufe des Handys prüfen.
    // Ab 42 °C (oder Android meldet „mittel“): Warnung und Kühlmodus (Mirror mit halber Bildrate). Ab 45 °C (oder „stark“): Mirror aus und gesperrt,
    // bis das Handy wieder unter 40 °C ist. Stufe und Temperatur gehen mit der Akku-Antwort ans Radio.
    @Volatile var heatLevel = 0
    @Volatile var heatTemp = 0
    /** Läuft die Mirror-Sitzung sparsam? Bleibt bis zum Ende der Sitzung so, damit das Bild nicht mehrfach unterbricht. */
    @Volatile private var coolSession = false
    /** Nur zum Testen (VIGONAVI-KUEHL): nächste Sitzung sparsam, auch wenn das Handy kühl ist. */
    @Volatile private var coolTest = false

    /** Die Bildrate lässt sich nicht im Lauf ändern: Sitzung beenden, das Radio verbindet sofort neu und holt die App zurück. */
    private fun startCool(why: String): Boolean {
        if (coolSession || vdId < 0 || open.isEmpty()) return false
        log("Kühlmodus an ($why) – Mirror startet mit $COOL_FPS Bildern/s neu")
        endSession()
        return true
    }
    private fun heatLoop() {
        while (running) {
            try {
                val bat = sh2("dumpsys battery")
                val t = (Regex("""temperature: (\d+)""").find(bat)?.groupValues?.get(1)?.toIntOrNull() ?: 0) / 10
                val th = Regex("""Thermal Status: (\d)""").find(sh2("dumpsys thermalservice 2>/dev/null | head -5"))?.groupValues?.get(1)?.toIntOrNull() ?: 0
                heatTemp = t
                val lvl = when {
                    t >= 45 || th >= 3 -> 2
                    heatLevel == 2 && t > 40 -> 2          // erst unter 40 °C wieder frei
                    t >= 42 || th >= 2 -> 1
                    heatLevel == 1 && t > 40 -> 1
                    else -> 0
                }
                if (lvl != heatLevel) {
                    val old = heatLevel; heatLevel = lvl
                    when (lvl) {
                        2 -> { log("Handy zu heiß ($t °C, Stufe $th) – Mirror aus"); endSession(); heatNote("Handy zu heiß ($t °C)", "Mirror ist aus, bis das Handy abgekühlt ist. Aus der Sonne nehmen, Ladekabel abziehen.") }
                        1 -> if (old == 0) { log("Handy warm ($t °C, Stufe $th)"); heatNote("Handy wird heiß ($t °C)", "Aus der Sonne nehmen, Ladekabel abziehen. Mirror läuft jetzt sparsamer, ab 45 °C geht er aus.") }
                        else -> { log("Handy abgekühlt ($t °C)"); sh("cmd notification cancel vigohitze 2>/dev/null") }
                    }
                }
                if (heatLevel == 1) startCool("$t °C, Stufe $th")
            } catch (_: Exception) { }
            try { Thread.sleep(20_000) } catch (_: InterruptedException) { break }
        }
    }
    private fun heatNote(title: String, text: String) {
        val q = { s: String -> "'" + s.replace("'", "") + "'" }
        sh("cmd notification post -S bigtext -t ${q(title)} vigohitze ${q(text)} 2>/dev/null")
    }

    /** Vigo Licht im Hintergrund starten: einmal von Akku-Einschränkungen ausnehmen, dann den Dienst starten. */
    /** Radio ist an: Vigo Licht vorab starten und wach halten, damit die Leuchten schon verbunden sind, wenn man sie braucht. */
    @Volatile private var lichtBusy = false
    private fun lichtWarm() {
        if (lichtBusy) return
        val installed = try { ctx?.packageManager?.getPackageInfo(LICHT_PKG, 0) != null } catch (_: Exception) { false }
        if (!installed) return
        lichtBusy = true
        thread(name = "licht-warm") {
            try {
                val alive = try {
                    DatagramSocket().use { s ->
                        s.soTimeout = 1000
                        val q = "VIGOLICHT ping".toByteArray()
                        s.send(DatagramPacket(q, q.size, java.net.InetAddress.getLoopbackAddress(), 47777))
                        val b = ByteArray(128); val r = DatagramPacket(b, b.size); s.receive(r); true
                    }
                } catch (_: Exception) { false }
                if (!alive) { log("Radio an – starte Vigo Licht vorab"); startLicht() }
            } finally { lichtBusy = false }
        }
    }

    private fun startLicht(): String {
        val out = try {
            val p = ProcessBuilder("sh", "-c", "cmd deviceidle whitelist +$LICHT_PKG >/dev/null 2>&1; am start-foreground-service -n $LICHT_PKG/.LightService 2>&1").redirectErrorStream(true).start()
            p.inputStream.bufferedReader().readText().also { p.waitFor() }.trim()
        } catch (e: Exception) { "Fehler: ${e.message}" }
        val ok = !out.contains("Error", true) && !out.contains("Exception", true)
        log("Vigo Licht starten: " + (if (ok) "ok" else out.take(200)))
        return if (ok) "VIGOLICHT OK" else "VIGOLICHT FEHLER " + out.take(300)
    }

    /** null = in Ordnung, sonst der Grund. */
    private fun checkApk(f: File): String? {
        val pm = ctx?.packageManager ?: return "kein Context"
        val flag = android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES
        val neu = pm.getPackageArchiveInfo(f.path, flag) ?: return "keine gültige APK"
        lastPkg = neu.packageName
        if (neu.packageName !in UPDATABLE) return "falsche App (${neu.packageName})"
        val alt = try { pm.getPackageInfo(neu.packageName, flag) } catch (_: Exception) { return "${neu.packageName} ist nicht installiert" }
        val a = alt.signingInfo?.apkContentsSigners?.map { it.toCharsString() }?.toSet() ?: return "Signatur alt fehlt"
        val n = neu.signingInfo?.apkContentsSigners?.map { it.toCharsString() }?.toSet() ?: return "Signatur neu fehlt"
        if (a != n) return "falsche Signatur"
        return null
    }

    /** Schickt dem Radio die Mirror-Apps, die auf dem Handy installiert sind: je Zeile „Name<TAB>Paket“. */
    private fun fahrtLoop() {
        thread(name = "fahrtstart") { try { fahrten.begin() } catch (_: Exception) { } }
        while (running) {
            val s = try { fahrtSrv?.accept() ?: break } catch (_: Exception) { break }
            thread(name = "fahrt") { try { fahrten.handle(s) } catch (e: Exception) { log("Fahrdaten: ${e.message}") } }
        }
    }

    private fun appsLoop() {
        while (running) {
            val s = try { appsSrv?.accept() ?: break } catch (_: Exception) { break }
            thread {
                try {
                    s.use { it.getOutputStream().write(mirrorApps().toByteArray()) }
                } catch (e: Exception) { log("App-Liste: ${e.message}") }
            }
        }
    }

    @Synchronized private fun mirrorApps(): String {
        val c = appsCache
        if (c != null && System.currentTimeMillis() - appsTime < 10 * 60_000) return c
        val cmd = "CLASSPATH=$JAR app_process / com.genymobile.scrcpy.Server $SCRCPY_VERSION" +
            " log_level=info list_apps=true cleanup=false video=false audio=false control=false"
        val out = try {
            val p = ProcessBuilder("sh", "-c", cmd).redirectErrorStream(true).start()
            p.inputStream.bufferedReader().readText().also { p.waitFor() }
        } catch (e: Exception) { log("App-Liste fehlgeschlagen: ${e.message}"); return "" }
        // Format: " - Name      paket" (lange Namen: Paket in der nächsten Zeile)
        val all = mutableListOf<Pair<String, String>>()
        var pending: String? = null
        val pair = Regex("""^(.*\S)\s{2,}(\S+)$""")
        for (line in out.lines()) {
            if (line.startsWith(" - ") || line.startsWith(" * ")) {
                val rest = line.substring(3)
                val m = pair.find(rest)
                if (m != null) { all += m.groupValues[1].trim() to m.groupValues[2]; pending = null } else pending = rest.trim()
            } else if (pending != null && line.isNotBlank()) {
                all += pending to line.trim(); pending = null
            }
        }
        fun norm(s: String) = s.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }
        val res = StringBuilder()
        for (key in MIRROR_APPS) {
            val hit = all.firstOrNull { norm(it.first) == key }
                ?: if (key == "youtube") null else all.firstOrNull { norm(it.first).startsWith(key) }
            if (hit != null) res.append(hit.first).append('\t').append(hit.second).append('\t').append(icon(hit.second)).append('\n')
        }
        log("Mirror-Apps: " + res.lines().filter { it.isNotBlank() }.joinToString(", ") { it.substringBefore('\t') })
        // Leere Liste nicht merken (z. B. wenn der Abruf gestört wurde), beim nächsten Mal neu versuchen
        if (res.isNotEmpty()) { appsCache = res.toString(); appsTime = System.currentTimeMillis() }
        return res.toString()
    }

    private fun acceptLoop() {
        while (running) {
            val v = try { videoSrv?.accept() ?: break } catch (_: Exception) { break }
            try { v.tcpNoDelay = true } catch (_: Exception) { }  // Bilder sofort senden, nicht sammeln
            try { v.sendBufferSize = 32 * 1024 } catch (_: Exception) { }  // kleiner Puffer: bei schwachem WLAN Bilder auslassen statt stauen
            log("Radio verbunden: ${v.inetAddress.hostAddress}")
            if (heatLevel >= 2) { log("Mirror abgelehnt – Handy zu heiß ($heatTemp °C)"); try { v.close() } catch (_: Exception) { }; continue }
            endSession()
            try { session(v) } catch (e: Exception) { log("Fehler: ${e.message}") }
            endSession()
            log("Sitzung beendet")
        }
    }

    private fun session(radioVideo: Socket) {
        open += radioVideo
        // Handy wecken (Entsperren nicht nötig) und während der Sitzung wach halten, sonst zeichnet es nichts
        // War das Handy aus, wecken wir es nur für die Radio-Anzeige und schalten das Handy-Display wieder aus.
        // Benutzt es jemand gerade, bleibt es an – auch beim Neuverbinden und am Ende.
        // Taste gedrückt, während das Handy nur für Mirror dunkel war = Handy soll angehen: Display anlassen
        val keep = keepPanelNext; keepPanelNext = false
        val wasAsleep = !keep && !powerState().contains("mWakefulness=Awake")
        panelOffByUs = wasAsleep
        if (keep) log("Taste gedrückt – Handy bleibt an, Mirror läuft weiter")
        sh("input keyevent KEYCODE_WAKEUP")
        if (wasAsleep) thread(name = "displayaus") {
            for (wait in listOf(1500L, 4000L)) {
                Thread.sleep(wait)
                var n = 0
                while (ctrlOut == null && n++ < 20) Thread.sleep(250)
                panelOff()
            }
        } else log("Handy ist in Benutzung – Display bleibt an")
        val awake = java.util.concurrent.atomic.AtomicBoolean(true)
        thread(name = "wach") {
            while (awake.get()) {
                Thread.sleep(3000)
                if (!awake.get()) break
                // Ein/Aus-Taste am Handy legt auch die Radio-Anzeige schlafen: dann Sitzung neu aufbauen (Radio verbindet sofort neu)
                if (!powerState().contains("mWakefulness=Awake")) {
                    // War das Display nur für Mirror aus, wollte man das Handy einschalten; sonst wurde es gesperrt
                    keepPanelNext = panelOffByUs
                    log(if (panelOffByUs) "Taste gedrückt – Handy einschalten, verbinde neu" else "Handy per Taste gesperrt – verbinde neu")
                    endSession(); break
                }
                keepAwake()
            }
        }
        try { sessionInner(radioVideo) } finally {
            awake.set(false)
            // Handy wieder schlafen legen – nur wenn es vorher aus war
            if (wasAsleep) { sh("input keyevent KEYCODE_SLEEP"); log("Handy wieder gesperrt") }
        }
    }

    private fun powerState(): String = sh2("dumpsys power | grep -iE \"mWakefulness=|wakefulness=|mHoldingDisplaySuspendBlocker|Display Power: state\" | head -8").replace("\n", " | ").replace(Regex("\\s+"), " ").take(400)

    private fun sh(c: String) { try { Runtime.getRuntime().exec(arrayOf("sh", "-c", c)).waitFor() } catch (_: Exception) { } }

    private fun sessionInner(radioVideo: Socket) {
        // Alten Server beenden, dann neu starten
        try { Runtime.getRuntime().exec(arrayOf("sh", "-c", "pkill -f tunnel_forward=true")).waitFor() } catch (_: Exception) { }
        vdId = -1
        val cool = heatLevel >= 1 || coolTest; coolTest = false; coolSession = cool
        if (cool) log("Kühlmodus: $COOL_FPS Bilder/s")
        val cmd = "CLASSPATH=$JAR app_process / com.genymobile.scrcpy.Server $SCRCPY_VERSION" +
            " log_level=info tunnel_forward=true audio=false control=true" +
            " new_display=1192x720/160 vd_system_decorations=false display_ime_policy=local vd_destroy_content=false keep_active=true flex_display=true" +
            " send_device_meta=false send_dummy_byte=false clipboard_autosync=false" +   // Kopiertes nicht ans Radio schicken
            (if (cool) " video_bit_rate=1000000 max_fps=$COOL_FPS" else " video_bit_rate=1500000 max_fps=30") + " cleanup=false"
        val p = ProcessBuilder("sh", "-c", cmd).redirectErrorStream(true).start()
        proc = p
        thread(name = "scrcpy-log") {
            try { p.inputStream.bufferedReader().forEachLine { line ->
                log("scrcpy: $line")
                Regex("""New display: .*\(id=(\d+)\)""").find(line)?.let { vdId = it.groupValues[1].toInt() }
            } } catch (_: Exception) { }
        }
        // scrcpy wartet auf zwei Verbindungen: erst Video, dann Steuerung
        val lv = connectLocal() ?: throw IllegalStateException("scrcpy-Server antwortet nicht")
        val lc = connectLocal() ?: throw IllegalStateException("scrcpy-Steuerung antwortet nicht")
        open += lv; open += lc
        try { lv.receiveBufferSize = 32 * 1024 } catch (_: Exception) { }  // auch hier kein großer Stau
        log("scrcpy läuft, sende Bild")

        // Trennt das Radio, alles schließen (sonst hängt die Brücke, solange sich das Bild nicht ändert)
        val cut = {
            log("Radio getrennt, räume auf")
            for (l in listOf(lv, lc)) { try { l.shutdownInput() } catch (_: Exception) { }; try { l.shutdownOutput() } catch (_: Exception) { } }
            listOf<java.io.Closeable>(lv, lc, radioVideo).forEach { try { it.close() } catch (_: Exception) { } }
            proc?.let { try { it.destroy() } catch (_: Exception) { } }
        }
        thread(name = "watch") { try { radioVideo.getInputStream().read() } catch (_: Exception) { }; cut() }
        // Steuerverbindung des Radios (darf auch fehlen)
        thread(name = "ctrl") {
            try {
                ctrlSrv?.soTimeout = 15000
                val c = ctrlSrv?.accept() ?: return@thread
                try { c.tcpNoDelay = true } catch (_: Exception) { }
                open += c
                log("Steuerung verbunden")
                thread { pipe(lc.inputStream, c.getOutputStream()) }
                linkWatch(c)
                ctrlOut = lc.outputStream
                pipeCtrl(c.getInputStream(), lc.outputStream)
                ctrlOut = null
                cut()
            } catch (e: Exception) { log("Steuerung: ${e.message}") }
        }
        // Video: scrcpy → Radio (blockiert, bis eine Seite trennt)
        pipeVideo(lv.inputStream, radioVideo.getOutputStream())
    }


    @Volatile private var lastTouch = 0L
    @Volatile private var moveHelpLogged = false

    /** Oberste Aufgabe je Anzeige: Anzeige-Nr. → (Aufgaben-Nr., Paket). */
    private fun topTasks(): Map<Int, Pair<Int, String>> {
        val res = HashMap<Int, Pair<Int, String>>()
        var disp = -1
        val dRe = Regex("""^\s*Display #(\d+)""")
        val tRe = Regex("""\* Task\{\S+ #(\d+) .*?A=\d+:(\S+)""")
        for (line in sh2("dumpsys activity activities 2>/dev/null | grep -E \"Display #|\\* Task\\{\"").lines()) {
            dRe.find(line)?.let { disp = it.groupValues[1].toInt(); return@let }
            if (disp >= 0 && !res.containsKey(disp)) tRe.find(line)?.let { res[disp] = it.groupValues[1].toInt() to it.groupValues[2] }
        }
        return res
    }

    /** Kartenlink [uri] auf der Radio-Anzeige [vd] neu öffnen, siehe [MapsLink]. */
    private fun locked() = Regex("""\(id=0,[^\n]*deviceLocked=(\d)""").find(sh2("dumpsys trust"))?.groupValues?.get(1) == "1"
    private fun openMapsLink(vd: Int, uri: String) {
        // Einzelne Argumente statt Shell-Zeile: der Link kann keine Befehle auslösen. Sein Inhalt kommt nicht ins Protokoll.
        var art = when { uri.startsWith("geo:", true) -> "Position"; MapsLink.isShort(uri) -> "Kurzlink"; "destination=" in uri -> "Route"; else -> "Weblink" }
        fun start(u: String, vararg to: String): String? {
            ownStart = android.os.SystemClock.elapsedRealtime()
            val pr = ProcessBuilder("am", "start", "--display", "$vd", "-f", "0x10008000", "-a", "android.intent.action.VIEW", "-d", u, *to).redirectErrorStream(true).start()
            val out = pr.inputStream.bufferedReader().readText(); pr.waitFor()
            return out.lineSequence().firstOrNull { "Error" in it }?.replace(Regex("""\S*(:/|geo:)\S*"""), "…")?.take(120)
        }
        try {
            var u = uri
            if (art == "Kurzlink") { val x = MapsLink.expand(uri); if (x != null) { u = x; art = "Kurzlink, aufgelöst" } else log("Kurzlink ließ sich nicht auflösen") }
            if (locked()) { val r = MapsLink.asRoute(u); if (r != null) { u = r; art += ", Handy gesperrt: als Route"; ortungAn("Maps-Link") } else if ("Route" !in art) art += ", Handy gesperrt" }
            var bad = start(u, "-p", MapsLink.PKG)
            // Nimmt Maps ihn so nicht, entscheidet Android, welche App ihn öffnet – besser als gar nichts
            if (bad != null) { log("Maps-Link ($art): $bad"); bad = start(u); art += ", ohne feste App" }
            log("Maps-Link ($art) " + if (bad != null) "ließ sich nicht öffnen: $bad" else "auf der Radio-Anzeige geöffnet")
            Thread.sleep(1500)
            topTasks()[0]?.takeIf { it.second.startsWith(MapsLink.PKG) }?.let { sh2("am display move-stack ${it.first} $vd 2>&1"); log("Maps auf die Radio-Anzeige geholt") }
        } catch (e: Exception) { log("Maps-Link ($art): ${e.javaClass.simpleName}") }
    }
    /** Kartenlink, der nach der letzten Berührung am Radio geöffnet wurde. */
    private fun newMapsLink(sinceTouchMs: Long, why: Boolean = false): String? {
        val c = java.util.Calendar.getInstance(); val dump = sh2("dumpsys activity starter 2>/dev/null")
        val now = c.get(java.util.Calendar.HOUR_OF_DAY) * 3600 + c.get(java.util.Calendar.MINUTE) * 60 + c.get(java.util.Calendar.SECOND); val max = (sinceTouchMs / 1000).toInt() + 1
        return if (why) MapsLink.why(dump, now, max) else MapsLink.find(dump, now, max)
    }

    /**
     * Links aus Mirror-Apps: Öffnet ein Tipp auf dem Radio eine App auf dem Handy-Display
     * (Browser, Maps …), wird sie auf die Radio-Anzeige verschoben. Nur kurz nach einem Tipp am Radio,
     * damit normale Bedienung am Handy unberührt bleibt.
     */
    @Volatile private var ownStart = 0L          // die Brücke öffnet selbst gerade einen Link
    @Volatile private var watching = false
    /** App-Start auf dem Handy: Kartenlink kurz nach einem Tipp am Radio abfangen und gleich auf der Radio-Anzeige öffnen. */
    private fun onStart(i: android.content.Intent, pkg: String): Boolean {
        val t = android.os.SystemClock.elapsedRealtime(); val vd = vdId
        if (vd < 0 || t - ownStart < 4000 || t - lastTouch > 10_000) return true
        val d = i.dataString; val maps = pkg == MapsLink.PKG
        val u = if (d != null && (maps || i.action == android.content.Intent.ACTION_VIEW)) MapsLink.direct(d, pkg) else null
        if (u == null) {
            if (maps || i.action == android.content.Intent.ACTION_VIEW || i.action == android.content.Intent.ACTION_CHOOSER) { val a = i.action?.substringAfterLast('.') ?: "ohne"; thread { log("App-Start ohne Kartenlink: $pkg, Aktion $a, ${MapsLink.shape(d)}") } }
            return true
        }
        ownStart = t; lastTouch = 0
        thread { log("Maps-Link abgefangen: ${MapsLink.shape(d)}"); openMapsLink(vd, u) }
        return false
    }

    /** Gilt für eine Sitzung, bis [c] (Steuerverbindung des Radios) zu ist. Nur der zuletzt gestartete Wächter darf sich abmelden, sonst nähme eine alte Sitzung der neuen den Wächter weg. */
    private val wachSperre = Any(); private var wachAktuell: StartWatch? = null
    private fun linkWatch(c: Socket) = thread(name = "linkwache") {
        val w = try { StartWatch(::onStart).also { synchronized(wachSperre) { it.on(); wachAktuell = it; watching = true }; log("Startwache für Kartenlinks an") } } catch (e: Throwable) { log("Startwache geht nicht: ${(e.cause ?: e).javaClass.simpleName}"); null }
        try { linkLoop(c) } catch (e: Exception) { log("Linkwache: ${e.javaClass.simpleName}") } finally { synchronized(wachSperre) { if (w != null && wachAktuell === w) { watching = false; wachAktuell = null; try { w.off() } catch (_: Throwable) { } } } }
    }

    private fun linkLoop(c: Socket) {
        var mapsSeen = 0L   // Berührung, deren Kartenlink schon geöffnet ist
        var touch = 0L; var first = 0L   // letzte Berührung und Beginn der Berührungsfolge
        if (!moveHelpLogged) { moveHelpLogged = true; log("Verschiebe-Befehle: " + sh2("am help 2>&1 | grep -iE -A1 \"move-stack|move-task|move-root\" | head -8").replace("\n", " | ").take(600)) }
        var prev = topTasks()[0]
        val skip = listOf("com.sec.android.app.launcher", "com.android.systemui", "com.molloy.")
        while (running && !c.isClosed) {
            Thread.sleep(700)
            val vd = vdId
            if (vd < 0) continue   // die Radio-Anzeige entsteht oft erst kurz nach der Steuerverbindung
            // Kartenlinks zuerst; der Umweg über den Browser darf etwas dauern
            // Weitere Tipps nach dem Link dürfen ihn nicht veralten lassen: gezählt wird ab Beginn der Folge, höchstens 15 s
            val lt = lastTouch
            if (lt > touch) { if (lt - touch > 5000 || touch == mapsSeen) first = lt; touch = lt }
            val clock = android.os.SystemClock.elapsedRealtime(); val ago = clock - touch; val since = (clock - first).coerceAtMost(15_000L)
            if (!watching && touch > 0 && touch != mapsSeen && ago < 10_000) {
                val u = newMapsLink(since)
                if (u != null) { mapsSeen = touch; lastTouch = 0; openMapsLink(vd, u); prev = topTasks()[0]; continue }
            }
            if (android.os.SystemClock.elapsedRealtime() - lastTouch > 6000) { prev = null; continue }
            if (prev == null) { prev = topTasks()[0]; continue }
            val tops = topTasks()
            val now = tops[0] ?: continue
            // Ist die bisher oberste Handy-App selbst aufs Radio gewandert (Neustart im Kühlmodus), kommt darunter
            // nur eine ältere App zum Vorschein – das ist kein geöffneter Link.
            if (now.first != prev.first && tops[vd]?.first == prev.first) { prev = now; continue }
            if (now.first != prev.first && skip.none { now.second.startsWith(it) } && vd >= 0) {
                val r = sh2("am display move-stack ${now.first} $vd 2>&1").trim()
                log("Link geöffnet: ${now.second} → Radio-Anzeige" + if (r.isNotEmpty()) " ($r)" else "")
                if (now.second.startsWith(MapsLink.PKG)) log("Maps ohne Kartenlink: " + newMapsLink(since, true))
                lastTouch = 0
            }
            prev = now
        }
    }

    @Volatile private var navWay = ""
    @Volatile private var navIconKey = ""
    @Volatile private var navIconB64 = ""

    /**
     * Aktueller Navi-Hinweis aus der Benachrichtigung von Google Maps:
     * "VIGONAVI-NAV\tTitel\tText\tUntertitel\tSymbol(PNG, Base64)" oder "VIGONAVI-NAV-", wenn Maps nicht navigiert.
     */
    private fun navInfo(): String {
        try {
            val b = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, "notification") as android.os.IBinder
            val inm = Class.forName("android.app.INotificationManager\$Stub").getMethod("asInterface", android.os.IBinder::class.java).invoke(null, b)
            val m = inm.javaClass.methods.first { it.name == "getActiveNotificationsWithAttribution" }
            @Suppress("UNCHECKED_CAST")
            val arr = m.invoke(inm, "com.android.shell", null) as Array<android.service.notification.StatusBarNotification>
            val sbn = arr.filter { it.packageName == "com.google.android.apps.maps" && (it.notification.flags and android.app.Notification.FLAG_ONGOING_EVENT) != 0 }
                .firstOrNull { !it.notification.extras.getCharSequence(android.app.Notification.EXTRA_TITLE).isNullOrBlank() }
                ?: return "VIGONAVI-NAV-"
            val ex = sbn.notification.extras
            fun t(k: String) = (ex.getCharSequence(k)?.toString() ?: "").replace('\t', ' ').replace('\n', ' ').trim()
            val title = t(android.app.Notification.EXTRA_TITLE)
            val text = t(android.app.Notification.EXTRA_TEXT).ifEmpty { t(android.app.Notification.EXTRA_BIG_TEXT) }
            val sub = t(android.app.Notification.EXTRA_SUB_TEXT)
            if (navWay != "api") { navWay = "api"; log("Navi-Hinweis: Maps-Benachrichtigung gefunden") }
            // Abbiege-Pfeil: großes Symbol der Benachrichtigung, als PNG nur bei Änderung neu bauen
            val icon = sbn.notification.getLargeIcon()
            val key = "${sbn.key}|$title"
            if (key != navIconKey) {
                navIconKey = key
                navIconB64 = try {
                    val d = icon?.loadDrawable(ctx ?: throw IllegalStateException()) ?: throw IllegalStateException()
                    val bmp = android.graphics.Bitmap.createBitmap(96, 96, android.graphics.Bitmap.Config.ARGB_8888)
                    d.setBounds(0, 0, 96, 96); d.draw(android.graphics.Canvas(bmp))
                    val out = java.io.ByteArrayOutputStream(); bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
                    android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP)
                } catch (_: Exception) { "" }
            }
            return "VIGONAVI-NAV\t$title\t$text\t$sub\t$navIconB64"
        } catch (e: Exception) {
            if (navWay != "dump") { navWay = "dump"; log("Navi-Hinweis über Systemabfrage (${e.cause?.javaClass?.simpleName ?: e.javaClass.simpleName})") }
        }
        // Ersatzweg: Textausgabe des Systems lesen
        val out = sh2("dumpsys notification --noredact 2>/dev/null | grep -A60 \"pkg=com.google.android.apps.maps\" | grep -E \"android\\.(title|text|subText)=\" | head -3")
        fun f(k: String) = Regex("""android\.$k=\S+ \((.*)\)""").find(out)?.groupValues?.get(1)?.trim() ?: ""
        val title = f("title")
        return if (title.isEmpty()) "VIGONAVI-NAV-" else "VIGONAVI-NAV\t$title\t${f("text")}\t${f("subText")}\t"
    }

    @Volatile private var ctrlOut: OutputStream? = null
    @Volatile private var keepPanelNext = false
    @Volatile private var panelOffByUs = false
    private val ctrlLock = Any()

    /** Steuerbefehle Radio → scrcpy; gesperrt, damit eigene Befehle der Brücke nicht dazwischenrutschen. */
    private val touchIn = java.util.concurrent.atomic.AtomicInteger(); private val touchOut = java.util.concurrent.atomic.AtomicInteger(); @Volatile private var touchWait = 0L
    /** Zahl der Berührungen seit der letzten Zeile (nie deren Ort), um einen tauben Mirror zu erkennen. */
    private fun touchStat(): String { val a = touchIn.getAndSet(0); val b = touchOut.getAndSet(0); val w = touchWait; touchWait = 0; return if (a + b == 0) "" else ", Berührungen $a an / $b weiter, Takt bis $w ms" }
    private fun pipeCtrl(i: InputStream, o: OutputStream) {
        val buf = ByteArray(16 * 1024); val takt = TouchTakt()
        // Lesen und Weitergeben getrennt: Die Ankunftszeit muss stimmen, auch während eine Berührung auf ihren Takt wartet
        val q = java.util.concurrent.LinkedBlockingQueue<Pair<Long, ByteArray>>()
        val w = thread(name = "takt") {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY)
            try {
                while (true) {
                    val (due, b) = q.take(); if (b.isEmpty()) break
                    val ms = due - android.os.SystemClock.uptimeMillis(); if (ms > 0) Thread.sleep(ms)
                    synchronized(ctrlLock) { o.write(b); o.flush() }
                    if (b[0].toInt() == 2) { touchOut.incrementAndGet(); if (ms > touchWait) touchWait = ms }
                }
            } catch (e: Exception) { log("Steuerung, Weitergabe: ${e.javaClass.simpleName}") }
        }
        try {
            val split = TouchTakt.Split { b ->
                var due = 0L
                // Nur echte Berührungen (Typ 2) zählen, nicht App-Start (16) oder Größenänderung (21)
                if (b[0].toInt() == 2) {
                    lastTouch = android.os.SystemClock.elapsedRealtime(); touchIn.incrementAndGet()
                    val t = TouchTakt.time(b, 0)
                    if (t > 0) { TouchTakt.clearTime(b, 0); due = takt.due(t, android.os.SystemClock.uptimeMillis()) }
                }
                q.put(due to b)
            }
            while (w.isAlive) {
                val n = i.read(buf)
                if (n < 0) break
                split.feed(buf, n)
            }
        } catch (_: Exception) { }
        q.put(0L to ByteArray(0)); w.join(1000)
    }

    /**
     * Einfügen in das aktive Textfeld der Radio-Anzeige. Der Inhalt der Zwischenablage wird weder gelesen noch protokolliert.
     * Bei gesperrtem Handy meldet Android allen Apps eine leere Zwischenablage – dann sagen wir das dem Radio.
     */
    private fun paste(): String {
        val vd = vdId
        if (vd < 0) return "EINFUEGEN KEINBILD"
        val lock = Regex("""\(id=0,[^\n]*deviceLocked=(\d)""").find(sh2("dumpsys trust"))?.groupValues?.get(1)
        if (lock == "1") { log("Einfügen: Handy ist gesperrt"); return "EINFUEGEN GESPERRT" }
        sh("input -d $vd keyevent KEYCODE_PASTE")
        log("Einfügen gesendet" + if (lock == null) " (Sperre nicht erkennbar)" else "")
        return "EINFUEGEN OK"
    }

    /** Handy-Display aus (scrcpy SET_DISPLAY_POWER false); die Radio-Anzeige läuft weiter. */
    private fun panelOff() {
        val o = ctrlOut ?: return
        try { synchronized(ctrlLock) { o.write(byteArrayOf(10, 0)); o.flush() } } catch (_: Exception) { }
    }

    /** App-Symbol als PNG (128 px), Base64 – leer, wenn es nicht geht. */
    private fun icon(pkg: String): String = try {
        val pm = ctx?.packageManager ?: throw IllegalStateException("kein Context")
        val d = pm.getApplicationIcon(pkg)
        val bmp = android.graphics.Bitmap.createBitmap(128, 128, android.graphics.Bitmap.Config.ARGB_8888)
        val cv = android.graphics.Canvas(bmp)
        d.setBounds(0, 0, 128, 128); d.draw(cv)
        val out = java.io.ByteArrayOutputStream()
        bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
        android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP)
    } catch (e: Exception) { log("Symbol $pkg: ${e.message}"); "" }

    private fun connectLocal(): LocalSocket? {
        repeat(60) {
            try {
                return LocalSocket().apply { connect(LocalSocketAddress("scrcpy")) }
            } catch (_: Exception) { Thread.sleep(100) }
        }
        return null
    }

    /** Wie pipe(), misst aber alle 10 s: Datenmenge, Warten aufs Bild (Handy) und aufs Senden (WLAN). */
    private fun pipeVideo(i: InputStream, o: OutputStream) {
        val buf = ByteArray(64 * 1024)
        var bytes = 0L; var rWait = 0L; var wWait = 0L; var t = System.currentTimeMillis()
        try {
            while (true) {
                val a = System.nanoTime()
                val n = i.read(buf)
                val b = System.nanoTime()
                if (n < 0) break
                o.write(buf, 0, n); o.flush()
                val c = System.nanoTime()
                bytes += n; rWait += (b - a) / 1_000_000; wWait += (c - b) / 1_000_000
                val now = System.currentTimeMillis()
                if (now - t >= 10_000) {
                    val dp = sh2("dumpsys power")
                    val wake = Regex("mWakefulness=(\\w+)").find(dp)?.groupValues?.get(1) ?: "?"
                    val groups = Regex("""groupId=(\d+)[^\n]*?wakefulness=(\w+)""").findAll(dp).joinToString(" ") { "G${it.groupValues[1]}=${it.groupValues[2]}" }
                    log("10s: ${bytes / 1024} KB gesendet, Warten aufs Handy-Bild $rWait ms, Warten aufs WLAN $wWait ms, Handy $wake $groups" + touchStat())
                    bytes = 0; rWait = 0; wWait = 0; t = now
                }
            }
        } catch (_: Exception) { }
    }

    // ---- Auto-Bluetooth: Hotspot an, Ortung an, Verbindung nachhelfen ----
    @Volatile private var radioBtWasConnected = false
    private val radioNames: Set<String> get() =
        setOf("vigo", "car bt") + (File(File(LOGF).parentFile, "radio_bt").takeIf { it.exists() }?.readText()?.trim()?.lowercase()?.let { setOf(it) } ?: emptySet())

    private fun radioDevice(): android.bluetooth.BluetoothDevice? = try {
        btAdapter()?.bondedDevices?.firstOrNull { (it.name ?: "").trim().lowercase() in radioNames }
    } catch (_: Throwable) { null }

    private fun isConnected(d: android.bluetooth.BluetoothDevice) =
        try { d.javaClass.getMethod("isConnected").invoke(d) == true } catch (_: Throwable) { false }

    // ---- Kopfhörer-Wache: Radio geht aus, der Ton liegt auf den Kopfhörern → Wiedergabe läuft weiter ----
    private fun mediaSessions(): List<android.media.session.MediaController> =
        (ctx!!.getSystemService(android.content.Context.MEDIA_SESSION_SERVICE) as android.media.session.MediaSessionManager).getActiveSessions(null)
    private fun plays(c: android.media.session.MediaController) = c.playbackState?.state.let {
        it == android.media.session.PlaybackState.STATE_PLAYING || it == android.media.session.PlaybackState.STATE_BUFFERING }
    /** Gerät, auf dem der Bluetooth-Musikton gerade liegt. */
    private fun activeA2dp(ad: android.bluetooth.BluetoothAdapter) = try {
        (ad.javaClass.getMethod("getActiveDevices", Int::class.javaPrimitiveType).invoke(ad, 2) as? List<*>)?.firstOrNull() as? android.bluetooth.BluetoothDevice
    } catch (_: Throwable) { null }

    // ---- Musikkanal (A2DP bzw. LE Audio) ----
    // Ein Gerät kann „verbunden“ sein, obwohl nur Telefonie oder die Hersteller-App dranhängt. Dann fehlt es in der
    // Medienausgabe des Handys und lässt sich nicht als Ausgabe wählen. Deshalb den Musikkanal selbst prüfen.
    private val switchLock = Any()
    private val profiles = java.util.concurrent.ConcurrentHashMap<Int, android.bluetooth.BluetoothProfile>()
    private val profileAsked = java.util.concurrent.ConcurrentHashMap<Int, Long>()
    private fun profile(ad: android.bluetooth.BluetoothAdapter, id: Int): android.bluetooth.BluetoothProfile? {
        profiles[id]?.let { return it }
        val now = android.os.SystemClock.elapsedRealtime()
        if (profileAsked[id]?.let { now - it < 60_000 } == true) return null
        profileAsked[id] = now
        val latch = java.util.concurrent.CountDownLatch(1)
        try {
            ad.getProfileProxy(ctx, object : android.bluetooth.BluetoothProfile.ServiceListener {
                override fun onServiceConnected(p: Int, x: android.bluetooth.BluetoothProfile) { profiles[id] = x; latch.countDown() }
                override fun onServiceDisconnected(p: Int) { profiles.remove(id); profileAsked.remove(id) }
            }, id)
            latch.await(3, java.util.concurrent.TimeUnit.SECONDS)
        } catch (e: Throwable) { log("Musikkanal $id nicht abfragbar: ${(e.cause ?: e).message}") }
        return profiles[id]
    }
    private val BT_A2DP = 2
    private val BT_LEAUDIO = 22

    /** Steht der Musikkanal? null = nicht feststellbar. */
    private fun musicOn(ad: android.bluetooth.BluetoothAdapter, d: android.bluetooth.BluetoothDevice): Boolean? {
        val a = profile(ad, BT_A2DP) ?: return null
        return try {
            a.getConnectionState(d) == 2 || try { profile(ad, BT_LEAUDIO)?.getConnectionState(d) == 2 } catch (_: Throwable) { false }
        } catch (_: Throwable) { null }
    }

    /** Für das Protokoll: alle verbundenen Audiogeräte mit Musikkanal und das aktive Gerät. */
    private fun musicState(ad: android.bluetooth.BluetoothAdapter): String =
        (ad.bondedDevices ?: emptySet()).filter { isConnected(it) && it.bluetoothClass?.majorDeviceClass == android.bluetooth.BluetoothClass.Device.Major.AUDIO_VIDEO }
            .joinToString(", ") { "${it.name} Musikkanal ${when (musicOn(ad, it)) { true -> "ja"; false -> "NEIN"; null -> "?" }}" } +
            "; Ton auf ${activeA2dp(ad)?.name ?: "keinem Bluetooth-Gerät"}"

    private fun waitFor(ms: Long, ok: () -> Boolean): Boolean {
        val end = android.os.SystemClock.elapsedRealtime() + ms
        while (android.os.SystemClock.elapsedRealtime() < end) { if (ok()) return true; Thread.sleep(250) }
        return ok()
    }

    /** Als Musikausgabe wählen und nachsehen, ob es wirklich geklappt hat. */
    private fun activate(ad: android.bluetooth.BluetoothAdapter, d: android.bluetooth.BluetoothDevice): Boolean {
        val r = ad.javaClass.getMethod("setActiveDevice", android.bluetooth.BluetoothDevice::class.java, Int::class.javaPrimitiveType).invoke(ad, d, 0)
        if (r == false) log("Android lehnt ${d.name} als Ausgabe ab")
        return waitFor(3000) { activeA2dp(ad)?.address == d.address }
    }

    /** Fehlenden Musikkanal aufbauen, ohne die Verbindung zu trennen. */
    private fun openMusic(ad: android.bluetooth.BluetoothAdapter, d: android.bluetooth.BluetoothDevice): Boolean {
        val r = try { d.javaClass.getMethod("connect").invoke(d) } catch (e: Throwable) { "Fehler ${(e.cause ?: e).message}" }
        val ok = waitFor(7000) { musicOn(ad, d) == true }
        log("Musikkanal von ${d.name} fehlte – neu aufgebaut: ${if (ok) "ok" else "nein ($r)"}")
        return ok
    }

    /** Ton aufs Auto. Kurz nach dem Einschalten steht oft nur die Telefonie: erst kurz warten, dann den Musikkanal
     *  selbst aufbauen (höchstens zweimal). Das Radio wartet bis zu 45 s auf die Antwort. */
    private fun toRadio(ad: android.bluetooth.BluetoothAdapter, r: android.bluetooth.BluetoothDevice): Boolean {
        if (musicOn(ad, r) == false) {
            log("Musikkanal zum Auto steht noch nicht – warte")
            var da = waitFor(4000) { musicOn(ad, r) != false }
            var n = 0
            while (!da && n < 2 && isConnected(r)) { n++; da = openMusic(ad, r) }
            if (!da) return false
        }
        // Direkt nach dem Aufbau lehnt Android die Wahl manchmal noch ab
        if (activate(ad, r)) return true
        Thread.sleep(1000)
        return activate(ad, r)
    }

    /** Ton auf die Kopfhörer. Fehlt der Musikkanal, wird er aufgebaut; mit [hard] notfalls die Bluetooth-Verbindung der
     *  Kopfhörer einmal getrennt und neu hergestellt (die Kopplung bleibt bestehen). */
    private fun toHead(ad: android.bluetooth.BluetoothAdapter, h: android.bluetooth.BluetoothDevice, hard: Boolean): Boolean {
        val player = try { mediaSessions().firstOrNull { plays(it) } } catch (_: Throwable) { null }
        fun done(): Boolean {
            // Beim Wechsel hält das Handy die Wiedergabe manchmal an
            if (player != null && !waitFor(1500) { plays(player) }) { player.transportControls.play(); log("Wiedergabe nach dem Umschalten fortgesetzt") }
            return true
        }
        if (musicOn(ad, h) != false || openMusic(ad, h)) if (activate(ad, h)) return done()
        if (!hard) return false
        log("Kopfhörer reagieren nicht – trenne und verbinde ${h.name} neu")
        h.javaClass.getMethod("disconnect").invoke(h)
        waitFor(5000) { !isConnected(h) }
        Thread.sleep(1500)
        h.javaClass.getMethod("connect").invoke(h)
        val da = waitFor(10_000) { isConnected(h) && musicOn(ad, h) != false }
        log("Kopfhörer neu verbunden: ${if (da) "ok" else "nein"}")
        return da && activate(ad, h) && done()
    }

    // Wache für den Musikkanal: verliert ihn ein Kopfhörer, während das Auto verbunden ist, höchstens zweimal nachhelfen
    private var lastMusicState = ""
    private var missingSince = 0L
    private var musicTries = 0
    private fun watchMusic(ad: android.bluetooth.BluetoothAdapter, radio: android.bluetooth.BluetoothDevice, radioCon: Boolean) {
        val s = musicState(ad)
        if (s != lastMusicState) { lastMusicState = s; log("Bluetooth-Ton: $s") }
        if (!radioCon) { missingSince = 0L; musicTries = 0; return }
        val sink = android.os.ParcelUuid.fromString("0000110B-0000-1000-8000-00805F9B34FB")
        val h = ad.bondedDevices.firstOrNull { it.address != radio.address && isConnected(it) &&
            it.bluetoothClass?.majorDeviceClass == android.bluetooth.BluetoothClass.Device.Major.AUDIO_VIDEO &&
            it.uuids?.contains(sink) == true && musicOn(ad, it) == false }
        // Schon zwei Musikgeräte verbunden: nichts tun, sonst wirft das Handy eines davon hinaus
        if (h == null || (profiles[BT_A2DP]?.connectedDevices?.size ?: 2) >= 2) { missingSince = 0L; return }
        val now = android.os.SystemClock.elapsedRealtime()
        if (missingSince == 0L) { missingSince = now; return }
        if (now - missingSince < 8000 || musicTries >= 2) return
        musicTries++; missingSince = 0L
        synchronized(switchLock) {
            val before = activeA2dp(ad)
            // Nur anmelden, nicht umschalten: lag der Ton auf dem Auto, bleibt er dort
            if (openMusic(ad, h) && before != null && activeA2dp(ad)?.address != before.address) activate(ad, before)
        }
    }

    /** Zeitpunkt der letzten Pause-Taste am Radio (kommt vom Benachrichtigungsdienst, nur vom Handy selbst). */
    @Volatile private var radioTapAt = 0L

    /** Wiedergabe steht, Auto ist noch verbunden: Hat jemand von Hand angehalten oder war es das Radio beim Ausschalten? */
    private fun stopWindow(playedAt: Long): Long {
        val up = android.os.SystemClock.uptimeMillis(); val off = android.os.SystemClock.elapsedRealtime() - up
        val touch = Pause.lastTouch(sh2("dumpsys power | grep -i lastUserActivityTime"))?.plus(off)
        val hand = Pause.byHand(playedAt, touch, radioTapAt)
        log("Wiedergabe hält an: ${if (hand) "von Hand" else "nicht von Hand"} (letzte Berührung ${if (touch == null) "unbekannt" else "vor ${(up + off - touch) / 1000} s"})")
        return Pause.window(hand)
    }

    private fun headWatchLoop() {
        btAdapter() // meldet auch die Mediendienste an, muss zuerst laufen
        try { log("Kopfhörer-Wache bereit (Medienzugriff ok, ${mediaSessions().size} Sitzungen, letzte Berührung ${Pause.lastTouch(sh2("dumpsys power | grep -i lastUserActivityTime"))?.let { "vor ${(android.os.SystemClock.uptimeMillis() - it) / 1000} s" } ?: "nicht lesbar"})") }
        catch (e: Throwable) { log("Kopfhörer-Wache: kein Medienzugriff – ${(e.cause ?: e).message}") }
        var player: android.media.session.MediaController? = null
        var head: android.bluetooth.BluetoothDevice? = null
        var playedAt = 0L
        var wasCon: Boolean? = null
        var lastA: android.bluetooth.BluetoothDevice? = null
        var jumpHead: android.bluetooth.BluetoothDevice? = null; var jumpAt = 0L
        var playing = false; var playStart = 0L; var radioCon = false
        var window = 0L   // 0 = Wiedergabe lief zuletzt noch
        while (running) {
            var pause = 5000L
            try {
                val ad = btAdapter(); val radio = radioDevice()
                if (ad != null && radio != null) {
                    val con = isConnected(radio)
                    // Nur wenn bis kurz vor dem Wechsel gespielt wurde – eine frühere Pause von Hand bleibt eine Pause
                    val p0 = player; val h0 = head
                    if (wasCon != null && con != wasCon && p0 != null && h0 != null && android.os.SystemClock.elapsedRealtime() - playedAt < (if (con || window == 0L) 8000L else window)) {
                        if (con) keepOnHead(ad, radio, p0, h0) else keepPlaying(ad, p0, h0)
                        wasCon = isConnected(radio)   // kann sich inzwischen geändert haben (Radio nur kurz an)
                    } else wasCon = con
                    watchMusic(ad, radio, con)
                    val a = activeA2dp(ad)
                    val any = mediaSessions().firstOrNull { plays(it) }
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (any != null && !playing) playStart = now
                    if (radioCon != con || (any != null) != playing) log("Bluetooth-Ton: Auto ${if (con) "verbunden" else "getrennt"}, Wiedergabe ${if (any != null) "läuft" else "steht"}")
                    radioCon = con
                    playing = any != null
                    // „Play“ vom Radio (Lenkradtaste, Radio-App) zieht den Ton aufs Auto, obwohl Kopfhörer gewählt sind.
                    // Erkennbar daran, dass Sprung und Beginn der Wiedergabe zusammenfallen → zurückholen.
                    val la = lastA
                    if (con && a?.address == radio.address && la != null && la.address != radio.address) { jumpHead = la; jumpAt = now }
                    lastA = a
                    val jh = jumpHead
                    if (jh != null) {
                        if (now - jumpAt > 5000 || audioWishAt > jumpAt - 5000 || a?.address != radio.address) jumpHead = null
                        else if (playing && kotlin.math.abs(playStart - jumpAt) < 4000 && isConnected(jh)) {
                            jumpHead = null
                            val ok = synchronized(switchLock) { toHead(ad, jh, true) }
                            log("Play vom Radio hat den Ton aufs Auto gezogen – zurück auf ${jh.name}: ${if (ok) "ok" else "nein"}")
                            lastA = activeA2dp(ad)
                            continue
                        }
                    }
                    val p = if (a != null && a.address != radio.address) any else null
                    if (p != null) { player = p; head = a; playedAt = android.os.SystemClock.elapsedRealtime(); window = 0L }
                    // Ton bewusst aufs Auto gelegt: dann soll er mit dem Radio enden
                    else if (a != null && a.address == radio.address) { player = null; head = null }
                    else if (con && any == null && player != null && window == 0L) window = stopWindow(playedAt)
                    if (con || p != null) pause = 1000L
                }
            } catch (e: Throwable) { log("Kopfhörer-Wache: ${(e.cause ?: e).message}"); pause = 10_000L }
            Thread.sleep(pause)
        }
    }

    /** Zeitpunkt der letzten Wahl „Auto“ oder „Kopfhörer“ am Radio – sie hat Vorrang vor der Wache. */
    @Volatile private var audioWishAt = 0L

    /** Radio geht an, während die Kopfhörer spielen: Das Handy legt den Ton dann aufs Auto. Bis 90 s lang zurückholen
     *  (höchstens dreimal) und eine dadurch ausgelöste Pause aufheben. */
    private fun keepOnHead(ad: android.bluetooth.BluetoothAdapter, radio: android.bluetooth.BluetoothDevice,
                           p: android.media.session.MediaController, h: android.bluetooth.BluetoothDevice) {
        log("Radio an, Kopfhörer spielen gerade – Ton bleibt auf den Kopfhörern")
        val start = android.os.SystemClock.elapsedRealtime()
        var event = start; var switches = 0; var resumes = 0; var still = 0
        var playedAt = start; var window = 0L
        while (running && android.os.SystemClock.elapsedRealtime() - start < 90_000) {
            if (audioWishAt > start) { log("Ausgabe am Radio gewählt – Kopfhörer-Wache endet"); return }
            if (!isConnected(h)) { log("Kopfhörer nicht mehr verbunden – Wiedergabe bleibt wie sie ist"); return }
            if (plays(p)) { playedAt = android.os.SystemClock.elapsedRealtime(); window = 0L }
            else if (window == 0L && android.os.SystemClock.elapsedRealtime() - playedAt > 900 && isConnected(radio)) window = stopWindow(playedAt)
            if (!isConnected(radio)) {
                // Radio nach kurzer Zeit wieder aus: auch dann soll die Wiedergabe weiterlaufen
                if (android.os.SystemClock.elapsedRealtime() - playedAt < (if (window == 0L) 8000L else window)) keepPlaying(ad, p, h)
                return
            }
            if (activeA2dp(ad)?.address == radio.address) {
                if (switches >= 3) { log("Ton springt immer wieder aufs Auto – aufgegeben"); return }
                switches++; still = 0
                val ok = synchronized(switchLock) { if (audioWishAt > start) false else toHead(ad, h, switches == 3) }
                event = android.os.SystemClock.elapsedRealtime()
                log("Ton zurück auf die Kopfhörer (Versuch $switches): ${if (ok) "ok" else "noch nicht"} – ${musicState(ad)}")
                continue
            }
            still = if (plays(p)) 0 else still + 1
            // Nur direkt nach Verbinden oder Umschalten fortsetzen – eine spätere Pause kommt von Hand
            if (still >= 2 && resumes < 3 && activeA2dp(ad)?.address == h.address && android.os.SystemClock.elapsedRealtime() - event < 8000) {
                resumes++; still = 0
                p.transportControls.play(); Thread.sleep(1500)
                log("Wiedergabe war angehalten – fortgesetzt (Versuch $resumes): ${if (plays(p)) "läuft" else "steht noch"}")
            }
            Thread.sleep(500)
        }
        log("Kopfhörer nach Radio an: Wiedergabe ${if (plays(p)) "läuft" else "steht"}")
    }

    /** 10 s nach dem Ausschalten des Radios beobachten und eine dadurch ausgelöste Pause aufheben (höchstens zweimal). */
    private fun keepPlaying(ad: android.bluetooth.BluetoothAdapter, p: android.media.session.MediaController, h: android.bluetooth.BluetoothDevice) {
        log("Radio aus, Ton lag auf den Kopfhörern – Wiedergabe soll weiterlaufen")
        val end = android.os.SystemClock.elapsedRealtime() + 10_000
        var tries = 0; var still = 0
        while (running && android.os.SystemClock.elapsedRealtime() < end) {
            // Kopfhörer weg: nichts starten, sonst spielt der Handy-Lautsprecher los
            if (!isConnected(h)) { log("Kopfhörer nicht mehr verbunden – Wiedergabe bleibt aus"); return }
            still = if (plays(p)) 0 else still + 1
            if (still >= 2 && tries < 2) {
                if (activeA2dp(ad)?.address != h.address) {
                    ad.javaClass.getMethod("setActiveDevice", android.bluetooth.BluetoothDevice::class.java, Int::class.javaPrimitiveType).invoke(ad, h, 0)
                    Thread.sleep(800)
                    if (activeA2dp(ad)?.address != h.address) { still = 0; continue }
                }
                tries++; still = 0
                p.transportControls.play(); Thread.sleep(1500)
                log("Wiedergabe war angehalten – fortgesetzt (Versuch $tries): ${if (plays(p)) "läuft" else "steht noch"}")
            }
            Thread.sleep(500)
        }
        log("Kopfhörer nach Radio aus: Wiedergabe ${if (plays(p)) "läuft" else "steht"}")
    }

    // Merker „Auto war eben noch verbunden“: Nach einem Neustart der Brücke (Update) zählt das nicht als neues Verbinden.
    // Sonst ginge ein von Hand ausgeschalteter Hotspot wieder an.
    private val btDaFile get() = File(File(LOGF).parentFile, "bt_da")
    private fun autoWarEbenDa(): Boolean { val f = btDaFile; return !f.exists() || System.currentTimeMillis() - f.lastModified() < 180_000 }
    private fun merkeAuto(da: Boolean) { try { val f = btDaFile; if (!f.exists()) f.writeText("x"); f.setLastModified(if (da) System.currentTimeMillis() else 1000L) } catch (_: Throwable) { } }

    /** Alle 5 s: Ist das Auto-Bluetooth neu verbunden, Hotspot und Ortung einschalten. */
    private fun btWatchLoop() {
        var erster = true; var gemerkt = 0L
        while (running) {
            try {
                val d = radioDevice()
                val c = d != null && isConnected(d)
                if (c && erster && autoWarEbenDa()) log("Brücke neu gestartet, Auto war schon verbunden – Hotspot und Ortung bleiben, wie sie sind")
                else if (c && !radioBtWasConnected) {
                    log("Auto-Bluetooth verbunden (${d!!.name}) – schalte Hotspot und Ortung ein")
                    startHotspot()
                    if (sh2("cmd location is-location-enabled").trim() != "true") { sh2("cmd location set-location-enabled true"); locByUs = true }
                }
                if (c) btLostAt = 0L
                else if (radioBtWasConnected) { btLostAt = android.os.SystemClock.elapsedRealtime(); log("Auto-Bluetooth getrennt – Hotspot und Ortung aus, sobald das Radio 1 Minute auch im WLAN still ist") }
                if (!c && btLostAt != 0L && android.os.SystemClock.elapsedRealtime() - btLostAt > 60_000 && radioQuietMs() > 60_000) { btLostAt = 0L; btHold = false; radioOff() }
                val jetzt = android.os.SystemClock.elapsedRealtime()
                if (c && (gemerkt == 0L || jetzt - gemerkt > 60_000)) { merkeAuto(true); gemerkt = jetzt }
                else if (!c && (radioBtWasConnected || erster)) { merkeAuto(false); gemerkt = 0L }
                erster = false
                radioBtWasConnected = c
            } catch (e: Throwable) { log("BT-Wache: ${(e.cause ?: e).message}") }
            Thread.sleep(5000)
        }
    }

    @Volatile private var btLostAt = 0L
    @Volatile private var btName = ""
    @Volatile private var lastRadioAt = 0L
    @Volatile private var btHold = false
    private fun radioQuietMs() = android.os.SystemClock.elapsedRealtime() - lastRadioAt
    // Merker in Datei, damit sie einen Neustart der Brücke (z. B. Update) überleben
    private val byUsFile get() = File(File(LOGF).parentFile, "by_us")
    private fun byUs(k: String) = try { byUsFile.readText().contains(k) } catch (_: Throwable) { false }
    private fun setByUs(k: String, v: Boolean) { try { val s = (try { byUsFile.readText() } catch (_: Throwable) { "" }).replace(k, "").trim(); byUsFile.writeText(if (v) "$s $k".trim() else s) } catch (_: Throwable) { } }
    private var locByUs: Boolean get() = byUs("loc"); set(v) = setByUs("loc", v)
    private var hotspotByUs: Boolean get() = byUs("hotspot"); set(v) = setByUs("hotspot", v)

    /** Radio seit 1 Minute aus: nur das abschalten, was die Brücke selbst eingeschaltet hat. */
    private fun radioOff() {
        if (!hotspotByUs && !locByUs) log("Radio aus – Hotspot und Ortung hat die Brücke nicht eingeschaltet, bleiben wie sie sind")
        if (hotspotByUs) { hotspotByUs = false; try { tethering().javaClass.getMethod("stopTethering", Int::class.javaPrimitiveType).invoke(tethering(), 0); log("Radio aus – Hotspot ausgeschaltet") } catch (e: Throwable) { log("Hotspot nicht abschaltbar: ${(e.cause ?: e).message}") } }
        if (locByUs) { locByUs = false; sh2("cmd location set-location-enabled false"); log("Radio aus – Ortung ausgeschaltet") }
    }

    private fun tethering(): Any {
        val wrap = object : android.content.ContextWrapper(ctx) {
            override fun getOpPackageName() = "com.android.shell"
            override fun getPackageName() = "com.android.shell"
            override fun getAttributionTag(): String? = null
        }
        val sup = java.util.function.Supplier<android.os.IBinder> {
            Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, "tethering") as android.os.IBinder
        }
        return Class.forName("android.net.TetheringManager")
            .getDeclaredConstructor(android.content.Context::class.java, java.util.function.Supplier::class.java)
            .apply { isAccessible = true }.newInstance(wrap, sup)
    }

    /** WLAN-Hotspot mit den gespeicherten Hotspot-Einstellungen des Handys starten (wie der Schalter im Schnellmenü). */
    private fun startHotspot() {
        try {
            // Als „com.android.shell“ auftreten: Tethering prüft seit Android 15, ob das Paket zur Benutzerkennung 2000 passt (sonst Fehler 14).
            // Deshalb einen eigenen TetheringManager mit passendem Paketnamen bauen.
            val wrap = object : android.content.ContextWrapper(ctx) {
                override fun getOpPackageName() = "com.android.shell"
                override fun getPackageName() = "com.android.shell"
                override fun getAttributionTag(): String? = null
            }
            val sup = java.util.function.Supplier<android.os.IBinder> {
                Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, "tethering") as android.os.IBinder
            }
            val tm = Class.forName("android.net.TetheringManager")
                .getDeclaredConstructor(android.content.Context::class.java, java.util.function.Supplier::class.java)
                .apply { isAccessible = true }.newInstance(wrap, sup)
            val reqCls = Class.forName("android.net.TetheringManager\$TetheringRequest")
            val b = Class.forName("android.net.TetheringManager\$TetheringRequest\$Builder").getConstructor(Int::class.javaPrimitiveType).newInstance(0)
            val req = b.javaClass.getMethod("build").invoke(b)
            val cbCls = Class.forName("android.net.TetheringManager\$StartTetheringCallback")
            val cb = java.lang.reflect.Proxy.newProxyInstance(cbCls.classLoader, arrayOf(cbCls)) { _, m, a ->
                when (m.name) {
                    "onTetheringStarted" -> { hotspotByUs = true; log("Hotspot eingeschaltet") }
                    "onTetheringFailed" -> log(if (a?.getOrNull(0) == 18) "Hotspot läuft schon" else "Hotspot-Fehler ${a?.getOrNull(0)}")
                }
                null
            }
            tm.javaClass.getMethod("startTethering", reqCls, java.util.concurrent.Executor::class.java, cbCls)
                .invoke(tm, req, java.util.concurrent.Executor { it.run() }, cb)
        } catch (e: Throwable) { log("Hotspot nicht startbar: ${(e.cause ?: e).javaClass.simpleName} ${(e.cause ?: e).message}") }
    }

    /** Radio meldet sich übers WLAN, Bluetooth ist aber nicht verbunden → Verbindung anstoßen.
     *  Höchstens dreimal: Android zeigt bei jedem Fehlschlag eine Meldung. Neu gezählt wird nach einer Verbindung,
     *  wenn das Radio 3 min still war oder wenn es meldet, dass sein Bluetooth wieder da ist (VIGONAVI-BT). */
    private fun nudgeBt() {
        val d = radioDevice() ?: return
        if (isConnected(d)) { btTries = 0; return }
        if (btHold || btTries >= 3) return
        if (++btTries == 3) log("Bluetooth am Radio antwortet nicht – letzter Versuch, danach warte ich, bis es sich meldet")
        val r = try { d.javaClass.getMethod("connect").invoke(d) } catch (e: Throwable) { "Fehler ${(e.cause ?: e).message}" }
        log("Radio im WLAN, Bluetooth getrennt – verbinde mit ${d.name}: $r")
    }

    @Volatile private var btTries = 0
    @Volatile private var lastGpsCheck = 0L
    /** Meldet sich das Radio über den Hotspot des Handys (nicht übers Heim-WLAN), wird die Ortung eingeschaltet. */
    private fun radioSeen(a: java.net.InetAddress) {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastGpsCheck < 60_000) return
        if (now - lastGpsCheck > 180_000) btTries = 0
        lastGpsCheck = now
        thread(name = "gps") {
            try { nudgeBt() } catch (_: Throwable) { }
            val route = sh2("ip route get ${a.hostAddress}")
            val dev = Regex("dev (\\S+)").find(route)?.groupValues?.get(1) ?: return@thread
            val hotspot = dev.startsWith("swlan") || dev.startsWith("ap") || dev.startsWith("softap") || dev == "wlan1"
            if (!hotspot) return@thread
            if (sh2("cmd location is-location-enabled").trim() == "true") return@thread
            sh2("cmd location set-location-enabled true")
            locByUs = true
            log("Radio über Hotspot ($dev) – Ortung eingeschaltet: ${sh2("cmd location is-location-enabled").trim()}")
        }
    }

    private fun sh2(cmd: String): String = try {
        val p = ProcessBuilder("sh", "-c", cmd).redirectErrorStream(true).start()
        p.inputStream.bufferedReader().readText().also { p.waitFor() }
    } catch (_: Exception) { "" }

    private fun pipe(i: InputStream, o: OutputStream, onData: (() -> Unit)? = null) {
        val buf = ByteArray(64 * 1024)
        try {
            while (true) {
                val n = i.read(buf)
                if (n < 0) break
                o.write(buf, 0, n); o.flush(); onData?.invoke()
            }
        } catch (_: Exception) { }
    }

    private fun endSession() {
        synchronized(open) {
            open.forEach {
                if (it is LocalSocket) { try { it.shutdownInput() } catch (_: Exception) { }; try { it.shutdownOutput() } catch (_: Exception) { } }
                try { it.close() } catch (_: Exception) { }
            }
            open.clear()
        }
        proc?.let { try { it.destroy() } catch (_: Exception) { } }
        proc = null
    }
}
