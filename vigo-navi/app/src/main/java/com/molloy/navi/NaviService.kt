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
class NaviService : INaviService.Stub() {
    companion object {
        const val SCRCPY_VERSION = "5.1"
        const val PORT_VIDEO = 27183
        const val PORT_CTRL = 27184
        const val PORT_FIND = 27185
        const val JAR = "/data/local/tmp/vigo-scrcpy.jar"
    }

    @Volatile private var running = false
    @Volatile private var proc: Process? = null
    private val open = mutableListOf<java.io.Closeable>()
    private var videoSrv: ServerSocket? = null
    private var ctrlSrv: ServerSocket? = null
    private var findSock: DatagramSocket? = null
    private val log = ArrayDeque<String>()

    private fun log(s: String) = synchronized(log) {
        log.addLast(SimpleDateFormat("HH:mm:ss", Locale.GERMANY).format(Date()) + "  " + s)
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
        } catch (e: Exception) { closeServers(); return "Ports belegt: ${e.message}" }
        running = true
        log("Brücke gestartet, warte auf das Radio …")
        thread(name = "find") { findLoop() }
        thread(name = "accept") { acceptLoop() }
        return "gestartet"
    }

    override fun stop() {
        running = false
        endSession()
        closeServers()
        log("Brücke gestoppt")
    }

    private fun closeServers() {
        try { videoSrv?.close() } catch (_: Exception) { }
        try { ctrlSrv?.close() } catch (_: Exception) { }
        try { findSock?.close() } catch (_: Exception) { }
        videoSrv = null; ctrlSrv = null; findSock = null
    }

    /** Antwortet auf die Suche des Radios, damit es die Adresse des Handys kennt. */
    private fun findLoop() {
        val buf = ByteArray(64)
        while (running) {
            try {
                val p = DatagramPacket(buf, buf.size)
                findSock?.receive(p) ?: break
                if (String(p.data, 0, p.length).startsWith("VIGONAVI?")) {
                    val r = "VIGONAVI $PORT_VIDEO $PORT_CTRL".toByteArray()
                    findSock?.send(DatagramPacket(r, r.size, p.address, p.port))
                }
            } catch (_: Exception) { if (!running) break }
        }
    }

    private fun acceptLoop() {
        while (running) {
            val v = try { videoSrv?.accept() ?: break } catch (_: Exception) { break }
            log("Radio verbunden: ${v.inetAddress.hostAddress}")
            endSession()
            try { session(v) } catch (e: Exception) { log("Fehler: ${e.message}") }
            endSession()
            log("Sitzung beendet")
        }
    }

    private fun session(radioVideo: Socket) {
        open += radioVideo
        // Alten Server beenden, dann neu starten
        try { Runtime.getRuntime().exec(arrayOf("sh", "-c", "pkill -f com.genymobile.scrcpy.Server")).waitFor() } catch (_: Exception) { }
        val cmd = "CLASSPATH=$JAR app_process / com.genymobile.scrcpy.Server $SCRCPY_VERSION" +
            " log_level=info tunnel_forward=true audio=false control=true" +
            " new_display=1280x720/160 vd_system_decorations=false keep_active=true" +
            " send_device_meta=false send_dummy_byte=false" +
            " video_bit_rate=4000000 max_fps=30 cleanup=false"
        val p = ProcessBuilder("sh", "-c", cmd).redirectErrorStream(true).start()
        proc = p
        thread(name = "scrcpy-log") {
            try { p.inputStream.bufferedReader().forEachLine { log("scrcpy: $it") } } catch (_: Exception) { }
        }
        // scrcpy wartet auf zwei Verbindungen: erst Video, dann Steuerung
        val lv = connectLocal() ?: throw IllegalStateException("scrcpy-Server antwortet nicht")
        val lc = connectLocal() ?: throw IllegalStateException("scrcpy-Steuerung antwortet nicht")
        open += lv; open += lc
        log("scrcpy läuft, sende Bild")

        // Steuerverbindung des Radios (darf auch fehlen)
        thread(name = "ctrl") {
            try {
                ctrlSrv?.soTimeout = 15000
                val c = ctrlSrv?.accept() ?: return@thread
                open += c
                log("Steuerung verbunden")
                thread { pipe(lc.inputStream, c.getOutputStream()) }
                pipe(c.getInputStream(), lc.outputStream)
            } catch (e: Exception) { log("Steuerung: ${e.message}") }
        }
        // Video: scrcpy → Radio (blockiert, bis eine Seite trennt)
        pipe(lv.inputStream, radioVideo.getOutputStream())
    }

    private fun connectLocal(): LocalSocket? {
        repeat(60) {
            try {
                return LocalSocket().apply { connect(LocalSocketAddress("scrcpy")) }
            } catch (_: Exception) { Thread.sleep(100) }
        }
        return null
    }

    private fun pipe(i: InputStream, o: OutputStream) {
        val buf = ByteArray(64 * 1024)
        try {
            while (true) {
                val n = i.read(buf)
                if (n < 0) break
                o.write(buf, 0, n); o.flush()
            }
        } catch (_: Exception) { }
    }

    private fun endSession() {
        synchronized(open) {
            open.forEach { try { it.close() } catch (_: Exception) { } }
            open.clear()
        }
        proc?.let { try { it.destroy() } catch (_: Exception) { } }
        proc = null
    }
}
