package com.molloy.vigo

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.util.Base64
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.Executors

/**
 * Holt beim Vigo-Connector (UDP 27186) ab, was am Handy gerade läuft – Musik oder Podcast,
 * mit Cover und Zeit –, auch wenn der Ton nicht übers Auto kommt. Läuft nur, solange
 * Startbildschirm oder Player sichtbar sind.
 */
object PhoneMedia {
    private const val PORT = 27186
    @Volatile private var running = false
    @Volatile private var gen = 0
    @Volatile private var addr: InetAddress? = null
    private val cmdPool = Executors.newSingleThreadExecutor()
    private var lastOk = 0L
    private var coverKey = ""
    private var cover: Bitmap? = null

    fun start(ctx: Context) {
        if (running) return
        running = true
        val g = ++gen
        val app = ctx.applicationContext
        Thread({ loop(app, g) }, "handy-musik").start()
    }

    fun stop() { running = false }

    /** Taste am Radio → Handy: play, pause, toggle, next, prev. */
    fun send(ctx: Context, cmd: String) {
        val app = ctx.applicationContext
        cmdPool.execute {
            try {
                DatagramSocket().use { s ->
                    s.broadcast = true; s.soTimeout = 1500
                    val q = "VIGONAVI-MEDIA $cmd".toByteArray()
                    for (a in addr?.let { listOf(it) } ?: LightLink.targets(app))
                        try { s.send(DatagramPacket(q, q.size, a, PORT)) } catch (_: Exception) { }
                    val buf = ByteArray(2048); val pk = DatagramPacket(buf, buf.size)
                    s.receive(pk)
                    handle(app, String(pk.data, 0, pk.length, Charsets.UTF_8), null)
                }
            } catch (_: Exception) { }
        }
    }

    private fun loop(app: Context, g: Int) {
        try {
            DatagramSocket().use { s ->
                s.broadcast = true; s.soTimeout = 800
                val q = "VIGONAVI-MEDIA?".toByteArray()
                val buf = ByteArray(65535)
                while (running && g == gen) {
                    val t0 = SystemClock.elapsedRealtime()
                    try {
                        for (a in addr?.let { listOf(it) } ?: LightLink.targets(app))
                            try { s.send(DatagramPacket(q, q.size, a, PORT)) } catch (_: Exception) { }
                        val pk = DatagramPacket(buf, buf.size); s.receive(pk)
                        addr = pk.address
                        handle(app, String(pk.data, 0, pk.length, Charsets.UTF_8), s)
                    } catch (_: Exception) { addr = null }
                    // 6 s ohne Antwort (Handy weg / WLAN aus) → wieder die Radio-Quelle zeigen
                    if (MediaHub.fromPhone && SystemClock.elapsedRealtime() - lastOk > 6000) MediaHub.releasePhone(app)
                    val rest = 1000 - (SystemClock.elapsedRealtime() - t0)
                    if (rest > 0) Thread.sleep(rest)
                }
            }
        } catch (_: Exception) { }
        if (g == gen) running = false
    }

    @Synchronized private fun handle(app: Context, m: String, s: DatagramSocket?) {
        if (m.startsWith("VIGONAVI-MEDIA-")) {
            lastOk = SystemClock.elapsedRealtime()
            if (MediaHub.fromPhone) MediaHub.releasePhone(app)
            return
        }
        val f = m.split('\t')
        if (f[0] != "VIGONAVI-MEDIA" || f.size < 11) return
        lastOk = SystemClock.elapsedRealtime()
        val t = Track(title = f[3], artist = realMeta(f[4]), album = realMeta(f[5]), duration = f[6].toLongOrNull() ?: 0L)
        val playing = f[8] == "1"
        val key = f[10]
        if (key.isEmpty()) { coverKey = ""; cover = null }
        else if (key != coverKey && s != null) {
            cover = fetchCover(s, key)
            if (cover != null) coverKey = key
        }
        MediaHub.offerPhone(app, t, if (key.isNotEmpty() && key == coverKey) cover else null, playing,
            f[7].toLongOrNull() ?: 0L, f[9].toFloatOrNull() ?: 1f, f[2])
    }

    private fun fetchCover(s: DatagramSocket, key: String): Bitmap? {
        val a = addr ?: return null
        return try {
            val q = "VIGONAVI-COVER? $key".toByteArray()
            s.send(DatagramPacket(q, q.size, a, PORT))
            val buf = ByteArray(65535)
            repeat(3) {
                val pk = DatagramPacket(buf, buf.size); s.receive(pk)
                val r = String(pk.data, 0, pk.length, Charsets.UTF_8)
                if (r.startsWith("VIGONAVI-COVER\t")) {
                    val f = r.split('\t')
                    if (f.size >= 3 && f[1] == key) {
                        val b = Base64.decode(f[2], Base64.DEFAULT)
                        return BitmapFactory.decodeByteArray(b, 0, b.size)
                    }
                } else if (r.startsWith("VIGONAVI-COVER-")) return null
            }
            null
        } catch (_: Exception) { null }
    }
}
