package com.molloy.vigo

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Startet die Rückwärtsgang-Erkennung nach dem Hochfahren bzw. nach einem Update. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        ReverseService.start(context)
    }
}
