package com.molloy.navi

import android.content.Context
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder

/** Auswertung von Google-Maps-Links und -Texten. Ohne Android, damit testbar. */
object MapsText {
    private const val N = """(-?\d{1,3}\.\d+)"""
    private val LINK = Regex("""https?://\S+""")

    /** Erster Google-Maps-Link im Text (nur Google-Adressen), sonst null. */
    fun link(text: String): String? = LINK.findAll(text).map { it.value.trimEnd('.', ',', ')') }.firstOrNull { google(it) }

    fun google(url: String): Boolean {
        val host = Regex("""^https?://([^/?#:]+)""").find(url)?.groupValues?.get(1)?.lowercase() ?: return false
        return host == "goo.gl" || host.endsWith(".goo.gl") || Regex("""(^|\.)google\.(com|[a-z]{2}|co\.[a-z]{2}|com\.[a-z]{2})$""").containsMatchIn(host)
    }

    private fun decode(s: String) = try { URLDecoder.decode(s, "UTF-8") } catch (_: Exception) { s }

    /** „Breite,Länge“ aus einem Maps-Link; der Ort selbst geht vor dem Kartenausschnitt. */
    fun coord(url: String): String? {
        val u = decode(decode(url))
        for (r in listOf("""!3d$N!4d$N""", """[?&](?:q|query|destination|daddr|ll)=(?:loc:)?$N,\s*$N""", """/(?:search|place|dir/[^/]*)/$N,\s*$N""", """@$N,$N"""))
            Regex(r).find(u)?.let { val (a, b) = it.destructured; if (a.toDouble() in -90.0..90.0 && b.toDouble() in -180.0..180.0) return "$a,$b" }
        return null
    }

    /** Name oder Adresse aus einem Maps-Link ohne Koordinaten. */
    fun query(url: String): String? {
        val q = Regex("""[?&](?:q|query|destination)=([^&#]+)""").find(url)?.groupValues?.get(1)
            ?: Regex("""/maps/place/([^/@?#]+)""").find(url)?.groupValues?.get(1)
        return q?.let { decode(it).trim() }?.takeIf { it.isNotEmpty() && !it.startsWith("http") }
    }

    /** Geteilter Text ohne Links, in einer Zeile. */
    fun name(text: String): String = text.replace(LINK, " ").replace(Regex("""\s+"""), " ").trim().take(200)
}

/** Schnellziele fürs Auto. Sie bleiben auf dem Handy; das Radio kennt nur die Nummer. */
object Ziele {
    val NAMEN = listOf("Gym", "Zu Hause")   // Nummer 1 und 2
    private fun p(c: Context) = c.getSharedPreferences("ziele", Context.MODE_PRIVATE)
    /** Was Maps als Ziel bekommt: „Breite,Länge“ oder Name/Adresse. */
    fun ziel(c: Context, nr: Int): String = p(c).getString("z$nr", "") ?: ""
    fun text(c: Context, nr: Int): String = p(c).getString("t$nr", "") ?: ""
    fun save(c: Context, nr: Int, ziel: String, text: String) {
        p(c).edit().putString("z$nr", ziel.take(300)).putString("t$nr", text.take(200)).apply()
        Bridge.sendZiele(c)
    }

    /** Kurzlink auflösen (nur Google-Adressen). Ergebnis: Koordinaten oder Name, null = nichts Brauchbares. Nicht im Hauptthread. */
    fun resolve(link: String): Pair<String?, String?> {
        var u = link; var name: String? = null
        repeat(7) {
            if (!MapsText.google(u)) return null to name
            MapsText.coord(u)?.let { c -> return c to (name ?: MapsText.query(u)?.takeIf { it != c }) }
            MapsText.query(u)?.let { name = it }
            val con = (URL(u).openConnection() as HttpURLConnection).apply { instanceFollowRedirects = false; connectTimeout = 6000; readTimeout = 6000 }
            val next = try { if (con.responseCode in 300..399) con.getHeaderField("Location") else null } finally { con.disconnect() }
            u = URL(URL(u), next ?: return null to name).toString()
        }
        return null to name
    }
}
