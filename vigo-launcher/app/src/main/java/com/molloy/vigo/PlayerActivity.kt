package com.molloy.vigo

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** Eigener BT-Player im Stil „Sport Digital“: großes Cover links, Titel und Tasten rechts. */
class PlayerActivity : Activity() {
    private val h = Handler(Looper.getMainLooper())
    private lateinit var cover: ImageView
    private lateinit var tvTitle: TextView
    private lateinit var artist: TextView
    private lateinit var album: TextView
    private lateinit var bar: ProgressLine
    private lateinit var tPos: TextView
    private lateinit var tDur: TextView
    private lateinit var play: ImageView
    private val onMedia: () -> Unit = { refresh() }
    private lateinit var audioPill: Pill
    private val onAudio: () -> Unit = { val (i, t, a) = AudioSwitch.look(); audioPill.set(i, t, a) }
    private val tick = object : Runnable {
        override fun run() { refreshProgress(); h.postDelayed(this, 1000) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.background = GrillBg(this, 0.5f, true)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GrillBg(this@PlayerActivity, 0.5f, true)
            setPadding(dp(26), dp(18), dp(40), dp(26))
        }
        val src = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(icon(R.drawable.ic_bt, Sport.RED, 22))
            addView(sportLabel("Bluetooth", 20f, Sport.PALE, exo(true)).apply { setPadding(dp(6), 0, 0, 0) })
        }
        // Rechts oben: Quelle und Schalter Auto / Kopfhörer
        audioPill = Pill(this, R.drawable.ic_car, "Auto") { audioPill.set(R.drawable.ic_car, "…", false); AudioSwitch.toggle(this) }
        val right = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(src)
            addView(audioPill, LinearLayout.LayoutParams(-2, dp(44)).apply { leftMargin = dp(18) })
        }
        root.addView(sportHeader("MUSIK", right), LinearLayout.LayoutParams(-1, dp(48)))

        val body = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }

        // Cover mit Neon-Rahmen
        val frame = FrameLayout(this).apply {
            background = ChamferBg(this@PlayerActivity, 26f, false)
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }
        cover = ImageView(this).apply { setBackgroundColor(Col.COVER) }
        frame.addView(cover, FrameLayout.LayoutParams(-1, -1))
        body.addView(frame, LinearLayout.LayoutParams(dp(500), dp(500)))

        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        tvTitle = sportLabel("", 44f, Col.WHITE, exo(true)).apply { maxLines = 2; setSingleLine(false) }
        artist = sportLabel("", 30f, Sport.RED_TEXT, exo())
        album = sportLabel("", 24f, Sport.OFF, exo())
        col.addView(tvTitle)
        col.addView(artist, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
        col.addView(album, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })

        bar = ProgressLine(this, 8).apply { trackColor = tc(0x33FF3A24); fillColor = Sport.RED }
        col.addView(bar, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(40) })
        val times = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        tPos = sportLabel("0:00", 20f, Sport.PALE, orbitron())
        tDur = sportLabel("", 20f, Sport.PALE, orbitron())
        times.addView(tPos); times.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f)); times.addView(tDur)
        col.addView(times, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })

        val ctl = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        fun ctlBtn(res: Int, size: Int, iconSize: Int, f: () -> Unit) = controlButton(res, size, iconSize, null) { f() }.apply {
            background = withRipple(ChamferBg(this@PlayerActivity, 18f, false))
            setColorFilter(Col.WHITE)
        }
        ctl.addView(ctlBtn(R.drawable.ic_prev, 116, 54) { MediaHub.prev(this) })
        play = ctlBtn(R.drawable.ic_pause, 136, 66) { MediaHub.playPause(this) }
        ctl.addView(play, LinearLayout.LayoutParams(dp(136), dp(136)).apply { leftMargin = dp(36); rightMargin = dp(36) })
        ctl.addView(ctlBtn(R.drawable.ic_next, 116, 54) { MediaHub.next(this) })
        col.addView(ctl, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(30) })

        body.addView(col, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(50) })
        root.addView(body, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(14) })
        setContentView(root)
    }

    override fun onResume() {
        super.onResume(); MediaHub.listen(this, onMedia); refresh(); h.post(tick)
        AudioSwitch.listeners += onAudio; onAudio(); AudioSwitch.refresh(this)
    }

    override fun onPause() {
        super.onPause(); MediaHub.unlisten(this, onMedia); h.removeCallbacks(tick); AudioSwitch.listeners -= onAudio
    }

    private fun refresh() {
        val t = MediaHub.track
        if (t.title.isBlank()) {
            tvTitle.text = "Keine Musik"
            artist.text = if (MediaHub.listenerConnected) "Spiel auf dem Handy etwas ab"
                          else "Musikzugriff in „Vigo Einrichtung“ erlauben"
            album.text = ""
        } else {
            tvTitle.text = t.title; artist.text = t.artist
            album.text = if (MediaHub.fromPhone) listOf(t.album, "am Handy · ${MediaHub.phoneApp}").filter { it.isNotBlank() }.joinToString("  ·  ") else t.album
        }
        val art = MediaHub.art
        if (art != null) {
            cover.setImageBitmap(art); cover.clearColorFilter(); cover.setPadding(0, 0, 0, 0)
            cover.scaleType = ImageView.ScaleType.CENTER_CROP
        } else {
            cover.setImageResource(R.drawable.ic_disc); cover.setColorFilter(Sport.RED)
            val p = dp(140); cover.setPadding(p, p, p, p)
            cover.scaleType = ImageView.ScaleType.FIT_CENTER
        }
        play.setImageResource(if (MediaHub.playing) R.drawable.ic_pause else R.drawable.ic_play)
        refreshProgress()
    }

    private fun refreshProgress() {
        val d = MediaHub.track.duration
        val p = MediaHub.currentPosition().coerceAtMost(if (d > 0) d else Long.MAX_VALUE)
        bar.fraction = if (d > 0) p.toFloat() / d else 0f
        tPos.text = if (d > 0) fmtTime(p) else ""
        tDur.text = if (d > 0) fmtTime(d) else ""
    }
}
