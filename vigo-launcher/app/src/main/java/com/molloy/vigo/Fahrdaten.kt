package com.molloy.vigo

import android.annotation.SuppressLint
import android.content.Context
import android.os.SystemClock
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.CRC32
import java.util.zip.GZIPOutputStream
import kotlin.concurrent.thread

/**
 * Mitschnitt der Motorwerte, ohne Ort. Läuft in fahrt.log auf und wird stückweise gepackt (Ordner „fahrt“).
 * Ein Stück wird erst gelöscht, wenn das Handy den Empfang bestätigt hat.
 */
class Pieces(private val dir: File) {
    private val raw = File(dir, "fahrt.log"); private val out = File(dir, "fahrt")
    companion object {
        const val MAX = 10_000_000L
        private const val GAP = 30 * 60_000L
        private val STAMP = Regex("""20\d\d-\d\d-\d\d \d\d:\d\d:\d\d\.\d{3} .*""")
    }
    private fun ms(l: String) = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply { isLenient = false }.parse(l.substring(0, 19))!!.time
    @Synchronized fun add(line: String) { raw.appendText(line + "\n"); if (raw.length() > 5_000_000) cut() }
    val open get() = raw.length() > 0

    /** Packt alles bisher Mitgeschriebene, auch Reste von vor dem Ausschalten und die alten Dateien früherer Versionen. */
    @Synchronized fun cut() {
        out.mkdirs()
        if (raw.length() > 0) raw.renameTo(free())
        File(raw.path + ".alt").let { if (it.exists()) it.renameTo(free()) }
        for (f in out.listFiles().orEmpty().filter { it.name.endsWith(".roh") }.sortedBy { it.name }) { pack(f); f.delete() }
        trim()
    }
    private fun free(): File { var i = System.currentTimeMillis(); while (File(out, "$i.roh").exists()) i++; return File(out, "$i.roh") }
    private fun pack(f: File) {
        // Lange Pausen trennen Fahrten, darum dort auch das Stück teilen
        var part = ArrayList<String>(); var last = 0L
        f.forEachLine { l -> if (STAMP.matches(l)) { val t = try { ms(l) } catch (_: Exception) { return@forEachLine }
            if (part.isNotEmpty() && kotlin.math.abs(t - last) > GAP) { write(part); part = ArrayList() }
            part.add(l); last = t } }
        write(part)
    }
    private fun write(l: List<String>) {
        if (l.isEmpty()) return
        fun n(s: String) = s.substring(0, 19).replace("-", "").replace(":", "").replace(' ', '-')
        val b = java.io.ByteArrayOutputStream().also { o -> GZIPOutputStream(o).bufferedWriter().use { w -> for (s in l) { w.write(s); w.write("\n") } } }.toByteArray()
        val t = File(out, "neu.tmp"); t.writeBytes(b)
        t.renameTo(File(out, "${n(l.first())}_${n(l.last())}_${"%08x".format(CRC32().apply { update(b) }.value)}.gz"))
    }
    @Synchronized fun waiting(): List<File> = out.listFiles().orEmpty().filter { it.name.endsWith(".gz") }.sortedBy { it.name }
    private fun trim() { val w = waiting(); var sum = w.sumOf { it.length() }; for (f in w) { if (sum <= MAX) break; sum -= f.length(); f.delete() } }

    /** Schickt ein Stück; true = angekommen und hier gelöscht. */
    fun send(f: File, a: InetAddress, port: Int): Boolean {
        val b = f.readBytes()
        val r = Socket().use { s ->
            s.connect(InetSocketAddress(a, port), 4000); s.soTimeout = 20_000
            val o = s.getOutputStream(); o.write("STUECK ${f.name} ${b.size}\n".toByteArray()); o.write(b); o.flush()
            s.getInputStream().bufferedReader().readLine()
        }
        if (r != "OK ${f.name}") return false
        f.delete(); return true
    }
}

/** Gibt die Stücke alle fünf Minuten an das Handy weiter (Vigo-Connector, TCP 27188). Ohne Handy sammelt das Radio weiter. */
@SuppressLint("StaticFieldLeak")
object Fahrdaten {
    private const val PORT = 27188
    private const val EVERY = 5 * 60_000L
    private var p: Pieces? = null
    @Volatile var sentAt = 0L; private set
    @Synchronized fun start(c: Context) {
        if (p != null) return
        val x = Pieces(c.applicationContext.getExternalFilesDir(null) ?: return); p = x; val app = c.applicationContext
        thread(name = "fahrdaten", isDaemon = true, priority = Thread.MIN_PRIORITY) {
            // Zuerst die Reste der letzten Fahrt: Das Radio beendet die App beim Ausschalten ohne Vorwarnung
            var cutAt = 0L
            while (true) {
                try {
                    val t = SystemClock.elapsedRealtime()
                    if (cutAt == 0L || t - cutAt >= EVERY) { cutAt = t; x.cut() }
                    val w = x.waiting()
                    if (w.isNotEmpty()) phone(app)?.let { a -> for (f in w) if (x.send(f, a, PORT)) sentAt = System.currentTimeMillis() else break }
                } catch (_: Exception) { }
                Thread.sleep(60_000)
            }
        }
    }
    fun add(line: String) { try { p?.add(line) } catch (_: Exception) { } }
    fun status(): String { val n = p?.waiting()?.size ?: return ""
        return "Fahrdaten: " + (if (sentAt > 0) "zuletzt %tR ans Handy".format(Locale.GERMANY, Date(sentAt)) else "seit dem Start noch nichts ans Handy") + if (n > 0) ", $n ${if (n == 1) "Stück wartet" else "Stücke warten"}" else "" }

    private fun phone(c: Context): InetAddress? = try {
        DatagramSocket().use { s -> s.broadcast = true; s.soTimeout = 2500; val q = "VIGONAVI?".toByteArray()
            for (a in LightLink.targets(c)) try { s.send(DatagramPacket(q, q.size, a, 27185)) } catch (_: Exception) { }
            val r = DatagramPacket(ByteArray(128), 128); s.receive(r); if (String(r.data, 0, r.length).startsWith("VIGONAVI ")) r.address else null }
    } catch (_: Exception) { null }
}
