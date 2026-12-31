package com.molloy.navi

import android.app.Notification
import android.content.ComponentName
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.graphics.Bitmap
import android.graphics.Canvas
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import kotlin.concurrent.thread

/**
 * Liest die Navigationsmeldung von Google Maps (Text und Abbiegepfeil) und gibt sie dem Radio
 * auf UDP-Port 27186: Anfrage „VIGONAVI-NAV?“, Antwort „VIGONAVI-NAV\tTitel\tText\tUntertitel\tPfeil(PNG, Base64)“
 * oder „VIGONAVI-NAV-“. Die Freigabe für den Zugriff auf Benachrichtigungen setzt die Brücke selbst.
 */
class NavListener : NotificationListenerService() {
    companion object {
        const val PORT = 27186
        const val MAPS = "com.google.android.apps.maps"
        /** true, solange das System den Leser gebunden hat (Wächter in der Brücke bindet sonst neu). */
        @Volatile var bound = false
        /** Zeitpunkt der letzten Anfrage vom Radio (Tacho/Navi) – zählt als Lebenszeichen. */
        @Volatile var lastAsk = 0L
        /** Laufende Instanz (für den Ruhemodus des Wächters). */
        @Volatile var inst: NavListener? = null
    }

    @Volatile private var reply = "VIGONAVI-NAV-"
    @Volatile private var fix: Location? = null
    @Volatile private var gpsNote = "noch kein Fix"
    private var gpsStarted = false
    // Luftdruck (S22 hat einen Barometer) – geglättet, hPa; -1 = keiner
    @Volatile private var press = -1f
    private var altConv: android.location.altitude.AltitudeConverter? = null
    private val pressL = object : android.hardware.SensorEventListener {
        override fun onSensorChanged(e: android.hardware.SensorEvent) {
            val v = e.values[0]; press = if (press < 0) v else press * 0.8f + v * 0.2f
        }
        override fun onAccuracyChanged(s: android.hardware.Sensor?, a: Int) {}
    }
    private val gpsL = object : LocationListener {
        override fun onLocationChanged(l: Location) { fix = l }
        @Deprecated("") override fun onStatusChanged(p: String?, s: Int, e: Bundle?) {}
        override fun onProviderEnabled(p: String) {}
        override fun onProviderDisabled(p: String) { gpsNote = "Ortung am Handy aus" }
    }

    /** Ruhemodus (Auto aus): GPS und Luftdruck abmelden, spart Akku. Fragt das Radio wieder, startet startGps() neu. */
    fun sleepGps() = android.os.Handler(Looper.getMainLooper()).post {
        if (!gpsStarted) return@post
        try { (getSystemService(LOCATION_SERVICE) as LocationManager).removeUpdates(gpsL) } catch (_: Exception) { }
        try { (getSystemService(SENSOR_SERVICE) as android.hardware.SensorManager).unregisterListener(pressL) } catch (_: Exception) { }
        gpsStarted = false; fix = null; press = -1f; gpsNote = "Ruhe (Auto aus)"
    }
    fun wakeGps() = android.os.Handler(Looper.getMainLooper()).post { startGps() }

    /** Handy-GPS fürs Radio (Tacho bevorzugt es, Radio-GPS nur als Ersatz). Rechte setzt die Brücke per pm grant. */
    private fun startGps() {
        if (gpsStarted) return
        try {
            (getSystemService(LOCATION_SERVICE) as LocationManager).requestLocationUpdates(LocationManager.GPS_PROVIDER, if (gpsCool) 1000L else 500L, 0f, gpsL, Looper.getMainLooper())
            gpsStarted = true; gpsNote = "warte auf Fix"
            try {
                val sm = getSystemService(SENSOR_SERVICE) as android.hardware.SensorManager
                sm.getDefaultSensor(android.hardware.Sensor.TYPE_PRESSURE)?.let { sm.registerListener(pressL, it, android.hardware.SensorManager.SENSOR_DELAY_UI) }
            } catch (_: Exception) { }
        } catch (e: Exception) { gpsNote = "kein Ortungsrecht" }
    }

