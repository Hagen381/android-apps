package com.molloy.vigo

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Ablauf der Bildschirm-Taste, ohne Android und damit testbar:
 * Nur eine Taste („Backlight switch“): aus → Schoner → normal.
 * Zwei Tasten ([split], sobald „Run App“ angelernt und gedrückt wurde): „Run App“ schaltet den Schoner,
 * „Backlight switch“ nur noch den Bildschirm aus und an.
 */
class SaverLogic(var split: Boolean = false) {
    enum class State { NORMAL, OFF, SAVER, LEAVING }
    enum class Do { NOTHING, SHOW, HIDE, HIDE_AND_OPEN, OPEN }

    var state = State.NORMAL; private set
    private var wanted = false
    /** Wir warten darauf, dass das Radio den Bildschirm einschaltet. */
    val opening get() = state == State.LEAVING || wanted

    /** Schoner-Taste gedrückt. */
    fun key(): Do {
        split = true
        return when (state) {
            State.NORMAL -> { state = State.SAVER; Do.SHOW }
            State.SAVER -> reset()
            State.OFF -> if (wanted) Do.NOTHING else { wanted = true; Do.OPEN }
            State.LEAVING -> Do.NOTHING
        }
    }

    /** Das Radio hat den Bildschirm ausgeschaltet. */
    fun closed(): Do = when (state) {
        State.NORMAL -> { state = State.OFF; Do.NOTHING }
        State.SAVER -> if (split) { state = State.OFF; Do.HIDE }
                       else { state = State.LEAVING; Do.HIDE_AND_OPEN }   // 3. Druck: gleich wieder einschalten
        else -> Do.NOTHING
    }

    /** Das Radio hat den Bildschirm eingeschaltet. [urgent]: wegen Rückwärtsgang oder Anruf, dann kein Schoner. */
    fun opened(urgent: Boolean): Do {
        val show = state == State.OFF && !urgent && (!split || wanted)
        wanted = false
        if (state == State.SAVER && !urgent) return Do.NOTHING
        state = if (show) State.SAVER else State.NORMAL
        return if (show) Do.SHOW else Do.HIDE
    }

    /** Antippen, Rückwärtsgang, Anruf, Zündung aus/an: immer zurück zum normalen Bildschirm. */
    fun reset(): Do { state = State.NORMAL; wanted = false; return Do.HIDE }

    /** Das Wiedereinschalten kam nicht an: Der Bildschirm ist aus, der nächste Druck zeigt den Schoner. */
    fun stuck() { wanted = false; if (state == State.LEAVING) state = State.OFF }
}

/** Bildschirmschoner: hört auf die Meldungen „Bildschirm aus/an“ des Radios, die Tasten selbst bleiben unverändert. */
object Saver {
    private const val TAG = "VigoSaver"
    private const val SYSTEM = "com.jancar.services.system.ISystem"
    private const val CALLBACK = "com.jancar.services.system.ISystemCallback"
    private const val T_REGISTER = 5
    private const val T_OPEN_BACKLIGHT = 11
    /** Das Radio meldet „Run App“ (SelfStartApp) an alle Apps, mit dieser Nummer. */
    private const val KEY_ACTION = "com.jancar.services.action.key.event"
    private const val KEY_RUN_APP = 240

    private val h = Handler(Looper.getMainLooper())
    private val logic = SaverLogic()
    private var svc: IBinder? = null
    private var started = false
    private var calling = false
    private var keyAt = 0L
    private var view: SaverView? = null
    private lateinit var app: Context

