package com.molloy.navi

import android.app.Notification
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
    }

    @Volatile private var reply = "VIGONAVI-NAV-"
    @Volatile private var fix: Location? = null
    @Volatile private var gpsNote = "noch kein Fix"
    private var gpsStarted = false
    private val gpsL = object : LocationListener {
        override fun onLocationChanged(l: Location) { fix = l }
        @Deprecated("") override fun onStatusChanged(p: String?, s: Int, e: Bundle?) {}
        override fun onProviderEnabled(p: String) {}
        override fun onProviderDisabled(p: String) { gpsNote = "Ortung am Handy aus" }
    }

    /** Handy-GPS fürs Radio (Tacho bevorzugt es, Radio-GPS nur als Ersatz). Rechte setzt die Brücke per pm grant. */
    private fun startGps() {
        if (gpsStarted) return
        try {
            (getSystemService(LOCATION_SERVICE) as LocationManager).requestLocationUpdates(LocationManager.GPS_PROVIDER, 500L, 0f, gpsL, Looper.getMainLooper())
            gpsStarted = true; gpsNote = "warte auf Fix"
        } catch (e: Exception) { gpsNote = "kein Ortungsrecht" }
    }

    private fun gpsReply(): String {
        startGps()
        val l = fix ?: return "VIGONAVI-GPS-\t$gpsNote"
        val age = (android.os.SystemClock.elapsedRealtimeNanos() - l.elapsedRealtimeNanos) / 1_000_000
        if (age > 3000) return "VIGONAVI-GPS-\tFix zu alt (${age / 1000} s)"
        return "VIGONAVI-GPS\t${l.latitude}\t${l.longitude}\t${if (l.hasSpeed()) l.speed * 3.6f else -1f}\t${if (l.hasBearing()) l.bearing else -1f}\t${if (l.hasAltitude()) l.altitude else -9999.0}\t$age\t${l.accuracy}"
    }
    @Volatile private var sock: DatagramSocket? = null
    private var iconKey = ""
    private var iconB64 = ""

    override fun onListenerConnected() {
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
                        else -> continue
                    }.toByteArray(Charsets.UTF_8)
                    try { s.send(DatagramPacket(b, b.size, p.address, p.port)) } catch (_: Exception) { }
                }
            } catch (_: Exception) { sock = null }
        }
    }

    override fun onListenerDisconnected() { bound = false; try { sock?.close() } catch (_: Exception) { }; sock = null }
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
