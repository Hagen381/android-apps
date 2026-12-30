package com.molloy.navi

/**
 * Geht das Radio aus, hält es die Wiedergabe an und trennt Bluetooth erst rund 8 bis 14 s später.
 * Eine Pause von Hand kurz vor dem Aussteigen sieht genauso aus. Unterschied: Dabei wurde das Handy berührt
 * oder am Radio auf Pause getippt.
 */
object Pause {
    /** So lange vor dem Trennen darf die Wiedergabe schon stehen, damit sie weiterläuft. */
    fun window(byHand: Boolean) = if (byHand) 8_000L else 25_000L

    /** Letzte Berührung laut „dumpsys power“ (Zeit seit Start ohne Schlaf, ms); null = steht nicht drin. */
    fun lastTouch(dump: String): Long? =
        Regex("[lL]astUserActivityTime(?:\\([^)]*\\))?=\\s*(\\d+)").findAll(dump).mapNotNull { it.groupValues[1].toLongOrNull() }.maxOrNull()

    /** [lastPlay] = zuletzt spielend gesehen. Alle Zeiten in derselben Uhr; 1,5 s Spielraum für den Abfragetakt. */
    fun byHand(lastPlay: Long, touch: Long?, radioTap: Long) =
        (touch != null && touch >= lastPlay - 1500) || (radioTap > 0 && radioTap >= lastPlay - 1500)
}