    private val callback = object : Binder() {
        init { attachInterface(null, CALLBACK) }
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code == INTERFACE_TRANSACTION) { reply?.writeString(CALLBACK); return true }
            if (code !in 1..14) return super.onTransact(code, data, reply, flags)
            data.enforceInterface(CALLBACK)
            when (code) {
                1 -> { val from = data.readInt(); h.post { onOpened(from) } }
                2 -> { val from = data.readInt(); h.post { onClosed(from) } }
                8, 9 -> h.post { Log.i(TAG, if (code == 8) "Radio schläft" else "Radio wacht auf"); act(logic.reset()) }
                13 -> { val st = data.readInt(); h.post { calling = st in 0..2; if (calling) act(logic.reset()) } }
            }
            reply?.writeNoException()
            return true
        }
    }

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(n: ComponentName?, b: IBinder?) {
            svc = b
            try {
                call(T_REGISTER) { it.writeStrongBinder(callback); it.writeString(app.packageName) }
                Log.i(TAG, "verbunden")
            } catch (e: Exception) { Log.w(TAG, "Anmelden fehlgeschlagen", e) }
        }
        override fun onServiceDisconnected(n: ComponentName?) { svc = null; act(logic.reset()); Log.i(TAG, "getrennt") }
    }

    fun start(c: Context) {
        if (started) return
        started = true
        app = c.applicationContext
        val sp = app.getSharedPreferences("saver", Context.MODE_PRIVATE)
        logic.split = sp.getBoolean("split", false)
        app.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                val now = SystemClock.elapsedRealtime()
                if (i.getIntExtra("key_event_id", 0) != KEY_RUN_APP || now - keyAt < 400) return
                keyAt = now
                if (calling || isReverse()) return
                if (!logic.split) sp.edit().putBoolean("split", true).apply()
                val before = logic.state
                val d = logic.key()
                Log.i(TAG, "Schoner-Taste: $before → ${logic.state}")
                act(d)
            }
        }, IntentFilter(KEY_ACTION))
        h.postDelayed(object : Runnable {
            override fun run() { if (svc == null) bind(); h.postDelayed(this, 30_000) }
        }, 5000)
    }

    /** Rückwärtsgang eingelegt: Kamerabild sofort frei geben. */
    fun reverse() { if (logic.state != SaverLogic.State.NORMAL) act(logic.reset()) }

    /** Anruf oder Rückwärtsgang: Tasten-Funktionen ruhen. */
    fun busy() = calling || isReverse()

    /** Normalen Bildschirm herstellen. Rückgabe: Es war dunkel oder der Schoner lief. */
    fun normal(): Boolean {
        val before = logic.state
        if (before == SaverLogic.State.NORMAL) return false
        act(logic.reset())
        if (before == SaverLogic.State.OFF) try { call(T_OPEN_BACKLIGHT) } catch (e: Exception) { Log.w(TAG, "Einschalten fehlgeschlagen", e) }
        return true
    }

    private fun bind() {
        try {
            if (!app.bindService(Intent("com.jancar.services.action.system").setPackage("com.jancar.services"), conn, Context.BIND_AUTO_CREATE))
                Log.w(TAG, "Radio-Systemdienst nicht gefunden")
        } catch (e: Exception) { Log.w(TAG, "Verbinden fehlgeschlagen", e) }
    }

    private fun call(code: Int, args: (Parcel) -> Unit = {}) {
        val b = svc ?: return
        val d = Parcel.obtain(); val r = Parcel.obtain()
        try { d.writeInterfaceToken(SYSTEM); args(d); b.transact(code, d, r, 0); r.readException() }
        finally { d.recycle(); r.recycle() }
    }

    private fun isReverse(): Boolean {
        val st = ReverseService.prop("runtime.backcarapp.status")
        return if (st.isNotEmpty()) st != "0" else ReverseService.reverseActive
    }

    private fun onClosed(from: Int) {
        val before = logic.state
        val d = logic.closed()
        Log.i(TAG, "Bildschirm aus ($from): $before → ${logic.state}")
        act(d)
    }

    private fun onOpened(from: Int) {
        val before = logic.state
        val d = logic.opened(calling || isReverse())
        Log.i(TAG, "Bildschirm an ($from): $before → ${logic.state}")
        act(d)
    }

    private fun act(d: SaverLogic.Do) {
        when (d) {
            SaverLogic.Do.NOTHING -> {}
            SaverLogic.Do.SHOW -> show()
            SaverLogic.Do.HIDE -> hide()
            SaverLogic.Do.HIDE_AND_OPEN -> { hide(); open(0) }
            SaverLogic.Do.OPEN -> open(0)
        }
    }

    /** Bildschirm wieder einschalten; kommt keine Bestätigung, noch mal versuchen. */
    private fun open(n: Int) {
        if (!logic.opening) return
        if (n == 4) { Log.w(TAG, "Einschalten nicht bestätigt"); logic.stuck(); return }
        try { call(T_OPEN_BACKLIGHT) } catch (e: Exception) { Log.w(TAG, "Einschalten fehlgeschlagen", e) }
        h.postDelayed({ open(n + 1) }, 600)
    }

    private val watch = object : Runnable {
        override fun run() {
            val v = view ?: return
            if (isReverse()) { reverse(); return }
            v.tick()
            h.postDelayed(this, 200)
        }
    }

    @Suppress("DEPRECATION")
    private fun show() {
        if (view != null) return
        if (!Settings.canDrawOverlays(app)) { Log.w(TAG, "Overlay-Recht fehlt"); logic.reset(); return }
        val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                   else WindowManager.LayoutParams.TYPE_SYSTEM_ALERT
        // Mit Fokus, nur so blendet Android die Systemleisten aus
        val lp = WindowManager.LayoutParams(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, type,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_FULLSCREEN, PixelFormat.OPAQUE)
        val v = SaverView(app) { act(logic.reset()) }
        v.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        try {
            (app.getSystemService(Context.WINDOW_SERVICE) as WindowManager).addView(v, lp)
            view = v
            h.post(watch)
        } catch (e: Exception) { Log.w(TAG, "Anzeigen fehlgeschlagen", e); logic.reset() }
    }

    private fun hide() {
        h.removeCallbacks(watch)
        val v = view ?: return
        view = null
        try { (app.getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeViewImmediate(v) } catch (_: Exception) { }
    }
}

