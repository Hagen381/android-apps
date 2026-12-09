package com.molloy.wizard

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/** Eine gespielte Runde: Ansagen und tatsächliche Stiche je Spieler. */
data class Round(val bids: IntArray, val tricks: IntArray)

/**
 * Spielstand Wizard.
 * Wertung: Ansage getroffen = 20 + 10 je Stich, sonst −10 je Stich Abweichung.
 * Runde n: n Karten pro Spieler. Rundenzahl = 60 / Spieleranzahl.
 */
class Game(
    val players: List<String>,
    /** Regel: Die Summe der Ansagen darf nicht der Kartenanzahl entsprechen (Geber muss ausweichen). */
    val noEvenBids: Boolean,
    val firstDealer: Int,
    val rounds: MutableList<Round> = mutableListOf(),
    /** Ansagen der laufenden Runde (null = noch in der Ansage-Phase nicht bestätigt). */
    var currentBids: IntArray? = null,
) {
    val n get() = players.size
    val totalRounds get() = 60 / n
    val roundNo get() = rounds.size + 1
    val cards get() = roundNo
    val finished get() = rounds.size >= totalRounds

    fun dealerOf(round: Int) = (firstDealer + round - 1) % n
    val dealer get() = dealerOf(roundNo)

    /** Ansage-Reihenfolge: links vom Geber beginnend, Geber zuletzt. */
    fun bidOrder(): List<Int> = (1..n).map { (dealer + it) % n }

    fun points(bid: Int, tricks: Int) = if (bid == tricks) 20 + 10 * tricks else -10 * abs(bid - tricks)

    /** Punktestand nach Runde r (1-basiert) je Spieler. */
    fun totalsAfter(r: Int): IntArray {
        val t = IntArray(n)
        for (i in 0 until minOf(r, rounds.size)) {
            val rd = rounds[i]
            for (p in 0 until n) t[p] += points(rd.bids[p], rd.tricks[p])
        }
        return t
    }

    fun totals() = totalsAfter(rounds.size)

    fun toJson(): String = JSONObject()
        .put("players", JSONArray(players))
        .put("noEvenBids", noEvenBids)
        .put("firstDealer", firstDealer)
        .put("rounds", JSONArray(rounds.map {
            JSONObject().put("b", JSONArray(it.bids.toList())).put("t", JSONArray(it.tricks.toList()))
        }))
        .put("currentBids", currentBids?.let { JSONArray(it.toList()) } ?: JSONObject.NULL)
        .toString()

    companion object {
        private fun ints(a: JSONArray) = IntArray(a.length()) { a.getInt(it) }

        fun fromJson(s: String): Game {
            val o = JSONObject(s)
            val pl = o.getJSONArray("players").let { a -> List(a.length()) { a.getString(it) } }
            val rs = o.getJSONArray("rounds").let { a ->
                MutableList(a.length()) { val r = a.getJSONObject(it); Round(ints(r.getJSONArray("b")), ints(r.getJSONArray("t"))) }
            }
            val cb = if (o.isNull("currentBids")) null else ints(o.getJSONArray("currentBids"))
            return Game(pl, o.getBoolean("noEvenBids"), o.getInt("firstDealer"), rs, cb)
        }
    }
}
