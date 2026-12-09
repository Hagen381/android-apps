package com.molloy.wizard

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TableLayout
import android.widget.TableRow
import android.widget.TextView

/**
 * Wizard-Zählblock: Spieler anlegen, je Runde Ansagen und Stiche eintragen,
 * Punkte automatisch rechnen. Spielstand wird nach jedem Schritt gespeichert.
 */
class MainActivity : Activity() {

    private val prefs by lazy { getSharedPreferences("wizard", MODE_PRIVATE) }
    private var game: Game? = null
    private var pad = 0

    // Eingaben der laufenden Phase
    private var bids = IntArray(0)
    private var tricks = IntArray(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pad = (12 * resources.displayMetrics.density).toInt()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        game = prefs.getString("game", null)?.let { runCatching { Game.fromJson(it) }.getOrNull() }
        showCurrent()
    }

    private fun save() {
        prefs.edit().putString("game", game?.toJson()).apply()
    }

    private fun showCurrent() {
        val g = game
        when {
            g == null -> showSetup()
            g.finished -> showScores()
            g.currentBids == null -> showBidding()
            else -> showTricks()
        }
    }

    // ---------- Bausteine ----------

    private fun page(title: String, build: LinearLayout.() -> Unit) {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            addView(TextView(context).apply {
                text = title; textSize = 22f; setTypeface(typeface, Typeface.BOLD)
                setPadding(0, 0, 0, pad)
            })
            build()
        }
        setContentView(ScrollView(this).apply { fitsSystemWindows = true; addView(root) })
    }

    private fun LinearLayout.text(t: String, size: Float = 15f, color: Int? = null): TextView =
        TextView(context).apply {
            text = t; textSize = size; color?.let { setTextColor(it) }
            setPadding(0, pad / 3, 0, pad / 3)
        }.also { addView(it) }

    private fun LinearLayout.button(t: String, enabled: Boolean = true, onClick: () -> Unit): Button =
        Button(context).apply {
            text = t; isEnabled = enabled; setOnClickListener { onClick() }
        }.also {
            addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

    /** Zeile: Name links, − Wert + rechts. */
    private fun LinearLayout.stepper(
        label: String, hint: String, value: Int, max: Int, onChange: (Int) -> Unit
    ) {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, pad / 4, 0, pad / 4)
        }
        val name = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(context).apply { text = label; textSize = 18f })
            if (hint.isNotEmpty()) addView(TextView(context).apply { text = hint; textSize = 12f; setTextColor(Color.rgb(0xFF, 0x8A, 0x65)) })
        }
        row.addView(name, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val valueView = TextView(context).apply {
            text = value.toString(); textSize = 24f; gravity = Gravity.CENTER
            minWidth = (56 * resources.displayMetrics.density).toInt()
        }
        var v = value
        fun btn(sym: String, delta: Int) = Button(context).apply {
            text = sym; textSize = 22f
            setOnClickListener {
                val nv = (v + delta).coerceIn(0, max)
                if (nv != v) { v = nv; valueView.text = v.toString(); onChange(v) }
            }
        }
        val size = (56 * resources.displayMetrics.density).toInt()
        row.addView(btn("−", -1), LinearLayout.LayoutParams(size, size))
        row.addView(valueView)
        row.addView(btn("+", 1), LinearLayout.LayoutParams(size, size))
        addView(row)
    }

    // ---------- Neues Spiel ----------

    private fun showSetup() {
        val last = prefs.getString("lastPlayers", "")!!.split("\n").filter { it.isNotBlank() }
        var count = last.size.coerceIn(3, 6).takeIf { last.isNotEmpty() } ?: 4
        var dealer = 0
        var rule = prefs.getBoolean("lastRule", true)

        fun render() {
            page("Neues Spiel") {
                text("Anzahl Spieler")
                val countRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
                for (c in 3..6) countRow.addView(Button(context).apply {
                    text = c.toString()
                    isEnabled = c != count
                    setOnClickListener { count = c; if (dealer >= count) dealer = 0; render() }
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(countRow)

                text("Namen")
                val fields = (0 until count).map { i ->
                    EditText(context).apply {
                        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
                        hint = "Spieler ${i + 1}"
                        setText(last.getOrNull(i) ?: "")
                    }.also { addView(it) }
                }

                val ruleBox = CheckBox(context).apply {
                    text = "Ansagen dürfen nicht aufgehen\n(Summe der Ansagen ≠ Kartenanzahl, der Geber muss ausweichen)"
                    isChecked = rule
                    setOnCheckedChangeListener { _, on -> rule = on }
                }
                addView(ruleBox)

                text("Wer gibt in Runde 1?")
                val dealerRow = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                fun names() = fields.mapIndexed { i, f -> f.text.toString().trim().ifEmpty { "Spieler ${i + 1}" } }
                val dealerBtn = Button(context)
                fun upd() { dealerBtn.text = "Geber: ${names()[dealer]} (tippen zum Wechseln)" }
                dealerBtn.setOnClickListener { dealer = (dealer + 1) % count; upd() }
                upd()
                dealerRow.addView(dealerBtn)
                addView(dealerRow)

                text("${60 / count} Runden (60 Karten ÷ $count Spieler)", 13f)

                button("Spiel starten") {
                    val pl = names()
                    prefs.edit().putString("lastPlayers", pl.joinToString("\n")).putBoolean("lastRule", ruleBox.isChecked).apply()
                    game = Game(pl, ruleBox.isChecked, dealer)
                    save()
                    showBidding()
                }
            }
        }
        render()
    }

    // ---------- Ansagen ----------

    private fun showBidding() {
        val g = game ?: return showSetup()
        if (bids.size != g.n) bids = IntArray(g.n)
        val order = g.bidOrder()

        fun render() {
            page("Runde ${g.roundNo} von ${g.totalRounds} · ${g.cards} ${if (g.cards == 1) "Karte" else "Karten"}") {
                text("Geber: ${g.players[g.dealer]} · Ansagen ab ${g.players[order.first()]}", 14f, Color.GRAY)
                text("ANSAGEN", 13f, Color.GRAY)

                val others = order.dropLast(1).sumOf { bids[it] }
                val forbidden = g.cards - others
                for (p in order) {
                    val hint = if (g.noEvenBids && p == g.dealer && forbidden in 0..g.cards) "darf nicht $forbidden ansagen" else ""
                    stepper(g.players[p] + if (p == g.dealer) " (Geber)" else "", hint, bids[p], g.cards) {
                        bids[p] = it; render()
                    }
                }
                val sum = bids.sum()
                val violates = g.noEvenBids && sum == g.cards
                val diff = sum - g.cards
                val info = when {
                    diff > 0 -> "Summe $sum – $diff mehr angesagt als Stiche"
                    diff < 0 -> "Summe $sum – ${-diff} weniger angesagt als Stiche"
                    else -> "Summe $sum – genau aufgehend"
                }
                text(info, 15f, if (violates) Color.rgb(0xE5, 0x39, 0x35) else null)
                if (violates) text("Regel aktiv: Die Ansagen dürfen nicht aufgehen. ${g.players[g.dealer]} muss anders ansagen.", 14f, Color.rgb(0xE5, 0x39, 0x35))

                button("Ansagen fertig → Stiche eintragen", enabled = !violates) {
                    g.currentBids = bids.copyOf()
                    tricks = IntArray(g.n)
                    save()
                    showTricks()
                }
                button("Punktestand ansehen") { showScores() }
                menuButtons()
            }
        }
        render()
    }

    // ---------- Stiche ----------

    private fun showTricks() {
        val g = game ?: return showSetup()
        val cb = g.currentBids ?: return showBidding()
        if (tricks.size != g.n) tricks = IntArray(g.n)

        fun render() {
            page("Runde ${g.roundNo} · Stiche") {
                text("${g.cards} ${if (g.cards == 1) "Stich" else "Stiche"} zu verteilen", 14f, Color.GRAY)
                for (p in g.bidOrder()) {
                    val pts = g.points(cb[p], tricks[p])
                    stepper(g.players[p], "angesagt ${cb[p]} → ${if (pts >= 0) "+" else ""}$pts", tricks[p], g.cards) {
                        tricks[p] = it; render()
                    }
                }
                val sum = tricks.sum()
                val ok = sum == g.cards
                text(
                    if (ok) "Summe $sum ✓" else "Summe $sum – es müssen genau ${g.cards} sein",
                    15f, if (ok) Color.rgb(0x43, 0xA0, 0x47) else Color.rgb(0xE5, 0x39, 0x35)
                )
                button("Runde abschließen", enabled = ok) {
                    g.rounds += Round(cb.copyOf(), tricks.copyOf())
                    g.currentBids = null
                    bids = IntArray(g.n); tricks = IntArray(g.n)
                    save()
                    showScores()
                }
                button("Zurück zu den Ansagen") {
                    bids = cb.copyOf(); g.currentBids = null; save(); showBidding()
                }
                menuButtons()
            }
        }
        render()
    }

    // ---------- Punktestand ----------

    private fun showScores() {
        val g = game ?: return showSetup()
        val totals = g.totals()
        val title = if (g.finished) "Spiel beendet" else "Punktestand nach Runde ${g.rounds.size}"
        page(title) {
            // Rangliste
            val ranking = g.players.indices.sortedByDescending { totals[it] }
            ranking.forEachIndexed { pos, p ->
                val medal = when (pos) { 0 -> "🥇"; 1 -> "🥈"; 2 -> "🥉"; else -> "${pos + 1}." }
                text("$medal  ${g.players[p]}: ${totals[p]}", if (pos == 0) 20f else 17f)
            }
            if (g.finished) text("🎉 Gewonnen hat ${g.players[ranking.first()]}!", 20f, Color.rgb(0xFF, 0xD5, 0x4F))

            // Tabelle: je Runde Gesamtstand und (Ansage/Stiche)
            if (g.rounds.isNotEmpty()) {
                text("\nVerlauf (Stand · Ansage/Stiche)", 13f, Color.GRAY)
                val table = TableLayout(context).apply { setPadding(0, pad / 2, 0, pad / 2) }
                fun cell(t: String, bold: Boolean = false, color: Int? = null) = TextView(context).apply {
                    text = t; textSize = 14f; setPadding(pad / 2, pad / 4, pad / 2, pad / 4)
                    if (bold) setTypeface(typeface, Typeface.BOLD)
                    color?.let { setTextColor(it) }
                    gravity = Gravity.CENTER
                }
                table.addView(TableRow(context).apply {
                    addView(cell("R", true))
                    g.players.forEach { addView(cell(it, true)) }
                })
                for (r in 1..g.rounds.size) {
                    val rd = g.rounds[r - 1]
                    val t = g.totalsAfter(r)
                    table.addView(TableRow(context).apply {
                        addView(cell(r.toString(), color = Color.GRAY))
                        for (p in 0 until g.n) {
                            val hit = rd.bids[p] == rd.tricks[p]
                            addView(cell("${t[p]}\n${rd.bids[p]}/${rd.tricks[p]}",
                                color = if (hit) Color.rgb(0x66, 0xBB, 0x6A) else Color.rgb(0xEF, 0x53, 0x50)))
                        }
                    })
                }
                addView(HorizontalScrollView(context).apply { addView(table) })
            }

            if (!g.finished) {
                val next = g.roundNo
                button(if (g.currentBids == null) "Weiter: Runde $next (Geber ${g.players[g.dealerOf(next)]})" else "Weiter: Stiche Runde $next") {
                    showCurrent()
                }
            }
            if (g.rounds.isNotEmpty()) button("Letzte Runde korrigieren") { undoLast() }
            button("Neues Spiel") { confirmNewGame() }
        }
    }

    private fun LinearLayout.menuButtons() {
        addView(View(context), LinearLayout.LayoutParams(1, pad))
        if (game?.rounds?.isNotEmpty() == true) button("Letzte Runde korrigieren") { undoLast() }
        button("Neues Spiel") { confirmNewGame() }
    }

    private fun undoLast() {
        val g = game ?: return
        if (g.rounds.isEmpty()) return
        AlertDialog.Builder(this)
            .setMessage("Runde ${g.rounds.size} wieder öffnen und Stiche/Ansagen korrigieren?")
            .setPositiveButton("Ja") { _, _ ->
                val last = g.rounds.removeAt(g.rounds.size - 1)
                g.currentBids = last.bids
                tricks = last.tricks.copyOf()
                bids = last.bids.copyOf()
                save()
                showTricks()
            }
            .setNegativeButton("Nein", null)
            .show()
    }

    private fun confirmNewGame() {
        AlertDialog.Builder(this)
            .setMessage("Laufendes Spiel beenden und neu starten?")
            .setPositiveButton("Neues Spiel") { _, _ ->
                game = null; bids = IntArray(0); tricks = IntArray(0)
                prefs.edit().remove("game").apply()
                showSetup()
            }
            .setNegativeButton("Abbrechen", null)
            .show()
    }
}
