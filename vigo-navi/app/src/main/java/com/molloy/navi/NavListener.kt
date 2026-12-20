package com.molloy.navi

import android.app.Notification
import android.graphics.Bitmap
import android.graphics.Canvas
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
    }

    @Volatile private var reply = "VIGONAVI-NAV-"
    @Volatile private var sock: DatagramSocket? = null
    private var iconKey = ""
    private var iconB64 = ""

    override fun onListenerConnected() {
        refresh()
        if (sock != null) return
        thread(name = "navi-udp") {
            try {
                val s = DatagramSocket(null).apply { reuseAddress = true; bind(InetSocketAddress(PORT)) }
                sock = s
                val buf = ByteArray(256)
                while (true) {
                    val p = DatagramPacket(buf, buf.size)
                    s.receive(p)
                    if (!String(p.data, 0, p.length).startsWith("VIGONAVI-NAV?")) continue
                    val b = reply.toByteArray(Charsets.UTF_8)
                    try { s.send(DatagramPacket(b, b.size, p.address, p.port)) } catch (_: Exception) { }
                }
            } catch (_: Exception) { sock = null }
        }
    }

    override fun onListenerDisconnected() { try { sock?.close() } catch (_: Exception) { }; sock = null }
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
