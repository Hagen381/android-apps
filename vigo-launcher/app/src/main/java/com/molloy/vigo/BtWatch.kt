package com.molloy.vigo

import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import java.net.DatagramPacket
import java.net.DatagramSocket

/**
 * Bluetooth-Wache: Nach dem Aufwachen geht der Startbefehl des Radios manchmal verloren (26.12.2026) –
 * Bluetooth steht dann auf „an“, ist aber aus. Dann neu starten und danach dem Handy einmal Bescheid geben.
 * Wer Bluetooth von Hand ausschaltet, behält das.
 */
object BtWatch {
    private val h = Handler(Looper.getMainLooper())
    private var started = false
    private var offSince = 0L
    private var tries = 0

    fun start(ctx: Context) {
        if (started) return
        started = true
        val app = ctx.applicationContext
        h.postDelayed(object : Runnable {
            override fun run() { try { tick(app) } catch (_: Exception) { }; h.postDelayed(this, 10_000) }
        }, 10_000)
    }

    /** Wartezeit bis zum nächsten Versuch: erst viermal nach 25 s, danach alle 2 Minuten. */
    fun waitMs(tries: Int) = if (tries < 4) 25_000L else 120_000L

    /** Laut Einstellung des Radios soll Bluetooth an sein. */
    fun wanted(ctx: Context) = Settings.Global.getInt(ctx.contentResolver, Settings.Global.BLUETOOTH_ON, 0) != 0
    @Volatile var restarting = false
        private set

    /** Schalter im Bluetooth-Menü: läuft es, dann aus; steht es, dann an. Hängt es, vorher sauber ausschalten. */
    @Suppress("DEPRECATION", "MissingPermission")
    fun toggle(ctx: Context) {
        val ad = BluetoothAdapter.getDefaultAdapter() ?: return
        if (ad.isEnabled) { ad.disable(); return }
        if (!wanted(ctx)) { ad.enable(); return }
        restarting = true; ad.disable()
        h.postDelayed({ ad.enable() }, 1500); h.postDelayed({ restarting = false }, 7000)
    }

    fun isOn() = try { BluetoothAdapter.getDefaultAdapter()?.state == BluetoothAdapter.STATE_ON } catch (_: Exception) { false }
    private var lastOn: Boolean? = null

    private fun tick(ctx: Context) {
        val ad = BluetoothAdapter.getDefaultAdapter() ?: return
        // Dem Handy sofort sagen, ob es verbinden kann – sonst zeigt es dort jede Minute „keine Verbindung“
        val on = isOn()
        if (on != lastOn) { lastOn = on; PhoneInfo.heartbeat(ctx) }
        val now = SystemClock.uptimeMillis()
        if (ad.state != BluetoothAdapter.STATE_OFF) {
            offSince = 0L
            if (tries > 0 && ad.state == BluetoothAdapter.STATE_ON) { tries = 0; h.postDelayed({ tellPhone(ctx) }, 5000) }
            return
        }
        if (restarting) return
        if (!wanted(ctx)) { offSince = 0L; tries = 0; return }
        if (offSince == 0L) { offSince = now; return }
        if (now - offSince < waitMs(tries)) return
        offSince = now; tries++
        android.util.Log.i("VigoStart", "Bluetooth hängt – Neustart, Versuch $tries")
        @Suppress("DEPRECATION")
        if (tries % 2 == 1) ad.enable() else { ad.disable(); h.postDelayed({ ad.enable() }, 3000) }
    }

    /** Fester Hinweis an den Vigo-Connector: Bluetooth am Radio ist wieder da, bitte einmal verbinden. */
    private fun tellPhone(ctx: Context) = Thread {
        try {
            DatagramSocket().use { s -> s.broadcast = true; val q = "VIGONAVI-BT".toByteArray()
                for (a in LightLink.targets(ctx)) try { s.send(DatagramPacket(q, q.size, a, 27185)) } catch (_: Exception) { } }
        } catch (_: Exception) { }
    }.start()
}
