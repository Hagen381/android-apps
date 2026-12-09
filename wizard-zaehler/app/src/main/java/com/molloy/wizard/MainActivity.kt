package com.molloy.wizard

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TableLayout
import android.widget.TableRow
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/**
 * Wizard-Zählblock: Spieler anlegen, je Runde Ansagen und Stiche eintragen,
 * Punkte automatisch rechnen. Spielstand wird nach jedem Schritt gespeichert.
 */
class MainActivity : Activity() {

    // Farben
    private val bg = Color.rgb(0x12, 0x14, 0x1C)
    private val surface = Color.rgb(0x1E, 0x22, 0x30)
    private val primary = Color.rgb(0x5C, 0x6B, 0xC0)
    private val gold = Color.rgb(0xFF, 0xD5, 0x4F)
    private val green = Color.rgb(0x66, 0xBB, 0x6A)
    private val red = Color.rgb(0xEF, 0x53, 0x50)
    private val orange = Color.rgb(0xFF, 0x8A, 0x65)
    private val muted = Color.rgb(0x9A, 0xA0, 0xB4)

    private val prefs by lazy { getSharedPreferences("wizard", MODE_PRIVATE) }
    private var game: Game? = null
    private val d by lazy { resources.displayMetrics.density }
    private fun dp(v: Int) = (v * d).toInt()

