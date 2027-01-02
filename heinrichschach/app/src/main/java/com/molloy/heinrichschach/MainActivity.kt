package com.molloy.heinrichschach

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import org.json.JSONArray
import java.util.Locale

/** Heinrichs Schach: Web-Oberfläche aus assets/web, Sprachausgabe über die Android-Stimme. */
class MainActivity : Activity(), TextToSpeech.OnInitListener {
    private lateinit var web: WebView
    private var tts: TextToSpeech? = null
    @Volatile private var ttsBereit = false
    private val sperre = Any()
    private var wunschStimme = ""
    private var wartend: String? = null // Text, der vor dem Start der Sprachausgabe kam

    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        tts = TextToSpeech(this, this)
        web = WebView(this)
        with(web.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = true
            @Suppress("DEPRECATION")
            allowFileAccessFromFileURLs = true
            mediaPlaybackRequiresUserGesture = false
            textZoom = 100
        }
        web.overScrollMode = WebView.OVER_SCROLL_NEVER
        web.webViewClient = WebViewClient()
        web.addJavascriptInterface(Sprecher(), "Sprecher")
        // Ab Android 15 zeichnen Apps hinter Status- und Navigationsleiste: Platz dafür freihalten
        val rahmen = FrameLayout(this).apply { setBackgroundColor(Color.parseColor("#F3EFE6")); addView(web) }
        ViewCompat.setOnApplyWindowInsetsListener(rahmen) { v, insets ->
            val i = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
            v.setPadding(i.left, i.top, i.right, i.bottom)
            WindowInsetsCompat.CONSUMED
        }
        setContentView(rahmen)
        web.loadUrl("file:///android_asset/web/index.html")
    }

    override fun onInit(status: Int) {
        val t = tts ?: return
        if (status != TextToSpeech.SUCCESS) return
        val r = t.setLanguage(Locale.GERMANY)
        if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) t.setLanguage(Locale.GERMAN)
        t.setSpeechRate(0.95f)
        t.setPitch(1.0f)
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {}
            override fun onDone(id: String?) { fertig() }
            @Deprecated("alt") override fun onError(id: String?) { fertig() }
        })
        synchronized(sperre) {
            ttsBereit = true
            stimmeSetzen()
            wartend?.let { t.speak(it, TextToSpeech.QUEUE_FLUSH, null, "bit") }
            wartend = null
        }
    }

    /** Deutsche Stimmen, die auf dem Handy liegen und ohne Internet sprechen. */
    private fun deutscheStimmen(): List<Voice> = try {
        tts?.voices.orEmpty().filter {
            it.locale.language in setOf("de", "deu", "ger") && !it.isNetworkConnectionRequired &&
                !it.name.endsWith("-language") &&
                it.features?.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) != true
        }.sortedWith(compareByDescending<Voice> { it.quality }.thenBy { it.name })
    } catch (e: Exception) { emptyList() }

    private fun stimmeSetzen() {
        if (wunschStimme.isEmpty()) return
        deutscheStimmen().find { it.name == wunschStimme }?.let { tts?.voice = it }
    }

    private fun fertig() = runOnUiThread { web.evaluateJavascript("window.sprecherFertig && sprecherFertig()", null) }

    inner class Sprecher {
        @JavascriptInterface
        fun sag(text: String) {
            synchronized(sperre) {
                if (ttsBereit) tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "bit") else wartend = text
            }
        }
        @JavascriptInterface
        fun stop() { synchronized(sperre) { wartend = null }; tts?.stop() }
        /** Namen der deutschen Stimmen als JSON-Liste. */
        @JavascriptInterface
        fun stimmen(): String = JSONArray(if (ttsBereit) deutscheStimmen().map { it.name } else emptyList<String>()).toString()
        @JavascriptInterface
        fun stimme(name: String) { synchronized(sperre) { wunschStimme = name; if (ttsBereit) stimmeSetzen() } }
    }

    override fun onPause() { super.onPause(); synchronized(sperre) { wartend = null }; tts?.stop() }

    override fun onDestroy() {
        tts?.shutdown()
        web.destroy()
        super.onDestroy()
    }

    @Deprecated("Zurück ohne AppCompat")
    override fun onBackPressed() {
        web.evaluateJavascript("window.zurueckTaste ? window.zurueckTaste() : false") { r ->
            if (r != "true") finish()
        }
    }
}
