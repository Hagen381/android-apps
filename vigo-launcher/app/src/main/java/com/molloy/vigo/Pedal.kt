package com.molloy.vigo

/**
 * Gaspedal in Prozent des wirklichen Wegs. Der Sensor meldet beim Vigo losgelassen 16 % und ganz durchgetreten 67 bis 69 %
 * (am 01.01.2027 am Auto abgelesen).
 */
object Pedal {
    private const val REST = 16f
    /** Knapp unter dem kleinsten abgelesenen Anschlag, damit Durchtreten sicher 100 % ergibt. */
    private const val FULL = 66f
    fun pct(raw: Float) = ((raw - REST) / (FULL - REST) * 100f).coerceIn(0f, 100f)
}
