package com.molloy.vigo

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView

/** Einfache Liste aller Apps, damit alles erreichbar bleibt (Play Store, Einstellungen …). */
class AppsActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pm = packageManager
        val apps = pm.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .filter { it.activityInfo.packageName != packageName || it.activityInfo.name.endsWith("SetupActivity") }
            .sortedBy { it.loadLabel(pm).toString().lowercase() }

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(26), dp(20), dp(26), dp(26))
            setBackgroundColor(Col.BG)
        }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(6), dp(14), dp(16))
            background = pressable(0x00000000, 12); isClickable = true
            setOnClickListener { finish() }
            addView(icon(R.drawable.ic_home, Col.DIM, 30))
            addView(label("Zurück zum Start", 26f, Col.DIM).apply { setPadding(dp(12), 0, 0, 0) }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(PhoneBadge(this@AppsActivity))
        }
        col.addView(head)

        val perRow = 5
        var row: LinearLayout? = null
        apps.forEachIndexed { i, ri ->
            if (i % perRow == 0) {
                row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                col.addView(row, LinearLayout.LayoutParams(-1, dp(150)).apply { topMargin = dp(14) })
            }
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                background = pressable(Col.TILE, 18); isClickable = true
                setOnClickListener {
                    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                        .setClassName(ri.activityInfo.packageName, ri.activityInfo.name)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    try { startActivity(intent) } catch (_: Exception) { }
                }
                addView(ImageView(this@AppsActivity).apply { setImageDrawable(ri.loadIcon(pm)) },
                    LinearLayout.LayoutParams(dp(64), dp(64)))
                addView(label(ri.loadLabel(pm).toString(), 18f, Col.TEXT).apply {
                    gravity = Gravity.CENTER; setPadding(dp(6), dp(10), dp(6), 0)
                })
            }
            row!!.addView(cell, LinearLayout.LayoutParams(0, -1, 1f).apply {
                if (i % perRow != perRow - 1) rightMargin = dp(14)
            })
        }
        // letzte Zeile auffüllen, damit die Kacheln gleich breit bleiben
        val rest = (perRow - apps.size % perRow) % perRow
        repeat(rest) { k ->
            row?.addView(android.view.View(this), LinearLayout.LayoutParams(0, -1, 1f).apply {
                if (k != rest - 1) rightMargin = dp(14)
            })
        }
        setContentView(ScrollView(this).apply { setBackgroundColor(Col.BG); addView(col) })
    }
}
