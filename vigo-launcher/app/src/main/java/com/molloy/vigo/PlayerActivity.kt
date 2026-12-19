package com.molloy.vigo

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** Eigener BT-Player im Vollbild: großes Cover links, Titel und Tasten rechts. */
class PlayerActivity : Activity() {
    private val h = Handler(Looper.getMainLooper())
    private lateinit var cover: ImageView
    private lateinit var tvTitle: TextView
    private lateinit var artist: TextView
    private lateinit var album: TextView
    private lateinit var src: TextView
    private lateinit var bar: ProgressLine
    private lateinit var tPos: TextView
    private lateinit var tDur: TextView
    private lateinit var play: ImageView
    private val onMedia: () -> Unit = { refresh() }
    private val tick = object : Runnable {
        override fun run() { refreshProgress(); h.postDelayed(this, 1000) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.background = ChampagneBg(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ChampagneBg(this@PlayerActivity)
            setPadding(dp(56), dp(30), dp(56), dp(30))
        }
        cover = ImageView(this).apply {
            background = rounded(Col.COVER, 26)
            roundClip(dpf(26f))
        }
        root.addView(cover, LinearLayout.LayoutParams(dp(520), dp(520)))

        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        }
        top.addView(icon(R.drawable.ic_bt, Col.DIM2, 24))
        src = label("Bluetooth", 24f, Col.DIM2).apply { setPadding(dp(6), 0, 0, 0) }
        top.addView(src)
        top.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        val home = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = pressable(0x00000000, 12); isClickable = true
            setOnClickListener { finish() }
            addView(icon(R.drawable.ic_home, Col.DIM, 26))
            addView(label("Start", 24f, Col.DIM).apply { setPadding(dp(8), 0, 0, 0) })
        }
        top.addView(home)
        col.addView(top)

        tvTitle = label("", 54f, Col.WHITE).apply { maxLines = 2; setSingleLine(false) }
        artist = label("", 34f, 0xFFBBBBBB.toInt())
        album = label("", 28f, 0xFF888888.toInt())
        col.addView(tvTitle, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(36) })
        col.addView(artist, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })
        col.addView(album, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })

        bar = ProgressLine(this, 10)
        col.addView(bar, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(40) })
        val times = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        tPos = label("0:00", 22f, 0xFF888888.toInt())
        tDur = label("", 22f, 0xFF888888.toInt())
        times.addView(tPos); times.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f)); times.addView(tDur)
        col.addView(times, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })

        val ctl = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        ctl.addView(controlButton(R.drawable.ic_prev, 120, 58, Col.TILE) { MediaHub.prev(this) })
        play = controlButton(R.drawable.ic_pause, 140, 70, Col.NAV) { MediaHub.playPause(this) }.apply {
            setColorFilter(Col.WHITE)
        }
        ctl.addView(play, LinearLayout.LayoutParams(dp(140), dp(140)).apply { leftMargin = dp(40); rightMargin = dp(40) })
        ctl.addView(controlButton(R.drawable.ic_next, 120, 58, Col.TILE) { MediaHub.next(this) })
        col.addView(ctl, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(26) })

        root.addView(col, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(56) })
        setContentView(root)
    }

    override fun onResume() {
        super.onResume(); MediaHub.listen(onMedia); refresh(); h.post(tick)
    }

    override fun onPause() {
        super.onPause(); MediaHub.unlisten(onMedia); h.removeCallbacks(tick)
    }

    private fun refresh() {
        val t = MediaHub.track
        if (t.title.isBlank()) {
            tvTitle.text = "Keine Musik"
            artist.text = if (MediaHub.listenerConnected) "Spiel auf dem Handy etwas ab"
                          else "Musikzugriff in „Vigo Einrichtung“ erlauben"
            album.text = ""
        } else {
            tvTitle.text = t.title; artist.text = t.artist; album.text = t.album
        }
        val art = MediaHub.art
        if (art != null) {
            cover.setImageBitmap(art); cover.clearColorFilter(); cover.setPadding(0, 0, 0, 0)
            cover.scaleType = ImageView.ScaleType.CENTER_CROP
        } else {
            cover.setImageResource(R.drawable.ic_disc); cover.setColorFilter(Col.COVER_ICON)
            val p = dp(150); cover.setPadding(p, p, p, p)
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