    /** Kühlmodus: ab 42 °C Akkutemperatur Position nur noch jede Sekunde statt zweimal, bis unter 41 °C. */
    @Volatile private var gpsCool = false
    @Volatile private var coolAt = 0L
    private fun checkCool() {
        val now = android.os.SystemClock.elapsedRealtime()
        if (coolAt != 0L && now - coolAt < 20_000) return
        coolAt = now
        val t = (registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
            ?.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10
        val want = t >= 42 || (gpsCool && t > 40)
        if (want == gpsCool) return
        gpsCool = want
        // Neu anmelden ersetzt den bisherigen Takt; die letzte Position bleibt gültig
        if (gpsStarted) android.os.Handler(Looper.getMainLooper()).post { gpsStarted = false; startGps() }
    }

    private fun gpsReply(): String {
        try { checkCool() } catch (_: Exception) { }
        startGps()
        val l = fix ?: return "VIGONAVI-GPS-\t$gpsNote"
        val age = (android.os.SystemClock.elapsedRealtimeNanos() - l.elapsedRealtimeNanos) / 1_000_000
        if (age > 3000) return "VIGONAVI-GPS-\tFix zu alt (${age / 1000} s)"
        // Höhe über dem Meeresspiegel (Android 14+), sonst -9999
        var msl = -9999.0
        if (android.os.Build.VERSION.SDK_INT >= 34 && l.hasAltitude()) {
            try {
                if (!l.hasMslAltitude()) (altConv ?: android.location.altitude.AltitudeConverter().also { altConv = it }).addMslAltitudeToLocation(this, l)
                if (l.hasMslAltitude()) msl = l.mslAltitudeMeters
            } catch (_: Exception) { }
        }
        return "VIGONAVI-GPS\t${l.latitude}\t${l.longitude}\t${if (l.hasSpeed()) l.speed * 3.6f else -1f}\t${if (l.hasBearing()) l.bearing else -1f}\t${if (l.hasAltitude()) l.altitude else -9999.0}\t$age\t${l.accuracy}\t$msl\t$press"
    }
    @Volatile private var sock: DatagramSocket? = null
    private var iconKey = ""
    private var iconB64 = ""

    override fun onListenerConnected() {
        inst = this
        bound = true
        refresh()
        android.os.Handler(Looper.getMainLooper()).post { startGps() }
        if (sock != null) return
        thread(name = "navi-udp") {
            try {
                val s = DatagramSocket(null).apply { reuseAddress = true; bind(InetSocketAddress(PORT)) }
                sock = s
                val buf = ByteArray(256)
                while (true) {
                    val p = DatagramPacket(buf, buf.size)
                    s.receive(p)
                    val m = String(p.data, 0, p.length)
                    lastAsk = android.os.SystemClock.elapsedRealtime()
                    val b = when {
                        m.startsWith("VIGONAVI-NAV?") -> reply
                        m.startsWith("VIGONAVI-GPS?") -> gpsReply()
                        m.startsWith("VIGONAVI-MEDIA?") -> mediaReply()
                        m.startsWith("VIGONAVI-COVER?") -> coverReply(m.substringAfter(" ", "").trim())
                        m.startsWith("VIGONAVI-MEDIA ") -> { mediaCmd(m.substringAfter(" ").trim()); mediaReply() }
                        m.startsWith("VIGONAVI-WARN ") -> try { CarWarn.handle(this, m) } catch (e: Exception) { "VIGONAVI-WARN Fehler" }
                        else -> continue
                    }.toByteArray(Charsets.UTF_8)
                    try { s.send(DatagramPacket(b, b.size, p.address, p.port)) } catch (_: Exception) { }
                }
            } catch (_: Exception) { sock = null }
        }
    }

    // ---------- Musik und Podcasts des Handys fürs Radio (auch wenn sie nicht übers Auto laufen) ----------
    private var coverKey = ""
    private var coverBmp: android.graphics.Bitmap? = null
    private var coverB64Key = ""
    private var coverB64 = ""

    private fun mediaCtl(): MediaController? {
        val list = try {
            (getSystemService(MEDIA_SESSION_SERVICE) as MediaSessionManager)
                .getActiveSessions(ComponentName(this, NavListener::class.java))
        } catch (_: Exception) { return null }
        return list.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: list.firstOrNull { it.metadata != null }
    }

    /** „VIGONAVI-MEDIA\tPaket\tApp\tTitel\tInterpret\tAlbum\tDauer\tPosition\tspielt(0/1)\tTempo\tCover-Kennung“ oder „VIGONAVI-MEDIA-“. */
    @Synchronized private fun mediaReply(): String {
        val c = mediaCtl() ?: return "VIGONAVI-MEDIA-"
        val md = c.metadata ?: return "VIGONAVI-MEDIA-"
        fun s(k: String) = (md.getString(k) ?: "").replace('\t', ' ').replace('\n', ' ').trim()
        val title = s(MediaMetadata.METADATA_KEY_TITLE).ifEmpty { s(MediaMetadata.METADATA_KEY_DISPLAY_TITLE) }
        if (title.isEmpty()) return "VIGONAVI-MEDIA-"
        val artist = s(MediaMetadata.METADATA_KEY_ARTIST).ifEmpty { s(MediaMetadata.METADATA_KEY_ALBUM_ARTIST) }.ifEmpty { s(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE) }
        val album = s(MediaMetadata.METADATA_KEY_ALBUM)
        val dur = md.getLong(MediaMetadata.METADATA_KEY_DURATION)
        val st = c.playbackState
        val playing = st?.state == PlaybackState.STATE_PLAYING
        val speed = st?.playbackSpeed?.takeIf { it != 0f } ?: 1f
        var pos = st?.position ?: 0L
        if (playing && st != null && st.lastPositionUpdateTime > 0)
            pos += ((android.os.SystemClock.elapsedRealtime() - st.lastPositionUpdateTime) * speed).toLong()
        if (pos < 0) pos = 0
        val label = try { packageManager.getApplicationLabel(packageManager.getApplicationInfo(c.packageName, 0)).toString() } catch (_: Exception) { c.packageName }
        val bmp = md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: md.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: md.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        coverBmp = bmp
        coverKey = if (bmp == null) "" else Integer.toHexString("${c.packageName}|$title|$artist|${bmp.width}x${bmp.height}|${sample(bmp)}".hashCode())
        return "VIGONAVI-MEDIA\t${c.packageName}\t${label.replace('\t', ' ')}\t$title\t$artist\t$album\t$dur\t$pos\t${if (playing) 1 else 0}\t$speed\t$coverKey"
    }

    /** Ein paar Bildpunkte als Fingerabdruck – jede Abfrage liefert ein neues Bitmap-Objekt. */
    private fun sample(b: android.graphics.Bitmap): Int {
        var h = 0
        try { for (i in 1..4) for (j in 1..4) h = h * 31 + b.getPixel(b.width * i / 5, b.height * j / 5) } catch (_: Exception) { }
        return h
    }

    /** Cover als JPEG (max. 300 px, Base64): „VIGONAVI-COVER\tKennung\tDaten“ oder „VIGONAVI-COVER-“. */
    @Synchronized private fun coverReply(key: String): String {
        if (key.isEmpty() || key != coverKey) return "VIGONAVI-COVER-"
        if (coverB64Key != key) {
            val b = coverBmp ?: return "VIGONAVI-COVER-"
            val f = 300f / maxOf(b.width, b.height)
            val sc = if (f < 1f) android.graphics.Bitmap.createScaledBitmap(b, (b.width * f).toInt().coerceAtLeast(1), (b.height * f).toInt().coerceAtLeast(1), true) else b
            var q = 85
            var data: ByteArray
            do {
                val out = ByteArrayOutputStream(); sc.compress(android.graphics.Bitmap.CompressFormat.JPEG, q, out)
                data = out.toByteArray(); q -= 15
            } while (data.size > 40_000 && q > 30)
            coverB64 = Base64.encodeToString(data, Base64.NO_WRAP); coverB64Key = key
        }
        return "VIGONAVI-COVER\t$key\t$coverB64"
    }

    /** Steuerung vom Radio: play, pause, toggle, next, prev. */
    private fun mediaCmd(cmd: String) {
        val c = mediaCtl() ?: return
        val t = c.transportControls
        // Der Brücke sagen, dass diese Pause gewollt ist – sonst hebt sie sie beim Ausschalten des Radios wieder auf
        if (cmd == "pause" || cmd == "toggle") try {
            DatagramSocket().use { s -> val q = "VIGONAVI-PAUSE".toByteArray(); s.send(DatagramPacket(q, q.size, java.net.InetAddress.getLoopbackAddress(), 27185)) }
        } catch (_: Exception) { }
        when (cmd) {
            "play" -> t.play()
            "pause" -> t.pause()
            "toggle" -> if (c.playbackState?.state == PlaybackState.STATE_PLAYING) t.pause() else t.play()
            "next" -> t.skipToNext()
            "prev" -> t.skipToPrevious()
        }
        Thread.sleep(400)
    }

    override fun onListenerDisconnected() { bound = false; if (inst === this) inst = null; try { sock?.close() } catch (_: Exception) { }; sock = null }
    override fun onNotificationPosted(sbn: StatusBarNotification) { if (sbn.packageName == MAPS) refresh() }
    override fun onNotificationRemoved(sbn: StatusBarNotification) { if (sbn.packageName == MAPS) refresh() }

    private fun refresh() {
        val sbn = try {
            activeNotifications?.filter { it.packageName == MAPS && (it.notification.flags and Notification.FLAG_ONGOING_EVENT) != 0 }
                ?.firstOrNull { !it.notification.extras.getCharSequence(Notification.EXTRA_TITLE).isNullOrBlank() }
        } catch (_: Exception) { null }
        if (sbn == null) { reply = "VIGONAVI-NAV-"; return }
        val ex = sbn.notification.extras
        fun t(k: String) = (ex.getCharSequence(k)?.toString() ?: "").replace('\t', ' ').replace('\n', ' ').trim()
        val title = t(Notification.EXTRA_TITLE)
        val text = t(Notification.EXTRA_TEXT).ifEmpty { t(Notification.EXTRA_BIG_TEXT) }
        val sub = t(Notification.EXTRA_SUB_TEXT)
        val key = "${sbn.key}|$title|${sbn.notification.`when`}"
        if (key != iconKey) {
            iconKey = key
            iconB64 = try {
                val d = sbn.notification.getLargeIcon()?.loadDrawable(this) ?: throw IllegalStateException()
                val bmp = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888)
                d.setBounds(0, 0, 128, 128); d.draw(Canvas(bmp))
                val out = ByteArrayOutputStream(); bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
            } catch (_: Exception) { "" }
        }
        reply = "VIGONAVI-NAV\t$title\t$text\t$sub\t$iconB64"
    }
}
