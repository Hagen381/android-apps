package com.molloy.navi

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.Locale
import kotlin.concurrent.thread

/** Schnellziele „Gym“ und „Zu Hause“ festlegen: aus Maps teilen, Adresse eintippen oder aktuelle Position nehmen. */
class ZielActivity : Activity() {
    private lateinit var saved: TextView
    private lateinit var state: TextView
    private lateinit var edit: EditText
    /** Genaue Position zum Text im Feld; wird beim Ändern des Textes verworfen. */
    private var coord: String? = null
    private var own = false

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        val d = resources.displayMetrics.density
        fun px(v: Int) = (v * d).toInt()
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(px(20), px(24), px(20), px(20)) }
        fun text(t: String, sp: Float, c: Int) = TextView(this).apply { text = t; textSize = sp; setTextColor(c); setPadding(0, px(6), 0, px(6)) }.also { col.addView(it) }
        fun btn(t: String, f: () -> Unit) = col.addView(Button(this).apply { text = t; setOnClickListener { f() } }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(6) })
        text("Ziele fürs Auto", 26f, Color.WHITE)
        saved = text("", 16f, 0xFFFFD7D0.toInt())
        text("Nur nötig, wenn ein anderes Ziel als das in Maps gespeicherte gelten soll: In Google Maps einen Ort öffnen, auf „Teilen“ tippen und „Ziel fürs Auto“ wählen. Oder hier Adresse bzw. Maps-Link eintragen.", 14f, 0xFFBBBBBB.toInt())
        edit = EditText(this).apply { hint = "Name, Adresse oder Maps-Link"; setTextColor(Color.WHITE); setHintTextColor(0xFF888888.toInt()); maxLines = 4 }
        edit.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) { if (!own) { coord = null; state.text = "" } }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        col.addView(edit)
        state = text("", 15f, 0xFF7CE08A.toInt())
        btn("Aktuelle Position einsetzen") { here() }
        Ziele.NAMEN.forEachIndexed { i, n -> btn("Als „$n“ speichern") { save(i + 1) } }
        btn("In Maps prüfen") { withZiel { z, _ -> try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(z, ","))).setPackage("com.google.android.apps.maps")) } catch (_: Exception) { state.text = "Google Maps nicht gefunden" } } }
        btn("Fertig") { finish() }
        setContentView(ScrollView(this).apply {
            setBackgroundColor(0xFF140505.toInt()); addView(col)
            setOnApplyWindowInsetsListener { v, ins -> v.setPadding(0, ins.systemWindowInsetTop, 0, ins.systemWindowInsetBottom); ins }
        })
        showSaved()
        if (b == null && intent?.action == Intent.ACTION_SEND) intent.getStringExtra(Intent.EXTRA_TEXT)?.take(2000)?.let { shared(it) }
    }

    private fun showSaved() {
        saved.text = Ziele.NAMEN.mapIndexed { i, n -> "$n: " + Ziele.text(this, i + 1).ifEmpty { "automatisch aus Google Maps" } }.joinToString("\n")
    }

    private fun put(t: String, c: String?) { own = true; edit.setText(t); own = false; coord = c; state.text = if (c != null) "✓ Genaue Position erkannt" else "" }

    private fun shared(t: String) {
        val name = MapsText.name(t); val link = MapsText.link(t)
        put(name.ifEmpty { link ?: "" }, null)
        if (link != null) lookup(link, name) { }
    }

    /** Maps-Link auswerten; [then] nur, wenn ein brauchbares Ziel im Feld steht. */
    private fun lookup(link: String, name: String, then: () -> Unit) {
        state.text = "Link wird ausgewertet …"
        thread {
            val (c, n) = try { Ziele.resolve(link) } catch (_: Exception) { null to null }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                val t = name.ifEmpty { n ?: c ?: "" }
                if (t.isEmpty()) state.text = "Im Link steckt keine Position. Bitte Name oder Adresse eintragen."
                else { put(t, c); if (c == null) state.text = "Keine genaue Position im Link – Maps sucht nach dem Namen. Bitte prüfen."; then() }
            }
        }
    }

    private fun withZiel(f: (String, String) -> Unit) {
        val t = edit.text.toString().trim()
        if (t.isEmpty()) { state.text = "Bitte zuerst ein Ziel eintragen."; return }
        val link = MapsText.link(t)
        if (link != null) lookup(link, MapsText.name(t)) { f(coord ?: edit.text.toString().trim(), edit.text.toString().trim()) }
        else f(coord ?: t.replace(Regex("""\s+"""), " "), t.replace(Regex("""\s+"""), " "))
    }

    private fun save(nr: Int) = withZiel { z, t ->
        Ziele.save(this, nr, z, t); showSaved()
        Toast.makeText(this, "„${Ziele.NAMEN[nr - 1]}“ gespeichert", Toast.LENGTH_SHORT).show()
    }

    @Suppress("MissingPermission", "DEPRECATION")
    private fun here() {
        if (checkSelfPermission("android.permission.ACCESS_FINE_LOCATION") != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf("android.permission.ACCESS_FINE_LOCATION", "android.permission.ACCESS_COARSE_LOCATION"), 3); state.text = "Standort erlauben, dann noch einmal tippen."; return
        }
        val lm = getSystemService(LOCATION_SERVICE) as LocationManager
        if (!lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) { state.text = "Standort ist am Handy ausgeschaltet."; return }
        state.text = "Position wird bestimmt …"
        val done: (Location?) -> Unit = { l ->
            if (!isDestroyed) {
                if (l == null) state.text = "Keine Position gefunden. Draußen noch einmal versuchen."
                else { put("Hier gespeicherte Position", String.format(Locale.US, "%.6f,%.6f", l.latitude, l.longitude)); state.text = "✓ Position erkannt, auf etwa ${l.accuracy.toInt()} m genau" }
            }
        }
        if (Build.VERSION.SDK_INT >= 30) lm.getCurrentLocation(LocationManager.GPS_PROVIDER, null, mainExecutor) { done(it) }
        else lm.requestSingleUpdate(LocationManager.GPS_PROVIDER, object : android.location.LocationListener {
            override fun onLocationChanged(l: Location) = done(l)
            @Deprecated("alt") override fun onStatusChanged(p: String?, s: Int, e: Bundle?) {}
            override fun onProviderEnabled(p: String) {}
            override fun onProviderDisabled(p: String) {}
        }, mainLooper)
    }
}
