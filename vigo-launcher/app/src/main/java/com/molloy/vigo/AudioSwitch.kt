package com.molloy.vigo

import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.os.Handler
import android.os.Looper
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.util.concurrent.Executors

/**
 * Schalter „Auto / Kopfhörer“: bittet die Brücke in „Vigo Navi“ (UDP 27185), die Musik des Handys
 * aufs Radio oder auf die Bluetooth-Kopfhörer am Handy zu legen.
 */
object AudioSwitch {
    /** "auto", "kopf" oder "?" (unbekannt / Handy nicht erreichbar) */
    @Volatile var mode = "?"
    @Volatile var headphones = false
    @Volatile var lastError = ""
    val listeners = mutableSetOf<() -> Unit>()
    private val pool = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    private fun radioName(): String = try { BluetoothAdapter.getDefaultAdapter()?.name ?: "" } catch (_: Exception) { "" }

    private fun ask(ctx: Context, m: String) {
        val app = ctx.applicationContext
        pool.execute {
            var reply: String? = null
            try {
                DatagramSocket().use { s ->
                    s.broadcast = true; s.soTimeout = 4000
                    val q = "VIGONAVI-AUDIO $m ${radioName()}".toByteArray()
                    for (a in LightLink.targets(app)) try { s.send(DatagramPacket(q, q.size, a, 27185)) } catch (_: Exception) { }
                    val buf = ByteArray(512); val pk = DatagramPacket(buf, buf.size)
                    s.receive(pk); reply = String(pk.data, 0, pk.length, Charsets.UTF_8)
                }
            } catch (_: Exception) { }
            val r = reply
            when {
                r == null -> { mode = "?"; lastError = "Handy nicht erreichbar" }
                r.startsWith("AUDIO FEHLER") -> lastError = r.removePrefix("AUDIO FEHLER").trim()
                else -> {
                    val p = r.removePrefix("AUDIO ").split(" ")
                    mode = p.getOrNull(0) ?: "?"; headphones = p.getOrNull(1) == "1"; lastError = ""
                }
            }
            main.post { listeners.toList().forEach { it() } }
        }
    }

    fun refresh(ctx: Context) = ask(ctx, "?")
    fun toggle(ctx: Context) = ask(ctx, if (mode == "kopf") "auto" else "kopf")

    /** Anzeige für den Schalter: Symbol, Text, aktiv */
    fun look(): Triple<Int, String, Boolean> = when {
        lastError.startsWith("keine Kopfhörer") -> Triple(R.drawable.ic_headset, "Keine Kopfh.", false)
        lastError.isNotEmpty() && mode == "?" -> Triple(R.drawable.ic_car, "Audio ?", false)
        mode == "kopf" -> Triple(R.drawable.ic_headset, "Kopfhörer", true)
        else -> Triple(R.drawable.ic_car, "Auto", true)
    }
}