/** Entwurf B: Uhr links, Toyota-Zeichen rechts, alles dunkel und in Graustufen. */
@SuppressLint("ViewConstructor")
class SaverView(ctx: Context, private val close: () -> Unit) : View(ctx) {
    private val bg = BitmapFactory.decodeResource(resources, R.drawable.schoner, BitmapFactory.Options().apply { inScaled = false })
    private val img = Paint(Paint.FILTER_BITMAP_FLAG)
    private fun paint(font: Int, size: Float, alpha: Int, gap: Float = 0f) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = try { resources.getFont(font) } catch (_: Throwable) { Typeface.DEFAULT }
        textSize = size; letterSpacing = gap; color = 0xFFFFFF or (alpha shl 24)
    }
    private val clock = paint(R.font.orbitron_medium, 120f, 158)
    private val date = paint(R.font.exo2_regular, 21f, 92, 4f / 21f)
    private val deg = paint(R.font.exo2_regular, 24f, 92)
    private val tf = SimpleDateFormat("HH:mm", Locale.GERMANY)
    private val df = SimpleDateFormat("EEEE, d. MMMM", Locale.GERMANY)
    var now = { Date() }
    var temp: () -> Int? = { Weather.now() }
    private var shown = ""

    init { setBackgroundColor(0xFF000000.toInt()); isFocusableInTouchMode = true }

    private fun key() = tf.format(now()) + temp()
    fun tick() {
        Weather.askIfOld(context) { }
        if (key() != shown) invalidate()
    }

    override fun onDraw(c: Canvas) {
        shown = key()
        val k = minOf(width / 1280f, height / 720f)
        c.translate((width - 1280 * k) / 2, (height - 720 * k) / 2); c.scale(k, k)
        c.drawBitmap(bg, 522f, 83f, img)
        val d = now()
        c.drawText(tf.format(d), 70f, 375f, clock)
        c.drawText(df.format(d).uppercase(Locale.GERMANY), 76f, 441f, date)
        temp()?.let { c.drawText("$it °C", 76f, 481f, deg) }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_UP) close()
        return true
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (e.keyCode != KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(e)
        if (e.action == KeyEvent.ACTION_UP) close()
        return true
    }
}