    // Eingaben der laufenden Phase
    private var bids = IntArray(0)
    private var tricks = IntArray(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.statusBarColor = primary
        window.navigationBarColor = bg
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

    private fun rounded(color: Int, radius: Int = 16, stroke: Int? = null) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radius).toFloat()
        stroke?.let { setStroke(dp(2), it) }
    }

    /** Seite mit eigener Kopfleiste; Abstand zu Status- und Navigationsleiste wird selbst berechnet. */
    private fun page(title: String, subtitle: String = "", build: LinearLayout.() -> Unit) {
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(primary)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            addView(TextView(context).apply {
                text = title; textSize = 24f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
                setTypeface(typeface, Typeface.BOLD)
            })
            if (subtitle.isNotEmpty()) addView(TextView(context).apply {
                text = subtitle; textSize = 15f; setTextColor(Color.argb(220, 255, 255, 255)); gravity = Gravity.CENTER
            })
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(24))
            build()
        }
        val scroll = ScrollView(this).apply { isFillViewport = true; addView(content) }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
            addView(header)
            addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        val frame = FrameLayout(this).apply { setBackgroundColor(primary); addView(root) }
        ViewCompat.setOnApplyWindowInsetsListener(frame) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, 0)
            content.setPadding(dp(16), dp(16), dp(16), dp(24) + bars.bottom)
            insets
        }
        setContentView(frame)
        ViewCompat.requestApplyInsets(frame)
    }

    private fun LinearLayout.label(t: String, size: Float = 14f, color: Int = muted, center: Boolean = false): TextView =
        TextView(context).apply {
            text = t; textSize = size; setTextColor(color)
            if (center) gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, dp(6))
        }.also { addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)) }

    private fun LinearLayout.bigButton(t: String, enabled: Boolean = true, filled: Boolean = true, onClick: () -> Unit): Button =
        Button(context).apply {
            text = t; textSize = 17f; isAllCaps = false; isEnabled = enabled
            setTextColor(if (enabled) Color.WHITE else muted)
            background = rounded(if (!enabled) surface else if (filled) primary else surface)
            stateListAnimator = null
            setOnClickListener { onClick() }
        }.also {
            addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56)).apply { topMargin = dp(10) })
        }

    private fun LinearLayout.card(build: LinearLayout.() -> Unit): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(surface)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            build()
        }.also { addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) }) }

    /** Karte: Name links, − Wert + rechts. */
    private fun LinearLayout.stepper(
        label: String, hint: String, hintColor: Int, value: Int, max: Int, highlight: Boolean, onChange: (Int) -> Unit
    ) {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(surface, stroke = if (highlight) gold else null)
            setPadding(dp(14), dp(10), dp(10), dp(10))
        }
        val name = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(context).apply { text = label; textSize = 20f; setTextColor(Color.WHITE); setTypeface(typeface, Typeface.BOLD) })
            if (hint.isNotEmpty()) addView(TextView(context).apply { text = hint; textSize = 14f; setTextColor(hintColor) })
        }
        row.addView(name, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val valueView = TextView(context).apply {
            text = value.toString(); textSize = 30f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
            setTypeface(typeface, Typeface.BOLD)
        }
        var v = value
        fun btn(sym: String, delta: Int) = Button(context).apply {
            text = sym; textSize = 26f; setTextColor(Color.WHITE)
            background = rounded(primary, radius = 28); stateListAnimator = null
            setPadding(0, 0, 0, 0)
            setOnClickListener {
                val nv = (v + delta).coerceIn(0, max)
                if (nv != v) { v = nv; valueView.text = v.toString(); onChange(v) }
            }
        }
        row.addView(btn("−", -1), LinearLayout.LayoutParams(dp(56), dp(56)))
        row.addView(valueView, LinearLayout.LayoutParams(dp(64), ViewGroup.LayoutParams.WRAP_CONTENT))
        row.addView(btn("+", 1), LinearLayout.LayoutParams(dp(56), dp(56)))
        addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
    }

    // ---------- Neues Spiel ----------

    private fun showSetup() {
        val last = prefs.getString("lastPlayers", "")!!.split("\n").filter { it.isNotBlank() }
        var count = if (last.isNotEmpty()) last.size.coerceIn(3, 6) else 4
        var dealer = 0
        var rule = prefs.getBoolean("lastRule", true)
        val names = MutableList(6) { last.getOrNull(it) ?: "" }

        fun render() {
            page("Wizard Zähler", "Neues Spiel") {
                label("ANZAHL SPIELER", 13f)
                val countRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
                for (c in 3..6) countRow.addView(Button(context).apply {
                    text = c.toString(); textSize = 22f; isAllCaps = false
                    setTextColor(Color.WHITE); stateListAnimator = null
                    background = rounded(if (c == count) primary else surface)
                    setOnClickListener { count = c; if (dealer >= count) dealer = 0; render() }
                }, LinearLayout.LayoutParams(0, dp(60), 1f).apply { marginEnd = if (c < 6) dp(8) else 0 })
                addView(countRow)

                label("\nNAMEN", 13f)
                val fields = (0 until count).map { i ->
                    EditText(context).apply {
                        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
                        hint = "Spieler ${i + 1}"; textSize = 20f
                        setTextColor(Color.WHITE); setHintTextColor(muted)
                        background = rounded(surface)
                        setPadding(dp(14), dp(12), dp(14), dp(12))
                        setText(names[i])
                        addTextChangedListener(object : android.text.TextWatcher {
                            override fun afterTextChanged(e: android.text.Editable?) { names[i] = e.toString() }
                            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                        })
                    }.also { addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) }) }
                }
                fun nameList() = (0 until count).map { names[it].trim().ifEmpty { "Spieler ${it + 1}" } }

                card {
                    val sw = Switch(context).apply {
                        text = "Ansagen dürfen nicht aufgehen"; textSize = 18f; setTextColor(Color.WHITE)
                        isChecked = rule
                        setOnCheckedChangeListener { _, on -> rule = on }
                    }
                    addView(sw)
                    label("Summe der Ansagen ≠ Kartenanzahl – der Geber muss ausweichen", 13f)
                }

                label("\nWER GIBT IN RUNDE 1?", 13f)
                val dealerBtn = bigButton("", filled = false) {}
                fun upd() { dealerBtn.text = "🃏  ${nameList()[dealer]}   (tippen zum Wechseln)" }
                dealerBtn.setOnClickListener { dealer = (dealer + 1) % count; upd() }
                upd()

                label("${60 / count} Runden  ·  60 Karten ÷ $count Spieler", 14f, center = true)

                bigButton("Spiel starten") {
                    val pl = nameList()
                    prefs.edit().putString("lastPlayers", pl.joinToString("\n")).putBoolean("lastRule", rule).apply()
                    game = Game(pl, rule, dealer)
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
            page(
                "Runde ${g.roundNo} / ${g.totalRounds}",
                "${g.cards} ${if (g.cards == 1) "Karte" else "Karten"}  ·  Geber: ${g.players[g.dealer]}"
            ) {
                label("ANSAGEN  ·  beginnt bei ${g.players[order.first()]}", 13f)

                val others = order.dropLast(1).sumOf { bids[it] }
                val forbidden = g.cards - others
                for (p in order) {
                    val isDealer = p == g.dealer
                    val hint = when {
                        g.noEvenBids && isDealer && forbidden in 0..g.cards -> "Geber · darf nicht $forbidden ansagen"
                        isDealer -> "Geber"
                        else -> ""
                    }
                    stepper(g.players[p], hint, if (g.noEvenBids) orange else muted, bids[p], g.cards, isDealer) {
                        bids[p] = it; render()
                    }
                }
                val sum = bids.sum()
                val violates = g.noEvenBids && sum == g.cards
                val diff = sum - g.cards
                val info = when {
                    diff > 0 -> "Summe $sum  ·  $diff mehr angesagt als Stiche"
                    diff < 0 -> "Summe $sum  ·  ${-diff} weniger angesagt als Stiche"
                    else -> "Summe $sum  ·  geht genau auf"
                }
                label(info, 17f, if (violates) red else Color.WHITE, center = true)
                if (violates) label("Die Ansagen dürfen nicht aufgehen – ${g.players[g.dealer]} muss anders ansagen.", 15f, red, center = true)

                bigButton("Ansagen fertig  →  Stiche", enabled = !violates) {
                    g.currentBids = bids.copyOf()
                    tricks = IntArray(g.n)
                    save()
                    showTricks()
                }
                bigButton("Punktestand", filled = false) { showScores() }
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
            page("Runde ${g.roundNo} / ${g.totalRounds}", "Stiche eintragen  ·  ${g.cards} zu verteilen") {
                for (p in g.bidOrder()) {
                    val pts = g.points(cb[p], tricks[p])
                    val hit = cb[p] == tricks[p]
                    stepper(
                        g.players[p], "angesagt ${cb[p]}  →  ${if (pts >= 0) "+" else ""}$pts",
                        if (hit) green else red, tricks[p], g.cards, false
                    ) { tricks[p] = it; render() }
                }
                val sum = tricks.sum()
                val ok = sum == g.cards
                label(
                    if (ok) "Summe $sum  ✓" else "Summe $sum  ·  es müssen genau ${g.cards} sein",
                    17f, if (ok) green else red, center = true
                )
                bigButton("Runde abschließen", enabled = ok) {
                    g.rounds += Round(cb.copyOf(), tricks.copyOf())
                    g.currentBids = null
                    bids = IntArray(g.n); tricks = IntArray(g.n)
                    save()
                    showScores()
                }
                bigButton("Zurück zu den Ansagen", filled = false) {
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
        val title = if (g.finished) "Spiel beendet" else "Punktestand"
        val sub = if (g.rounds.isEmpty()) "noch keine Runde gespielt" else "nach Runde ${g.rounds.size} von ${g.totalRounds}"
        page(title, sub) {
            val ranking = g.players.indices.sortedByDescending { totals[it] }
            // Platz bei Gleichstand teilen
            var place = 0
            ranking.forEachIndexed { i, p ->
                if (i == 0 || totals[p] != totals[ranking[i - 1]]) place = i + 1
                val medal = when (place) { 1 -> "🥇"; 2 -> "🥈"; 3 -> "🥉"; else -> "$place." }
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = rounded(surface, stroke = if (place == 1) gold else null)
                    setPadding(dp(16), dp(if (place == 1) 16 else 10), dp(16), dp(if (place == 1) 16 else 10))
                    addView(TextView(context).apply { text = medal; textSize = if (place == 1) 32f else 24f })
                    addView(TextView(context).apply {
                        text = "  ${g.players[p]}"; textSize = if (place == 1) 24f else 20f; setTextColor(Color.WHITE)
                        setTypeface(typeface, Typeface.BOLD)
                    }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    addView(TextView(context).apply {
                        text = totals[p].toString(); textSize = if (place == 1) 30f else 24f
                        setTextColor(if (place == 1) gold else Color.WHITE); setTypeface(typeface, Typeface.BOLD)
                    })
                }
                addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
            }
            if (g.finished) label("🎉 Gewonnen hat ${g.players[ranking.first()]}!", 22f, gold, center = true)

            if (!g.finished) {
                val next = g.roundNo
                bigButton(if (g.currentBids == null) "Weiter: Runde $next  ·  Geber ${g.players[g.dealerOf(next)]}" else "Weiter: Stiche Runde $next") {
                    showCurrent()
                }
            }

            // Verlauf
            if (g.rounds.isNotEmpty()) {
                label("\nVERLAUF  ·  Stand und Ansage/Stiche", 13f)
                val table = TableLayout(context).apply {
                    isStretchAllColumns = true
                    background = rounded(surface)
                    setPadding(dp(6), dp(8), dp(6), dp(8))
                }
                fun cell(t: String, bold: Boolean = false, color: Int = Color.WHITE, size: Float = 16f) = TextView(context).apply {
                    text = t; textSize = size; setPadding(dp(6), dp(6), dp(6), dp(6))
                    if (bold) setTypeface(typeface, Typeface.BOLD)
                    setTextColor(color); gravity = Gravity.CENTER
                }
                table.addView(TableRow(context).apply {
                    addView(cell("R", true, muted))
                    g.players.forEach { addView(cell(it, true)) }
                })
                for (r in g.rounds.size downTo 1) {
                    val rd = g.rounds[r - 1]
                    val t = g.totalsAfter(r)
                    table.addView(TableRow(context).apply {
                        addView(cell(r.toString(), color = muted))
                        for (p in 0 until g.n) {
                            val hit = rd.bids[p] == rd.tricks[p]
                            addView(cell("${t[p]}\n${rd.bids[p]}/${rd.tricks[p]}", color = if (hit) green else red))
                        }
                    })
                }
                val wrap = if (g.n <= 4) table else HorizontalScrollView(context).apply { addView(table) }
                addView(wrap, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4) })
            }

            if (g.rounds.isNotEmpty()) bigButton("Letzte Runde korrigieren", filled = false) { undoLast() }
            bigButton("Neues Spiel", filled = false) { confirmNewGame() }
        }
    }

    private fun LinearLayout.menuButtons() {
        addView(View(context), LinearLayout.LayoutParams(1, dp(8)))
        if (game?.rounds?.isNotEmpty() == true) bigButton("Letzte Runde korrigieren", filled = false) { undoLast() }
        bigButton("Neues Spiel", filled = false) { confirmNewGame() }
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
