package com.molloy.navi

/**
 * Links zu Google Maps, die im Mirror angetippt werden (WhatsApp, Claude …).
 * Läuft Maps schon, bekommt es den Link nur zugerufen; beim Verschieben auf die Radio-Anzeige baut Android die Ansicht
 * neu auf und der Ort geht verloren. Deshalb den zuletzt gestarteten Link nachschlagen und dort noch einmal öffnen.
 * Quelle ist „dumpsys activity starter“ (Format an Android 16 im Emulator geprüft, 02.01.2027).
 * Der Link verrät Orte: nie ins Protokoll schreiben, nie ans Radio schicken.
 */
object MapsLink {
    const val PKG = "com.google.android.apps.maps"
    private val TIME = Regex("""mLastStartActivityTimeMs=\D*.*?(\d{1,2}):(\d\d):(\d\d)""")
    private val FROM = Regex("""launchedFromPackage=(\S+)""")
    private val INTENT = Regex("""Intent \{.*?\bact=android\.intent\.action\.VIEW\b.*?\bdat=(\S+) .*?\bcmp=com\.google\.android\.apps\.maps/""")

    /** Zuletzt gestarteter Maps-Link, wenn er höchstens [maxAge] Sekunden alt ist und nicht von der Brücke selbst stammt.
     *  [nowSec] = Uhrzeit in Sekunden seit Mitternacht; verglichen wird auf 12 Stunden, weil das Datum je nach Sprache anders aussieht. */
    fun find(dump: String, nowSec: Int, maxAge: Int): String? {
        val d = dump.substringAfter("mLastStarter:", "")
        val t = TIME.find(d)?.groupValues ?: return null
        val age = Math.floorMod(nowSec - (t[1].toInt() * 3600 + t[2].toInt() * 60 + t[3].toInt()), 43_200)
        if (age > maxAge && age < 43_198) return null
        val a = d.substringAfter("mStartActivity:", "")
        if (FROM.find(a)?.groupValues?.get(1).let { it == "com.android.shell" || it == PKG }) return null
        return INTENT.find(a.lineSequence().firstOrNull { it.trim().startsWith("Intent {") } ?: return null)?.groupValues?.get(1)?.let { clean(it) }
    }

    /** Warum [find] nichts geliefert hat, fürs Protokoll. Nennt nur App-Namen, Alter und Art, nie den Link selbst. */
    fun why(dump: String, nowSec: Int, maxAge: Int): String {
        val d = dump.substringAfter("mLastStarter:", "")
        if (d.isEmpty()) return "kein letzter Start in der Ausgabe (${dump.length} Zeichen)"
        val t = TIME.find(d)?.groupValues ?: return "Uhrzeit nicht erkannt"
        val age = Math.floorMod(nowSec - (t[1].toInt() * 3600 + t[2].toInt() * 60 + t[3].toInt()), 43_200)
        val a = d.substringAfter("mStartActivity:", "")
        val from = FROM.find(a)?.groupValues?.get(1) ?: "unbekannt"
        val line = a.lineSequence().firstOrNull { it.trim().startsWith("Intent {") } ?: return "kein Aufruf gefunden, von $from"
        val act = Regex("""\bact=(\S+)""").find(line)?.groupValues?.get(1)?.substringAfterLast('.') ?: "ohne"
        val cmp = Regex("""\bcmp=([^/\s]+)/""").find(line)?.groupValues?.get(1) ?: "offen"
        val art = Regex("""\bdat=([A-Za-z][A-Za-z0-9+.-]*):""").find(line)?.groupValues?.get(1)?.lowercase() ?: "ohne"
        val kurz = if (Regex("""\bdat=\S*/(\.\.\.|…)(\s|$)""").containsMatchIn(line)) " (gekürzt)" else ""
        return "letzter Start vor $age s (erlaubt $maxAge), von $from, Ziel $cmp, Aktion $act, Art $art$kurz"
    }

    /** Kartenlink aus einem App-Start mit Ziel [pkg]; auch, wenn ihn erst ein Browser öffnen soll. null = kein Kartenlink. */
    fun direct(uri: String, pkg: String): String? {
        val u = clean(uri) ?: return null
        if (pkg == PKG || u.startsWith("geo:", true) || uri.startsWith("google.navigation:", true)) return u
        val m = Regex("""^https?://([^/?#]+)(/[^?#]*)?""", RegexOption.IGNORE_CASE).find(u) ?: return null
        val host = m.groupValues[1].lowercase(); val path = m.groupValues[2].lowercase()
        return u.takeIf { host.startsWith("maps.") || path == "/maps" || path.startsWith("/maps/") }
    }

