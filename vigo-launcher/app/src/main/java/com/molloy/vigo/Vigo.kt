package com.molloy.vigo

import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.app.Application
import android.content.Context
import android.net.wifi.SupplicantState
import android.net.wifi.WifiManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast

/** App-weit: in allen eigenen Seiten die System-Statusleiste ausblenden – ihre Funktionen stecken in unserer oberen Leiste. */
class VigoApp : Application() {
    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityResumed(a: Activity) = a.hideBars()
            override fun onActivityCreated(a: Activity, b: Bundle?) {}
            override fun onActivityStarted(a: Activity) {}
            override fun onActivityPaused(a: Activity) {}
            override fun onActivityStopped(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
    }
}

@Suppress("DEPRECATION")
fun Activity.hideBars() {
    val v = window.decorView
    val f = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
        View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
    v.systemUiVisibility = f
    v.setOnSystemUiVisibilityChangeListener { vis ->
        if (vis and View.SYSTEM_UI_FLAG_FULLSCREEN == 0) v.postDelayed({ v.systemUiVisibility = f }, 1500)
    }
}

/** Bedienungshilfe nur für zwei Tasten: Zurück und „Zuletzt benutzte Apps“ (geht sonst ohne Systemleiste nicht). */
class KeysService : AccessibilityService() {
    override fun onServiceConnected() { inst = this }
    override fun onAccessibilityEvent(e: AccessibilityEvent?) {}
    override fun onInterrupt() {}
    override fun onDestroy() { inst = null; super.onDestroy() }

    companion object {
        @Volatile var inst: KeysService? = null
        private fun act(ctx: Context, a: Int) {
            val s = inst
            if (s == null || !s.performGlobalAction(a))
                Toast.makeText(ctx, "Tasten-Dienst von Vigo Start ist nicht eingeschaltet", Toast.LENGTH_LONG).show()
        }
        fun recents(ctx: Context) = act(ctx, GLOBAL_ACTION_RECENTS)
        fun back(ctx: Context) = act(ctx, GLOBAL_ACTION_BACK)
    }
}

/** Nach dem Verbinden des Handys: WLAN sofort suchen lassen, bis der Hotspot da ist (höchstens 90 s). */
object WifiKick {
    private val h = Handler(Looper.getMainLooper())
    private var until = 0L
    fun start(ctx: Context) {
        val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        until = SystemClock.elapsedRealtime() + 90_000
        h.removeCallbacksAndMessages(null)
        h.post(object : Runnable {
            override fun run() {
                try {
                    if (!wm.isWifiEnabled) wm.isWifiEnabled = true
                    val ci = wm.connectionInfo
                    val ok = ci != null && ci.networkId != -1 && ci.supplicantState == SupplicantState.COMPLETED
                    if (ok || SystemClock.elapsedRealtime() > until) return
                    @Suppress("DEPRECATION") wm.startScan()
                    wm.reconnect()
                } catch (_: Exception) { }
                h.postDelayed(this, 3000)
            }
        })
    }
}
