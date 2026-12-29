package com.molloy.vigo

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** Player, Entwurf P2: Cover weich im Vollbild, davor groß und rund mit Zeitring, rechts Titel und runde Tasten. */
class PlayerPage(ctx: Context, home: () -> Unit) : FrameLayout(ctx) {
    private val back = CoverBackdrop(ctx)
    private val disc = CoverRingView(ctx)
    private val title: TextView = ctx.sportLabel("", 58f, Col.WHITE, ctx.exo(true)).apply { setSingleLine(false); maxLines = 3 }
    private val artist: TextView = ctx.sportLabel("", 30f, Sport.PALE, ctx.exo())
    private val album: TextView = ctx.sportLabel("", 23f, 0xA0FFFFFF.toInt(), ctx.exo())
    private val time: TextView = ctx.sportLabel("", 25f, Col.WHITE, ctx.exo())
    private val play: ImageView
    private val audio = Pill(ctx, R.drawable.ic_car, "Auto") { toggleAudio() }.apply { background = ctx.withRipple(RoundBg(ctx)) }
    private var shown: Bitmap? = null

    init {
        addView(back, LayoutParams(-1, -1))
        addView(disc, at(34, 70, 600, 600))
        addView(round(R.drawable.ic_home, 58, 30) { home() }.apply { contentDescription = "Startbildschirm" }, at(26, 20, 58, 58))

        val head = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(audio, LinearLayout.LayoutParams(-2, ctx.dp(52)))
        head.addView(PhoneBadge(ctx, Col.WHITE), LinearLayout.LayoutParams(-2, -1).apply { leftMargin = ctx.dp(24) })
        addView(head, LayoutParams(-2, ctx.dp(58), Gravity.TOP or Gravity.END).apply { topMargin = ctx.dp(20); rightMargin = ctx.dp(28) })

        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL }
        col.addView(title, LinearLayout.LayoutParams(-1, -2))
        col.addView(artist, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dp(14) })
        col.addView(album, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dp(8) })
        val ctl = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        ctl.addView(round(R.drawable.ic_prev, 110, 54) { MediaHub.prev(ctx) })
        play = ctx.controlButton(R.drawable.ic_pause, 196, 80, null) { MediaHub.playPause(ctx) }.apply {
            background = ctx.withRipple(RoundBg(ctx, true, ctx.dpf(20f))); setColorFilter(Col.WHITE) }
        ctl.addView(play, LinearLayout.LayoutParams(ctx.dp(196), ctx.dp(196)).apply { leftMargin = ctx.dp(16); rightMargin = ctx.dp(16) })
        ctl.addView(round(R.drawable.ic_next, 110, 54) { MediaHub.next(ctx) })
        col.addView(ctl, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dp(8); leftMargin = -ctx.dp(2) })
        col.addView(time, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dp(4) })
        addView(col, at(690, 92, 552, 608))
    }

    private fun at(x: Int, y: Int, w: Int, h: Int) = LayoutParams(context.dp(w), context.dp(h)).apply { leftMargin = context.dp(x); topMargin = context.dp(y) }
    private fun round(res: Int, size: Int, ic: Int, f: () -> Unit) = context.controlButton(res, size, ic, null, f).apply {
        background = context.withRipple(RoundBg(context)); setColorFilter(Col.WHITE) }

    private fun toggleAudio() { audio.set(R.drawable.ic_car, "…", false); AudioSwitch.toggle(context) }
    fun showAudio() { val (i, t, a) = AudioSwitch.look(); audio.set(i, t, a) }

    fun refresh() {
        val t = MediaHub.track
        if (t.title.isBlank()) {
            title.text = "Keine Musik"
            artist.text = if (MediaHub.listenerConnected) "Spiel auf dem Handy etwas ab" else "Musikzugriff in „Vigo Einrichtung“ erlauben"
            album.text = ""
        } else {
            title.text = t.title; artist.text = t.artist
            album.text = if (MediaHub.fromPhone) listOf(t.album, "am Handy · ${MediaHub.phoneApp}").filter { it.isNotBlank() }.joinToString("  ·  ") else t.album
        }
        title.textSize = when { title.text.length <= 16 -> 58f; title.text.length <= 40 -> 44f; else -> 34f }
        artist.visibility = if (artist.text.isNullOrBlank()) View.GONE else View.VISIBLE
        album.visibility = if (album.text.isNullOrBlank()) View.GONE else View.VISIBLE
        val art = MediaHub.art
        if (art !== shown) {
            shown = art
            val cut = art?.let { CoverArt.trim(it) }
            disc.set(cut); back.set(cut?.let { CoverArt.blur(it) })
        }
        play.setImageResource(if (MediaHub.playing) R.drawable.ic_pause else R.drawable.ic_play)
        progress()
    }

    fun progress() {
        val d = MediaHub.track.duration
        val p = MediaHub.currentPosition().coerceAtMost(if (d > 0) d else Long.MAX_VALUE)
        disc.fraction = if (d > 0) p.toFloat() / d else -1f
        time.text = if (d > 0) "${fmtTime(p)} / ${fmtTime(d)}" else ""
    }
}

class PlayerActivity : Activity() {
    private val h = Handler(Looper.getMainLooper())
    private lateinit var page: PlayerPage
    private val onMedia: () -> Unit = { page.refresh() }
    private val onAudio: () -> Unit = { page.showAudio() }
    private val tick = object : Runnable { override fun run() { page.progress(); h.postDelayed(this, 1000) } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        page = PlayerPage(this) { finish() }
        setContentView(page)
    }

    override fun onResume() {
        super.onResume(); MediaHub.listen(this, onMedia); page.refresh(); h.post(tick)
        AudioSwitch.listeners += onAudio; onAudio(); AudioSwitch.refresh(this)
    }

    override fun onPause() {
        super.onPause(); MediaHub.unlisten(this, onMedia); h.removeCallbacks(tick); AudioSwitch.listeners -= onAudio
    }
}
