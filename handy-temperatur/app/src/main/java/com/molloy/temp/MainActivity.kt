package com.molloy.temp

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat

/**
 * Kleine Oberfläche: Anzeige starten/stoppen und erklären, wo sie erscheint.
 */
class MainActivity : Activity() {

    private val prefs by lazy { getSharedPreferences("temp", MODE_PRIVATE) }
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (20 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        root.addView(TextView(this).apply {
            text = "Handy-Temperatur"
            textSize = 24f
        })
        status = TextView(this).apply { textSize = 15f; setPadding(0, pad / 2, 0, pad / 2) }
        root.addView(status)

        fun button(t: String, onClick: () -> Unit) = Button(this).apply {
            text = t
            setOnClickListener { onClick() }
            root.addView(this, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        button("Anzeige einschalten") {
            if (ensureNotificationPermission()) startDisplay()
        }
        button("Anzeige ausschalten") { stopDisplay() }

        root.addView(TextView(this).apply {
            textSize = 13f
            setPadding(0, pad, 0, 0)
            text = """
                Die Temperatur erscheint als kleines Symbol in der Statusleiste, links neben der Uhrzeit (im Bereich der App-Symbole). Den System-Bereich rechts – neben Akku und Stumm – kann keine App beschreiben, das erlaubt Android nur dem Handy selbst.

                Angezeigt wird die Akkutemperatur, der Wert, den das Handy dauerhaft misst. Sie aktualisiert sich automatisch, wenn sich die Temperatur ändert, und braucht dabei kaum Akku (sie misst nicht selbst, sondern nutzt die Meldungen des Systems).

                Falls das Symbol nach einiger Zeit verschwindet: Einstellungen › Apps › Handy-Temperatur › Akku › „Nicht eingeschränkt“.
            """.trimIndent()
        })
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        status.text = if (TempService.running || prefs.getBoolean("on", false))
            "Status: Anzeige ist eingeschaltet."
        else
            "Status: Anzeige ist aus."
    }

    private fun ensureNotificationPermission(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
            return false
        }
        return true
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) startDisplay()
    }

    private fun startDisplay() {
        prefs.edit().putBoolean("on", true).apply()
        ContextCompat.startForegroundService(this, Intent(this, TempService::class.java))
        refresh()
        status.append("\n\nDie Temperatur steht jetzt oben in der Leiste.")
    }

    private fun stopDisplay() {
        prefs.edit().putBoolean("on", false).apply()
        stopService(Intent(this, TempService::class.java))
        refresh()
    }
}
