package com.molloy.vigo

import android.content.Context
import android.location.LocationManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Außentemperatur vom Wetterdienst Open-Meteo (ohne Anmeldung). Der Standort geht nur auf 0,1° gerundet
 * (etwa 11 km) hinaus. Der Vigo meldet laut Datenliste selbst keine Außentemperatur, nur Ansaugluft.
 */
object Weather {
    private const val EVERY = 15 * 60_000L
    private const val RETRY = 60_000L
    private const val VALID = 60 * 60_000L
    private val pool = Executors.newSingleThreadExecutor()
    private val ui by lazy { Handler(Looper.getMainLooper()) }  // erst bei Bedarf, Tests laufen ohne Android
    @Volatile private var temp: Int? = null
    @Volatile private var got = 0L
    @Volatile private var next = 0L

    /** Temperatur in °C, höchstens 60 Minuten alt, sonst null (Anzeige bleibt dann leer). */
    fun now(): Int? = temp?.takeIf { SystemClock.elapsedRealtime() - got < VALID }

    /** Darf oft aufgerufen werden, fragt höchstens alle 15 Minuten (nach einem Fehlschlag nach 1 Minute). */
    fun askIfOld(ctx: Context, done: () -> Unit) {
        val t = SystemClock.elapsedRealtime()
        if (t < next) return
        next = t + RETRY
        val app = ctx.applicationContext
        pool.execute {
            val v = try { place(app)?.let { fetch(url(it.first, it.second)) } } catch (_: Exception) { null } ?: return@execute
            temp = v; got = SystemClock.elapsedRealtime(); next = got + EVERY
            ui.post(done)
        }
    }

    fun url(lat: Double, lon: Double) = String.format(Locale.US,
        "https://api.open-meteo.com/v1/forecast?latitude=%.1f&longitude=%.1f&current=temperature_2m", lat, lon)

    fun parse(json: String): Int? = Regex("\"temperature_2m\"\\s*:\\s*(-?\\d+(?:\\.\\d+)?)").find(json)
        ?.groupValues?.get(1)?.toDoubleOrNull()?.takeIf { it in -60.0..60.0 }?.let { Math.round(it).toInt() }

    /** Frische Ortung des Radios, sonst Handy-GPS, sonst die letzte bekannte Gegend. */
    private fun place(ctx: Context): Pair<Double, Double>? {
        val sp = ctx.getSharedPreferences("weather", Context.MODE_PRIVATE)
        val own = try {
            (ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager).getLastKnownLocation(LocationManager.GPS_PROVIDER)
        } catch (_: Exception) { null }
        val fresh = own != null && SystemClock.elapsedRealtimeNanos() - own.elapsedRealtimeNanos < 30 * 60_000_000_000L
        val p = (if (fresh) own!!.latitude to own.longitude else null) ?: phone(ctx)
        if (p != null) {
            sp.edit().putString("place", String.format(Locale.US, "%.1f %.1f", p.first, p.second)).apply()
            return p
        }
        sp.getString("place", null)?.split(" ")?.let { return it[0].toDouble() to it[1].toDouble() }
        return own?.let { it.latitude to it.longitude }
    }

    private fun phone(ctx: Context): Pair<Double, Double>? = try {
        DatagramSocket().use { s ->
            s.broadcast = true; s.soTimeout = 1500
            val q = "VIGONAVI-GPS?".toByteArray()
            for (a in LightLink.targets(ctx)) try { s.send(DatagramPacket(q, q.size, a, 27186)) } catch (_: Exception) { }
            val pk = DatagramPacket(ByteArray(512), 512)
            s.receive(pk)
            val f = String(pk.data, 0, pk.length).split('\t')
            if (f[0] == "VIGONAVI-GPS" && f.size >= 8) f[1].toDouble() to f[2].toDouble() else null
        }
    } catch (_: Exception) { null }

    private fun fetch(u: String): Int? {
        val c = URL(u).openConnection() as HttpURLConnection
        return try {
            c.connectTimeout = 6000; c.readTimeout = 8000
            c.setRequestProperty("User-Agent", "VigoStart/1.0")
            if (c.responseCode == 200) parse(c.inputStream.use { String(it.readBytes()) }) else null
        } finally { c.disconnect() }
    }
}
