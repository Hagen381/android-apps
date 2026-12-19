package com.molloy.vigo

import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothProfile
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Startbildschirm „Uhr und Musik“ (Entwurf C2). */
class MainActivity : Activity() {
    private val h = Handler(Looper.getMainLooper())
    private lateinit var clock: TextView
    private lateinit var date: TextView
    private lateinit var btText: TextView
    private lateinit var card: MusicCard
    private val tick = object : Runnable {
        override fun run() { refreshClock(); card.refreshProgress(); h.postDelayed(this, 1000) }
    }
    private val onMedia: () -> Unit = { card.refresh() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.background = GrillBg(this)
        ReverseService.start(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GrillBg(this@MainActivity)
            setPadding(dp(26), dp(18), dp(26), dp(26))
        }

        // Kopfzeile: links Apps, rechts Bluetooth
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val apps = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(6), dp(14), dp(6))
            background = pressable(0x00000000, 12)
            isClickable = true
            setOnClickListener { startActivity(Intent(this@MainActivity, AppsActivity::class.java)) }
            addView(icon(R.drawable.ic_apps, Col.DIM, 26))
            addView(label("Apps", 22f, Col.DIM).apply { setPadding(dp(10), 0, 0, 0) })
        }
        top.addView(apps)
        top.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        top.addView(icon(R.drawable.ic_bt, Col.DIM, 24))
        btText = label("", 22f, Col.DIM).apply { setPadding(dp(6), 0, 0, 0) }
        top.addView(btText)
        root.addView(top, LinearLayout.LayoutParams(-1, dp(44)))

        // Mitte: Uhr, Datum, Musikkarte
        val center = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        clock = label("", 150f, Col.WHITE, light = true).apply {
            gravity = Gravity.CENTER
            isLongClickable = true
            setOnLongClickListener { launchPackage(PKG_SETTINGS); true }
        }
        date = label("", 28f, Col.DIM).apply {
            gravity = Gravity.CENTER
            isLongClickable = true
            setOnLongClickListener {
                startActivity(Intent(this@MainActivity, SetupActivity::class.java)); true
            }
        }
        center.addView(clock)
        center.addView(date, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(8) })
        card = MusicCard(this)
        center.addView(card, LinearLayout.LayoutParams(dp(980), dp(186)).apply { topMargin = dp(28) })
        root.addView(center, LinearLayout.LayoutParams(-1, 0, 1f))

        // Unten: drei Kacheln
        val bottom = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun addTile(v: View, last: Boolean) =
            bottom.addView(v, LinearLayout.LayoutParams(0, -1, 1f).apply { if (!last) rightMargin = dp(20) })
        addTile(tile(R.drawable.ic_nav, "Navigation", Col.TILE, Col.ACCENT) { launchPackage(PKG_MAPS) }, false)
        addTile(tile(R.drawable.ic_music, "Musik", Col.TILE, Col.ACCENT) {
            startActivity(Intent(this, PlayerActivity::class.java))
        }, false)
        addTile(tile(R.drawable.ic_phone, "Telefon", Col.TILE, Col.ACCENT) { launchPackage(PKG_PHONE) }, false)
        addTile(tile(R.drawable.ic_light, "Underglow", Col.TILE, Col.ACCENT) {
            startActivity(Intent(this, LightActivity::class.java))
        }, true)
        root.addView(bottom, LinearLayout.LayoutParams(-1, dp(120)))

        setContentView(FrameLayout(this).apply { addView(root, -1, -1) })
    }

    override fun onResume() {
        super.onResume()
        MediaHub.listen(onMedia)
        card.refresh(); refreshBt()
        h.post(tick)
        preloadMaps()
    }

    /**
     * Maps vorladen: einmal kurz nach dem Hochfahren Maps öffnen (lädt Karte, holt GPS-Fix)
     * und nach 8 s wieder zum Startbildschirm. Beim späteren Antippen ist Maps dann sofort da.
     */
    private fun preloadMaps() {
        if (preloadDone) return
        preloadDone = true
        val sp = getSharedPreferences("start", MODE_PRIVATE)
        if (!sp.getBoolean("preloadMaps", true)) return
        if (android.os.SystemClock.elapsedRealtime() > 5 * 60_000L) return   // nur direkt nach dem Hochfahren
        h.postDelayed({
            if (ReverseService.reverseActive) return@postDelayed
            launchPackage(PKG_MAPS)
            h.postDelayed({
                if (!ReverseService.reverseActive) startActivity(Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_NO_ANIMATION))
            }, 8000)
        }, 3000)
    }

    companion object { @Volatile var preloadDone = false }

    override fun onPause() {
        super.onPause()
        MediaHub.unlisten(onMedia)
        h.removeCallbacks(tick)
    }

    @Deprecated("Startbildschirm: Zurück bleibt hier")
    override fun onBackPressed() { /* Startbildschirm – nichts tun */ }

    private fun refreshClock() {
        val now = Date()
        clock.text = SimpleDateFormat("HH:mm", Locale.GERMANY).format(now)
        date.text = SimpleDateFormat("EEEE, d. MMMM", Locale.GERMANY).format(now)
    }

    private fun refreshBt() {
        btText.text = try {
            val a = BluetoothAdapter.getDefaultAdapter()
            when {
                a == null || !a.isEnabled -> "Bluetooth aus"
                // 16 = HFP-Client, 11 = A2DP-Sink (Autoradio-Seite)
                a.getProfileConnectionState(16) == BluetoothProfile.STATE_CONNECTED ||
                    a.getProfileConnectionState(11) == BluetoothProfile.STATE_CONNECTED ||
                    MediaHub.track.title.isNotBlank() -> "Handy verbunden"
                else -> "Bluetooth"
            }
        } catch (_: Exception) { "Bluetooth" }
    }
}

