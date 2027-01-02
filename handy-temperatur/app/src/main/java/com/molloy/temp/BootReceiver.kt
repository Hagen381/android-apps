package com.molloy.temp

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat

/** Startet die Anzeige nach einem Neustart wieder, falls sie eingeschaltet war. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        if (context.getSharedPreferences("temp", Context.MODE_PRIVATE).getBoolean("on", false)) {
            ContextCompat.startForegroundService(context, Intent(context, TempService::class.java))
        }
    }
}
