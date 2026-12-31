package com.molloy.vigo

import android.app.Activity
import android.app.AppOpsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/** Einrichtung: Rechte, Hilfslinien, Einmessen, Status der Rückwärtsgang-Erkennung. */
class SetupActivity : Activity() {
    private val h = Handler(Looper.getMainLooper())
    private lateinit var cfg: GuideCfg
    private lateinit var rights: TextView
    private lateinit var live: TextView
    private val tick = object : Runnable {
        override fun run() { live.text = ReverseService.status; h.postDelayed(this, 500) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        cfg = GuideCfg(this)
        ReverseService.start(this)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(40), dp(30), dp(40), dp(40))
            setBackgroundColor(Col.BG)
        }
        fun head(s: String) = col.addView(label(s, 30f, Col.WHITE).apply { setPadding(0, dp(26), 0, dp(10)) })
        fun info(s: String) = col.addView(label(s, 20f, Col.DIM).apply { setSingleLine(false) })
        fun btn(s: String, f: () -> Unit) = col.addView(Button(this).apply {
            text = s; textSize = 22f; isAllCaps = false; setOnClickListener { f() }
        }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(8) })

        col.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(label("Vigo Einrichtung", 38f, Col.WHITE), LinearLayout.LayoutParams(0, -2, 1f))
            addView(PhoneBadge(this@SetupActivity))
        })

        head("1 · Rechte")
        rights = label("", 22f, Col.TEXT).apply { setSingleLine(false) }
        col.addView(rights)
        btn("Über anderen Apps anzeigen erlauben") {
            open(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }
        btn("Musikzugriff (Benachrichtigungszugriff) erlauben") {
            open(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"))
        }
        btn("Nutzungszugriff erlauben (Rückwärtsgang erkennen)") {
            open(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        }
        btn("Als Startbildschirm wählen") { open(Intent(Settings.ACTION_HOME_SETTINGS)) }

        col.addView(CheckBox(this).apply {
            val sp = getSharedPreferences("start", MODE_PRIVATE)
            text = "Maps nach dem Hochfahren vorladen (kurz sichtbar, dann zurück zum Start)"; textSize = 22f; setTextColor(Col.TEXT)
            isChecked = sp.getBoolean("preloadMaps", true)
            setOnCheckedChangeListener { _, b -> sp.edit().putBoolean("preloadMaps", b).apply() }
        })
        head("2 · Rückfahr-Hilfslinien")
        col.addView(CheckBox(this).apply {
            text = "Hilfslinien bei Rückwärtsgang anzeigen"; textSize = 22f; setTextColor(Col.TEXT)
            isChecked = cfg.enabled
            setOnCheckedChangeListener { _, b -> cfg.enabled = b }
        })
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        row.addView(label("Fahrzeugbreite hinten (cm): ", 22f, Col.TEXT))
        val width = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER; textSize = 22f; setTextColor(Col.WHITE)
            setText(cfg.widthCm.toString()); setEms(4)
        }
        row.addView(width)
        row.addView(Button(this).apply {
            text = "Speichern"; textSize = 20f; isAllCaps = false
            setOnClickListener {
                val v = width.text.toString().toIntOrNull()
                if (v == null || v < 120 || v > 260) toast("Bitte Breite in cm eingeben, z. B. 167")
                else { cfg.widthCm = v; toast("Breite gespeichert: $v cm") }
            }
        })
        col.addView(row)
        info(if (cfg.calibrated) "Eingemessen: ja" else "Eingemessen: noch nicht (Standardlinien)")
        btn("Beim nächsten Rückwärtsgang einmessen") {
            cfg.calibrateNext = true
            toast("Jetzt Rückwärtsgang einlegen und die 4 Markierungen antippen")
        }
        btn("Linien 10 Sekunden testweise zeigen") { ReverseService.test(this) }
        btn("Einmessung löschen") { cfg.reset(); toast("Einmessung gelöscht") }

        head("3 · Erkennung (live)")
        live = label("", 20f, Col.ACCENT).apply { setSingleLine(false) }
        col.addView(live)
        info("Bei eingelegtem Rückwärtsgang muss hier „Rückwärts=ja“ stehen.")

        head("4 · OBD-Adapter")
        btn("Verbindung, Volltest und Messreihe") { open(Intent(this, ObdActivity::class.java)) }

        setContentView(ScrollView(this).apply { setBackgroundColor(Col.BG); addView(col) })
    }

    override fun onResume() {
        super.onResume(); refreshRights(); h.post(tick)
    }

    override fun onPause() { super.onPause(); h.removeCallbacks(tick) }

    private fun refreshRights() {
        fun yn(b: Boolean) = if (b) "✓" else "✗"
        val overlay = Settings.canDrawOverlays(this)
        val listeners = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: ""
        val notif = listeners.contains(ComponentName(this, MediaListener::class.java).flattenToString())
        val ops = getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        @Suppress("DEPRECATION")
        val usage = ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), packageName) ==
            AppOpsManager.MODE_ALLOWED
        val home = packageManager.resolveActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)?.activityInfo?.packageName == packageName
        rights.text = "${yn(overlay)} Über anderen Apps anzeigen\n${yn(notif)} Musikzugriff\n" +
            "${yn(usage)} Nutzungszugriff\n${yn(home)} Startbildschirm"
    }

    private fun open(i: Intent) {
        try { startActivity(i) } catch (e: Exception) { toast("Nicht verfügbar – per ADB einrichten") }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
}
