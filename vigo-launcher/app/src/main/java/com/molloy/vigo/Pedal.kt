package com.molloy.vigo

/**
 * Gaspedal in Prozent des wirklichen Wegs. Der Sensor meldet beim Vigo losgelassen 16 % und ganz durchgetreten 71 %
 * (am 01.01.2027 am Auto abgelesen).
 */
object Pedal {
    private const val REST = 16f
    /** Knapp unter den angezeigten 71 %, damit der Anschlag sicher 100 % ergibt. */
    private const val FULL = 70.5f
    fun pct(raw: Float) = ((raw - REST) / (FULL - REST) * 100f).coerceIn(0f, 100f)
}