/** Musikkarte: Cover, Titel, Interpret, Fortschritt, Tasten. Tippen öffnet den Player. */
class MusicCard(private val a: Activity) : LinearLayout(a) {
    private val cover = ImageView(a)
    private val title = a.label("", 34f, Col.WHITE)
    private val sub = a.label("", 26f, Col.DIM)
    private val bar = ProgressLine(a, 8)
    private val playBtn: ImageView

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = a.pressable(Col.CARD, 22)
        setPadding(a.dp(18), a.dp(18), a.dp(26), a.dp(18))
        isClickable = true
        setOnClickListener { a.startActivity(Intent(a, PlayerActivity::class.java)) }

        cover.scaleType = ImageView.ScaleType.CENTER_CROP
        cover.background = a.rounded(Col.COVER, 14)
        cover.roundClip(a.dpf(14f))
        addView(cover, LayoutParams(a.dp(150), a.dp(150)))

        val col = LinearLayout(a).apply { orientation = VERTICAL }
        col.addView(title)
        col.addView(sub, LayoutParams(-1, -2).apply { topMargin = a.dp(8) })
        col.addView(bar, LayoutParams(-1, -2).apply { topMargin = a.dp(18) })
        addView(col, LayoutParams(0, -2, 1f).apply { leftMargin = a.dp(28); rightMargin = a.dp(20) })

        addView(a.controlButton(R.drawable.ic_prev, 84, 54, null) { MediaHub.prev(a) })
        playBtn = a.controlButton(R.drawable.ic_pause, 84, 54, null) { MediaHub.playPause(a) }
        addView(playBtn)
        addView(a.controlButton(R.drawable.ic_next, 84, 54, null) { MediaHub.next(a) })
    }

    fun refresh() {
        val t = MediaHub.track
        if (t.title.isBlank()) {
            title.text = "Keine Musik"
            sub.text = if (MediaHub.listenerConnected) "Handy per Bluetooth verbinden"
                       else "Musikzugriff in „Vigo Einrichtung“ erlauben"
        } else {
            title.text = t.title
            sub.text = listOf(t.artist, t.album).filter { it.isNotBlank() }.joinToString(" · ")
        }
        val art = MediaHub.art
        if (art != null) {
            cover.setImageBitmap(art); cover.clearColorFilter(); cover.setPadding(0, 0, 0, 0)
            cover.scaleType = ImageView.ScaleType.CENTER_CROP
        } else {
            cover.setImageResource(R.drawable.ic_disc); cover.setColorFilter(Col.COVER_ICON)
            val p = a.dp(40); cover.setPadding(p, p, p, p)
            cover.scaleType = ImageView.ScaleType.FIT_CENTER
        }
        playBtn.setImageResource(if (MediaHub.playing) R.drawable.ic_pause else R.drawable.ic_play)
        refreshProgress()
    }

    fun refreshProgress() {
        val d = MediaHub.track.duration
        bar.fraction = if (d > 0) MediaHub.currentPosition().toFloat() / d else 0f
    }
}