    fun isShort(u: String) = Regex("""^https?://([a-z0-9-]+\.)*goo\.gl(/.*)?$""", RegexOption.IGNORE_CASE).matches(u)
    /**
     * Google-Kurzlink (so teilt WhatsApp Orte aus Maps) in den vollen Kartenlink auflösen; Maps nimmt den Kurzlink auf der Radio-Anzeige nicht an.
     * Gefragt wird nur Google selbst, und nur ein Kartenlink von Google wird angenommen. [ask] liefert die Weiterleitung zu einer Adresse.
     */
    fun expand(u: String, ask: (String) -> String? = ::redirect): String? {
        var x = u
        repeat(4) {
            val n = ask(x.replaceFirst(Regex("^http:", RegexOption.IGNORE_CASE), "https:")) ?: return null
            val d = direct(n, "") ?: return null
            if (!isShort(d)) return d
            x = d
        }
        return null
    }
    private fun redirect(u: String): String? {
        val c = java.net.URL(u).openConnection() as java.net.HttpURLConnection
        return try {
            c.instanceFollowRedirects = false; c.connectTimeout = 4000; c.readTimeout = 4000; c.setRequestProperty("User-Agent", "Mozilla/5.0")
            if (c.responseCode in 300..399) c.getHeaderField("Location") else null
        } catch (_: java.io.IOException) { null } finally { c.disconnect() }
    }

    /** Form eines Aufrufs fürs Protokoll: nur Art, Google-Adresse und Namen der Angaben, nie deren Inhalt. */
    fun shape(uri: String?): String {
        if (uri == null) return "ohne Link"
        val art = Regex("^([A-Za-z][A-Za-z0-9+.-]{0,30}):").find(uri)?.groupValues?.get(1)?.lowercase() ?: return "unbekannt"
        val host = Regex("""^https?://([^/?#]+)""", RegexOption.IGNORE_CASE).find(uri)?.groupValues?.get(1)?.lowercase()?.let { if (Regex("""([a-z0-9-]+\.)*(google(\.[a-z]{2,3}){1,2}|goo\.gl)""").matches(it)) " $it" else " andere Seite" } ?: ""
        val q = Regex("""[?&]([A-Za-z_]{1,20})=""").findAll(uri).map { it.groupValues[1] }.distinct().take(8).joinToString(",")
        return art + host + (if (q.isEmpty()) "" else " mit $q") + ", ${uri.length} Zeichen" + if (uri.any { it.isWhitespace() }) ", Leerzeichen" else ""
    }

    /**
     * Orts-Link als Route dorthin. Bei gesperrtem Handy ignoriert Maps Orts-Links, geo: und google.navigation:, einen Routen-Link zeigt es
     * (im Emulator mit Android 16 geprüft, 02.01.2027). null = kein Ort erkennbar oder schon eine Route.
     */
    fun asRoute(u: String): String? {
        fun p(n: String) = Regex("[?&]$n=([^&#]+)").find(u)?.groupValues?.get(1)
        val num = """-?\d{1,3}(?:\.\d+)?"""
        fun pos(s: String?) = s?.let { Regex("^($num)(?:,|%2C)($num)", RegexOption.IGNORE_CASE).find(it) }?.let { it.groupValues[1] + "," + it.groupValues[2] }?.takeIf { it != "0,0" }
        val ort = if (u.startsWith("geo:", true)) p("q")?.let { pos(it) ?: it } ?: pos(u.substring(4)) else {
            val path = u.substringBefore('?').substringBefore('#')
            if ("/maps/dir" in path || p("daddr") != null || p("destination") != null) return null
            val d = Regex("!3d($num)!4d($num)").find(u)?.let { it.groupValues[1] + "," + it.groupValues[2] }
            val name = Regex("/maps/(?:place|search)/([^/@]+)").find(path)?.groupValues?.get(1)
            d ?: p("q") ?: p("query") ?: name ?: pos(path.substringAfter("/@", "")) ?: pos(p("ll"))
        }
        return ort?.let { "https://www.google.com/maps/dir/?api=1&destination=${it.replace("&", "%26")}&travelmode=driving" }
    }

    /** Nur Karten-Links durchlassen. Den Navigations-Link ignoriert Maps auf der Radio-Anzeige, darum als Routen-Link. */
    fun clean(raw: String): String? {
        // Ortsnamen kommen manchmal mit Leerzeichen, etwa „geo:…?q=…(Mein Ort)“
        val u = raw.trim().replace(Regex("\\s+"), "%20")
        if (u.length > 4000 || u.any { it.isISOControl() || it.isWhitespace() }) return null
        if (u.endsWith("/...") || u.endsWith("/…")) return null   // vom System gekürzt, der Ort fehlt
        if (u.startsWith("geo:", true)) return u
        if (u.startsWith("google.navigation:", true)) {
            val q = Regex("""[?:&]q=([^&]+)""").find(u)?.groupValues?.get(1) ?: return null
            return "https://www.google.com/maps/dir/?api=1&destination=$q&dir_action=navigate"
        }
        val host = Regex("""^https?://([^/?#]+)""", RegexOption.IGNORE_CASE).find(u)?.groupValues?.get(1)?.lowercase() ?: return null
        return u.takeIf { host == "goo.gl" || host.endsWith(".goo.gl") || Regex("""([a-z0-9-]+\.)*google(\.[a-z]{2,3}){1,2}""").matches(host) }
    }
}
