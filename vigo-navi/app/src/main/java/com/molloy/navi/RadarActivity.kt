package com.molloy.navi

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowManager
import android.webkit.WebView

/**
 * Regenradar Südthailand (TMD, Radar Surat Thani) als Vollbild-Film.
 * Wird von der Brücke auf dem Mirror-Display gestartet; lädt alle 5 Minuten neu.
 */
class RadarActivity : Activity() {
    private lateinit var web: WebView
    private val h = Handler(Looper.getMainLooper())
    private val reload = object : Runnable {
        override fun run() { load(); h.postDelayed(this, 5 * 60_000L) }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        web = WebView(this).apply {
            setBackgroundColor(Color.BLACK)
            settings.builtInZoomControls = true; settings.displayZoomControls = false
            settings.loadWithOverviewMode = false
        }
        setContentView(web)
        @Suppress("DEPRECATION")
        web.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
    }

    private fun load() {
        val src = "$GIF?t=${System.currentTimeMillis() / 60_000}"
        val html = """<!DOCTYPE html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
<style>html,body{margin:0;height:100%;background:#000;overflow:hidden}
body{display:flex;align-items:center;justify-content:center}
img{max-width:100vw;max-height:100vh;object-fit:contain}
#e{display:none;color:#ccc;font:24px sans-serif;text-align:center}</style></head>
<body><img src="$src" onerror="this.style.display='none';document.getElementById('e').style.display='block'">
<div id="e">Kein Radarbild – Internet am Handy?<br>Neuer Versuch in 5 Minuten.</div></body></html>"""
        web.loadDataWithBaseURL("https://weather.tmd.go.th/", html, "text/html", "utf-8", null)
    }

    override fun onResume() { super.onResume(); h.removeCallbacks(reload); h.post(reload) }
    override fun onPause() { super.onPause(); h.removeCallbacks(reload) }
    // Nicht im Hintergrund weiterlaufen: verlässt man den Radar, ist er zu
    override fun onStop() { super.onStop(); finish() }
    override fun onDestroy() { web.destroy(); super.onDestroy() }

    companion object { const val GIF = "https://weather.tmd.go.th/srt/srtloop.gif" }
}
