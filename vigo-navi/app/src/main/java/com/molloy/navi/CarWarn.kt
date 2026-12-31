package com.molloy.navi

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock

/** Warnungen des Autoradios als Meldung mit Ton. Das Radio schickt nur Kennung, Stufe und Messwert; die Texte stehen hier. */
object CarWarn {
    class Msg(val key: String, val red: Boolean, val title: String, val text: String)

    private val TEXT = mapOf(
        "cool" to ("Motor zu heiß" to "Anhalten und abkühlen lassen. Kühlerdeckel nicht öffnen."),
        "warm" to ("Motor wird zu warm" to "Klima aus und Last wegnehmen."),
        "atf" to ("Getriebeöl zu heiß" to "Anhalten und abkühlen lassen."),
        "charge" to ("Batterie wird nicht geladen" to "Verbraucher aus. Lichtmaschine bald prüfen lassen."),
        "over" to ("Bordspannung zu hoch" to "Lichtmaschine bald prüfen lassen."),
        "bat" to ("Batterie wird leer" to "Radio und Zündung aus oder Motor starten."),
        "boost" to ("Ladedruck zu hoch" to "Gas wegnehmen. Turbo prüfen lassen."),
        "iat" to ("Ansaugluft sehr heiß" to "Last wegnehmen. Ladeluftkühler prüfen, falls es bleibt."),
        "rail" to ("Raildruck zu niedrig" to "Dieselfilter und Einspritzung prüfen lassen."),
        "code" to ("Fehlercode oder Motorlampe" to "Im Radio unter Fehlercodes nachsehen."),
        "vorl" to ("Vorläufiger Fehlercode" to "Im Radio unter Fehlercodes nachsehen."),
        "test" to ("Testwarnung" to "So sieht eine Warnung vom Auto aus."),
    ) + (1..4).associate { "zyl$it" to ("Einspritzdüse $it auffällig" to "Einspritzdüse prüfen lassen.") }
    private val FORM = Regex("""VIGONAVI-WARN ([a-z]{3,6}[1-4]?) (rot|gelb)(?: ([0-9A-Za-z ,.°³/+−-]{1,30}))?""")

    /** null = unbekannt oder unzulässig. */
    fun parse(m: String): Msg? {
        val (key, level, value) = (FORM.matchEntire(m.trim()) ?: return null).destructured
        val (title, text) = TEXT[key] ?: return null
        return Msg(key, level == "rot", if (value.isEmpty()) title else "$title: $value", text)
    }

    private val last = HashMap<String, Long>()

    /** Antwort ans Radio. Dieselbe Warnung kommt über mehrere Wege an und klingelt darum nur einmal je Minute. */
    @Synchronized fun handle(c: Context, m: String): String {
        val w = parse(m) ?: return "VIGONAVI-WARN unbekannt"
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("warnung", "Warnungen vom Auto", NotificationManager.IMPORTANCE_HIGH).apply {
            enableVibration(true); vibrationPattern = longArrayOf(0, 400, 200, 400) })
        if (!nm.areNotificationsEnabled() || nm.getNotificationChannel("warnung").importance == NotificationManager.IMPORTANCE_NONE) return "VIGONAVI-WARN gesperrt"
        val now = SystemClock.elapsedRealtime()
        if (now - (last[w.key] ?: -60_000L) < 60_000) return "VIGONAVI-WARN gezeigt"
        last[w.key] = now
        val open = PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(c, "warnung").setSmallIcon(R.drawable.ic_vigo).setColor(if (w.red) 0xFFD8141C.toInt() else 0xFFE59A00.toInt())
            .setContentTitle(w.title).setContentText(w.text).setStyle(Notification.BigTextStyle().bigText(w.text))
            .setCategory(Notification.CATEGORY_ALARM).setContentIntent(open).setAutoCancel(true).setShowWhen(true).build()
        // Vorher entfernen, damit eine Wiederholung nach zehn Minuten wieder klingelt
        nm.cancel("warnung", w.key.hashCode()); nm.notify("warnung", w.key.hashCode(), n)
        return "VIGONAVI-WARN gezeigt"
    }
}
