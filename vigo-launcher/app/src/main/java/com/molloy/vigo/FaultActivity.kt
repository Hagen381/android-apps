package com.molloy.vigo

import android.app.Activity
import android.content.Context
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Fehlercode-Menü: gespeicherte und vorläufige Codes, Momentaufnahme, Motorstatus, Nachschlagewerk, Blinkcode, Löschen. */
class FaultActivity : Activity() {
    private class Tab(val name: String, val fill: () -> Unit)
    private lateinit var scroll: ScrollView
    private lateinit var box: LinearLayout
    private lateinit var tabs: List<Pair<Tab, TextView>>
    private var cur = 0
    private lateinit var page: DialPage
    private var open: Dtc? = null
    private var listY = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        page = FaultPage(this); val root = pageRoot(page)
        place(root, whiteHome(), 24, 12, 60, 46)
        placeBadge(root)
        place(root, plateButton("‹ Zurück") { back() }, 96, 12, 120, 46)
        tabs = listOf(
            Tab(tabName(0)) { list(Obd.stored, "Diese Fehler hat das Steuergerät fest gespeichert.", "Kein Fehler gespeichert.", Obd.codesRead) },
            Tab(tabName(1)) { list(Obd.pending, "Einmal aufgetreten. Kommt der Fehler bei der nächsten Fahrt wieder, geht die Motorlampe an.", "Kein vorläufiger Fehler.", Obd.pendingRead) },
            Tab("Momentaufnahme") { frame() },
            Tab("Motorstatus") { status() },
            Tab("Alle Codes (${Dtcs.all.size})") { all() },
            Tab("Ohne Adapter") { blink() },
            Tab("Löschen") { clear() },
        ).mapIndexed { i, t -> t to plateButton(t.name) { cur = i; open = null; listY = 0; show() }.also { place(root, it, 26, 78 + i * 89, 236, 77) } }
        box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(22), dp(14), dp(22), dp(18)) }
        scroll = ScrollView(this).apply { addView(box); isVerticalFadingEdgeEnabled = true; setFadingEdgeLength(dp(24)) }
        place(root, scroll, 276, 82, 976, 612)
        setContentView(root)
        cur = savedInstanceState?.getInt("tab") ?: 0
        open = savedInstanceState?.getString("code")?.let { Dtcs.find(it) }
        show()
    }
    override fun onSaveInstanceState(o: Bundle) { super.onSaveInstanceState(o); o.putInt("tab", cur); o.putString("code", open?.code) }
    private fun back() { if (open != null) { open = null; show(listY) } else finish() }
    @Deprecated("") override fun onBackPressed() = back()

    // Kommt der Adapter dazu oder sind neue Codes gelesen, Listen neu füllen
    private val h = android.os.Handler(android.os.Looper.getMainLooper())
    private var rev = Obd.rev
    private val tick = object : Runnable { override fun run() {
        if (rev != Obd.rev) { rev = Obd.rev; tabs[0].second.text = tabName(0); tabs[1].second.text = tabName(1); page.invalidate(); if (open == null) show(scroll.scrollY) }
        h.postDelayed(this, 1000) } }
    override fun onResume() { super.onResume(); h.post(tick) }
    override fun onPause() { super.onPause(); h.removeCallbacks(tick) }
    private fun tabName(i: Int) = if (i == 0) "Gespeichert (${if (Obd.live && !Obd.codesRead) "–" else "${Obd.stored.size}"})" else "Vorläufig (${if (Obd.live && !Obd.pendingRead) "–" else "${Obd.pending.size}"})"

    private fun show(y: Int = 0) {
        tabs.forEachIndexed { i, (_, b) -> b.background = plate(i == cur) }
        box.removeAllViews()
        open?.let { detail(it) } ?: tabs[cur].first.fill()
        scroll.post { scroll.scrollTo(0, y) }
    }

    // ---------- Bausteine ----------

    private fun text(s: String, size: Float, color: Int = Dc.WHITE, bold: Boolean = false, top: Int = 0, parent: LinearLayout = box): TextView = TextView(this).apply {
        text = s; textSize = size; setTextColor(color); typeface = exo(bold); setLineSpacing(0f, 1.12f)
        parent.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) })
    }
    private fun head(s: String, top: Int = 18) = text(s.uppercase(java.util.Locale.GERMANY), 15f, Dc.DIM, true, top)
    private fun example() { if (!Obd.live) text("Beispiel – noch nichts aus deinem Auto gelesen. Echte Daten kommen erst mit dem OBD-Adapter.", 17f, Dc.YELLOW, true) }
    private fun row(a: String, b: String) {
        val r = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(9), 0, dp(9)) }
        r.addView(TextView(this).apply { text = a; textSize = 19f; setTextColor(0xFFDDDDDD.toInt()); typeface = exo(false) }, LinearLayout.LayoutParams(0, -2, 1f))
        r.addView(TextView(this).apply { text = b; textSize = 20f; setTextColor(Dc.WHITE); typeface = exo(true) })
        box.addView(r); line()
    }
    private fun line() = box.addView(View(this).apply { setBackgroundColor(0x24FFFFFF) }, LinearLayout.LayoutParams(-1, dp(1)))

    private fun codeRow(d: Dtc) {
        val r = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(66); setPadding(dp(14), dp(6), dp(14), dp(6)); isClickable = true
            background = plate(false); setOnClickListener { listY = scroll.scrollY; open = d; show() }
        }
        r.addView(TextView(this).apply { text = d.code; textSize = 24f; setTextColor(if (d.lamp) Dc.RED_HI else Dc.YELLOW); typeface = exo(true) }, LinearLayout.LayoutParams(dp(110), -2))
        r.addView(TextView(this).apply { text = d.title; textSize = 19f; setTextColor(Dc.WHITE); typeface = exo(true) }, LinearLayout.LayoutParams(0, -2, 1f))
        if (d.blink.isNotEmpty()) r.addView(TextView(this).apply { text = "blinkt ${d.blink}"; textSize = 17f; setTextColor(Dc.DIM); typeface = exo(false); setPadding(0, 0, dp(18), 0) })
        r.addView(TextView(this).apply { text = "›"; textSize = 26f; setTextColor(Dc.DIM) })
        box.addView(r, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
    }
    private fun legend() = text("Rot = Motorlampe geht an, Gelb = Lampe bleibt aus", 16f, Dc.DIM, top = 6)

    // ---------- Seiten ----------

    private fun list(codes: List<String>, info: String, none: String, read: Boolean) {
        example()
        if (Obd.live && !read) { text("Noch nicht gelesen", 28f, Dc.WHITE, true, 6); text("Das Auto hat diese Liste nicht herausgegeben. Zündung an?", 19f, 0xFFDDDDDD.toInt(), top = 6); return }
        text(info, 18f, 0xFFDDDDDD.toInt(), top = if (Obd.live) 0 else 6)
        if (codes.isEmpty()) { text(none, 28f, Dc.WHITE, true, 24); return }
        for (c in codes) codeRow(Dtcs.find(c) ?: Dtc(c, "", "Steht nicht in der Liste deines Motors", listOf("In der Werkstatt prüfen lassen"), page = "–"))
        legend()
    }

    private fun detail(d: Dtc) {
        if (cur < 2) example()
        text(d.code, 40f, if (d.lamp) Dc.RED_HI else Dc.YELLOW, true)
        text(d.title, 25f, Dc.WHITE, true)
        head("Was das Auto macht")
        text(if (d.safe.isEmpty()) "Kein Notlauf im Handbuch genannt." else "${d.safe}, ${d.until}.", 20f, top = 2)
        text(if (d.lamp) "Die Motorlampe leuchtet." else "Die Motorlampe bleibt aus.", 20f, top = 2)
        if (!d.stored) text("Wird nicht dauerhaft gespeichert.", 20f, top = 2)
        head("Mögliche Ursachen laut Handbuch")
        for (c in d.causes) text("•  $c", 20f, top = 3)
        head("Nachschlagen")
        text((if (d.blink.isEmpty()) "Kein Blinkcode" else "Blinkcode ${d.blink}" + if (d.blink[0] == 'A') " (A = zehnmal blinken)" else "") + "  ·  Hilux-Handbuch Seite ${d.page}", 18f, 0xFFDDDDDD.toInt(), top = 2)
    }

    private fun frame() {
        example()
        text("Das Steuergerät merkt sich, wie der Motor lief, als der Fehler auftrat. So sieht man, ob es zum Beispiel kalt, im Stand oder unter Last passiert ist.", 18f, 0xFFDDDDDD.toInt(), top = 6)
        if (Obd.live && Obd.frame.isEmpty()) { text(if (Obd.codesRead && Obd.stored.isEmpty()) "Kein Fehler gespeichert, darum auch keine Momentaufnahme." else "Das Auto hat keine Momentaufnahme geliefert.", 22f, Dc.WHITE, true, 18); return }
        head("Zustand bei ${Obd.frameCode}")
        for ((a, b) in Obd.frame) row(a, b)
        text("Welche dieser Werte der Vigo wirklich ablegt, zeigt erst der Adapter.", 16f, Dc.DIM, top = 10)
    }

    private fun status() {
        example()
        head("Fehlerspeicher", 8)
        for ((a, b) in Obd.status) row(a, b)
        head("Diagnoseanschluss laut Handbuch")
        row("Protokoll", "ISO 14230 (KWP) auf Kontakt 7"); row("Spannung für die Prüfung", "11 bis 14 V")
        text("Welche dieser Werte der Vigo wirklich ausgibt, zeigt erst der Adapter.", 16f, Dc.DIM, top = 10)
    }

    private fun all() {
        text("Alle Fehlercodes deines Motors 1KD-FTV aus dem Hilux-Werkstatthandbuch. Das ist nur zum Nachschlagen, keine Anzeige von Fehlern.", 18f, 0xFFDDDDDD.toInt())
        legend()
        for (d in Dtcs.all) codeRow(d)
    }

    private fun blink() {
        text("Fehlercodes ohne Adapter auslesen", 25f, Dc.WHITE, true)
        text("Laut Handbuch zeigt die Motorlampe die Codes auch als Blinkzeichen.", 19f, 0xFFDDDDDD.toInt(), top = 4)
        listOf("Zündung einschalten, Motor nicht starten.", "Am Diagnosestecker Kontakt 13 (TC) mit Kontakt 4 (CG) verbinden.",
            "Blinkt die Motorlampe ganz gleichmäßig und schnell, ist kein Fehler gespeichert.",
            "Sonst Blinkzeichen zählen: erste Ziffer, kurze Pause, zweite Ziffer. Einmal und dann zweimal heißt 12.",
            "Mehrere Codes kommen nacheinander, dann beginnt es von vorn.",
            "Verbindung entfernen. Die Zahl steht unter „Alle Codes“ rechts in jeder Zeile.").forEachIndexed { i, s -> text("${i + 1}.  $s", 20f, top = 9) }
        text("Achtung: Kontakt 16 führt immer Batteriespannung. Wer ihn versehentlich mit 4 oder 5 verbindet, macht einen Kurzschluss. Im Zweifel auf den Adapter warten.", 19f, Dc.YELLOW, true, 16)
        text("An deinem Auto noch nicht ausprobiert.", 17f, Dc.DIM, top = 10)
    }

    private fun clear() {
        text("Fehlercodes löschen", 25f, Dc.WHITE, true)
        text("Diese App kann noch nicht löschen, sie liest nur.", 20f, Dc.YELLOW, true, 6)
        head("Vorher wichtig")
        listOf("Löschen repariert nichts. Ist die Ursache noch da, kommt der Code wieder.", "Codes und Momentaufnahme vorher notieren, beides wird zusammen gelöscht.",
            "Während der Garantie erst dem Händler zeigen, dann löschen.", "Zündung an, Motor aus.").forEach { text("•  $it", 20f, top = 6) }
    }
}

private class FaultPage(ctx: Context) : DialPage(ctx) {
    override fun drawBase(c: Canvas) {
        dp.text(c, "FEHLERCODES", 236f, 46f, 27f, Dc.WHITE, Paint.Align.LEFT, true)
        dp.text(c, Obd.label + if (Obd.live) "" else " – kein OBD", 1040f, 43f, 18f, if (Obd.live) Dc.SUB else Dc.YELLOW, Paint.Align.RIGHT)
        dp.box(c, 274f, 78f, 980f, 620f)
    }
    override fun drawLive(c: Canvas) {}
}
