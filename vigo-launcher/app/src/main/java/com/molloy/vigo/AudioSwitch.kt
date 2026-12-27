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
    private val volPool = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    private fun radioName(): String = try { BluetoothAdapter.getDefaultAdapter()?.name ?: "" } catch (_: Exception) { "" }

    private var misses = 0
    @Volatile private var phone: java.net.InetAddress? = null

    private fun ask(ctx: Context, m: String, quiet: Boolean = false, done: (() -> Unit)? = null) {
        val app = ctx.applicationContext
        pool.execute {
            var reply: String? = null
            try {
                DatagramSocket().use { s ->
                    // Umschalten kann dauern: notfalls verbindet das Handy die Kopfhörer erst neu
                    val end = android.os.SystemClock.elapsedRealtime() + if (m == "?" || mode == "?") 4000 else 45_000
                    s.broadcast = true; s.soTimeout = 1000
                    val q = "VIGONAVI-AUDIO $m ${radioName()}".toByteArray()
                    val buf = ByteArray(512); val pk = DatagramPacket(buf, buf.size)
                    // Im WLAN gehen Pakete verloren: jede Sekunde nachfragen, auch direkt an die letzte Adresse des Handys.
                    // Gleicher Absender-Port → die Brücke schaltet nur einmal und wiederholt sonst nur ihre Antwort.
                    while (reply == null && android.os.SystemClock.elapsedRealtime() < end) {
                        for (a in (LightLink.targets(app) + listOfNotNull(phone)).distinct()) try { s.send(DatagramPacket(q, q.size, a, 27185)) } catch (_: Exception) { }
                        try { s.receive(pk); reply = String(pk.data, 0, pk.length, Charsets.UTF_8); phone = pk.address } catch (_: java.net.SocketTimeoutException) { }
                    }
                }
            } catch (_: Exception) { }
            val r = reply
            // Im Hintergrund zählt eine einzelne verlorene Antwort noch nicht als „nicht erreichbar“
            if (r != null) misses = 0 else if (quiet && ++misses < 3) return@execute
            when {
                r == null -> { mode = "?"; lastError = "Handy nicht erreichbar" }
                r.startsWith("AUDIO FEHLER") -> lastError = r.removePrefix("AUDIO FEHLER").trim()
                else -> {
                    val p = r.removePrefix("AUDIO ").split(" ")
                    mode = p.getOrNull(0) ?: "?"; headphones = p.getOrNull(1) == "1"; lastError = ""
                }
            }
            main.post { listeners.toList().forEach { it() }; done?.invoke() }
        }
    }

    fun refresh(ctx: Context) = ask(ctx, "?")
    fun quietRefresh(ctx: Context) = ask(ctx, "?", true)

    /** Kopfhörer am Handy lauter (+) oder leiser (−). Rückgabe im Hauptthread: "Stand/Höchstwert" oder null (nicht geklappt). */
    fun volume(ctx: Context, steps: Int, done: (String?) -> Unit) {
        val app = ctx.applicationContext
        volPool.execute {
            var res: String? = null
            val q = (if (steps > 0) "VIGONAVI-LAUTER" else "VIGONAVI-LEISER").toByteArray()
            for (i in 1..kotlin.math.abs(steps)) {
                var reply: String? = null
                try {
                    // Neuer Absender-Port je Schritt: daran erkennt die Brücke doppelt empfangene Pakete
                    DatagramSocket().use { s ->
                        s.broadcast = true; s.soTimeout = 1500
                        for (a in LightLink.targets(app)) try { s.send(DatagramPacket(q, q.size, a, 27185)) } catch (_: Exception) { }
                        val buf = ByteArray(256); val pk = DatagramPacket(buf, buf.size)
                        s.receive(pk); reply = String(pk.data, 0, pk.length, Charsets.UTF_8)
                    }
                } catch (_: Exception) { }
                val r = reply
                if (r == null || !r.startsWith("LAUT ")) {
                    if (r != null && r.startsWith("LAUTNEIN ")) { mode = r.removePrefix("LAUTNEIN ").trim(); main.post { listeners.toList().forEach { it() } } }
                    break
                }
                res = r.removePrefix("LAUT ").trim().replace(' ', '/')
            }
            main.post { done(res) }
        }
    }
    fun toggle(ctx: Context) {
        val toAuto = mode == "kopf"
        val wasPlaying = MediaHub.playing
        ask(ctx, if (toAuto) "auto" else "kopf") {
            if (lastError.isNotEmpty()) android.widget.Toast.makeText(ctx.applicationContext, "Umschalten: $lastError", android.widget.Toast.LENGTH_LONG).show()
            // Nach dem Rückwechsel gibt das Radio der Bluetooth-Musik erst wieder Ton, wenn seine Musik-App kurz offen war
            if (toAuto && wasPlaying && mode == "auto" && lastError.isEmpty()) MediaHub.resumeOnRadio(ctx, 2000)
        }
    }

    /** Anzeige für den Schalter: Symbol, Text, aktiv */
    fun look(): Triple<Int, String, Boolean> = when {
        lastError.startsWith("keine Kopfhörer") -> Triple(R.drawable.ic_headset, "Keine Kopfh.", false)
        lastError.isNotEmpty() && mode == "?" -> Triple(R.drawable.ic_car, "Audio ?", false)
        mode == "kopf" -> Triple(R.drawable.ic_headset, "Kopfhörer", true)
        else -> Triple(R.drawable.ic_car, "Auto", true)
    }
}
