package com.molloy.vigo

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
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
import android.text.TextPaint
import android.text.TextUtils
import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Zwei Lenkradtasten, ohne Android und damit testbar:
 * „Run App“ schaltet den Schoner an und aus, „Backlight switch“ schaltet den Bildschirm aus und an (macht das Radio).
 */
class SaverLogic {
    enum class State { NORMAL, OFF, SAVER }
    enum class Do { NOTHING, SHOW, HIDE, OPEN }

    var state = State.NORMAL; private set
    /** Schoner bei dunklem Bildschirm verlangt: Wir warten darauf, dass das Radio einschaltet. */
    var opening = false; private set

    /** Schoner-Taste gedrückt. */
    fun key(): Do = when (state) {
        State.NORMAL -> { state = State.SAVER; Do.SHOW }
        State.SAVER -> reset()
        State.OFF -> if (opening) Do.NOTHING else { opening = true; Do.OPEN }
    }

    /** Das Radio hat den Bildschirm ausgeschaltet. */
    fun closed(): Do {
        val was = state
        state = State.OFF
        return if (was == State.SAVER) Do.HIDE else Do.NOTHING
    }

    /** Das Radio hat den Bildschirm eingeschaltet. [urgent]: wegen Rückwärtsgang oder Anruf, dann kein Schoner. */
    fun opened(urgent: Boolean): Do {
        val show = opening && !urgent
        opening = false
        if (state == State.SAVER && !urgent) return Do.NOTHING
        state = if (show) State.SAVER else State.NORMAL
        return if (show) Do.SHOW else Do.HIDE
    }

    /** Antippen, Rückwärtsgang, Anruf, Zündung aus/an: immer zurück zum normalen Bildschirm. */
    fun reset(): Do { state = State.NORMAL; opening = false; return Do.HIDE }

    /** Das Einschalten kam nicht an: Der Bildschirm bleibt aus, bis wieder gedrückt wird. */
    fun stuck() { opening = false }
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
        app.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                val now = SystemClock.elapsedRealtime()
                if (i.getIntExtra("key_event_id", 0) != KEY_RUN_APP || now - keyAt < 400) return
                keyAt = now
                if (calling || isReverse()) return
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

/**
 * Kommt die Musik aus den Autolautsprechern? Handy-Musik nur, wenn die Brücke das Auto als Tonziel meldet ([mode] „auto“);
 * unbekannt zählt als nein. Eigene Quellen des Radios (USB …) spielen immer übers Auto.
 */
fun onCarSpeakers(fromPhone: Boolean, source: String, mode: String) =
    mode == "auto" || (!fromPhone && source.isNotEmpty() && !source.contains("bluetooth"))

/** Laufende Musik für den Schoner; [fraction] kleiner 0 = Länge unbekannt. */
data class SaverMusic(val title: String, val artist: String, val art: Bitmap?, val fraction: Float) {
    companion object {
        /** Nur wenn wirklich etwas spielt und der Ton aus den Autolautsprechern kommt (Wunsch Hagen 29.12.2026). */
        fun now(): SaverMusic? {
            val t = MediaHub.track
            if (!MediaHub.playing || t.title.isBlank() || !onCarSpeakers(MediaHub.fromPhone, MediaHub.source, AudioSwitch.mode)) return null
            return SaverMusic(t.title, t.artist, MediaHub.art, if (t.duration > 0) (MediaHub.currentPosition().toFloat() / t.duration).coerceIn(0f, 1f) else -1f)
        }
    }
}

/** Entwurf S1: links Uhr, Tempo und Handy, rechts das Toyota-Zeichen oder – wenn Musik spielt – das Cover mit Zeitring. Alles gedimmt. */
@SuppressLint("ViewConstructor")
class SaverView(ctx: Context, private val close: () -> Unit) : View(ctx) {
    private val bg = BitmapFactory.decodeResource(resources, R.drawable.schoner, BitmapFactory.Options().apply { inScaled = false })
    private val img = Paint(Paint.FILTER_BITMAP_FLAG)
    private fun paint(font: Int, size: Float, alpha: Int, gap: Float = 0f) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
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
    /** Verbundenes Handy unter Uhr und Datum; ohne Handy bleibt die Stelle leer. */
    var phone: () -> PhoneState? = { PhoneState.now() }
    private var ph: PhoneState? = null
    private var phoneAt = 0L
    private val ring = PhoneRing(ctx)
    private val name = paint(R.font.exo2_regular, 21f, 255)
    private val value = paint(R.font.exo2_semibold, 24f, 255)
    private var shown = ""
    private val gps = GpsFeed(ctx, record = false, pollMs = 1000) { }
    /** Tempo in km/h; ohne GPS bleibt die Stelle leer. */
    var speed: () -> Int? = { if (gps.hasSpeed()) gps.speed.roundToInt() else null }
    /** Gang der Automatik, nur mit OBD und laufendem Motor. */
    var gear: () -> Int? = { Obd.gearNow() }
    var music: () -> SaverMusic? = { SaverMusic.now() }
    private val onMedia: () -> Unit = { }
    private val race = paint(R.font.orbitron_bold, 104f, 128).apply { textSkewX = -0.2f }
    private val kmh = paint(R.font.orbitron_bold, 21f, 90).apply { textSkewX = -0.2f }
    private val song = paint(R.font.exo2_semibold, 28f, 140)
    private val band = paint(R.font.exo2_regular, 21f, 97)
    private val disc = CoverDisc(ctx, ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0.75f); postConcat(ColorMatrix().apply { setScale(0.42f, 0.42f, 0.42f, 1f) }) }))
    private var rawArt: Bitmap? = null

    init { setBackgroundColor(0xFF000000.toInt()); isFocusableInTouchMode = true }

    private fun key() = tf.format(now()) + temp() + ph + "|" + speed() + "|" + gear() + music()?.let { "|" + it.title + it.artist + System.identityHashCode(it.art) + (it.fraction * 500).toInt() }

    // Musik und Tempo nur abfragen, solange der Schoner zu sehen ist
    override fun onAttachedToWindow() { super.onAttachedToWindow(); MediaHub.listen(context, onMedia); gps.start() }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); MediaHub.unlisten(context, onMedia); gps.stop() }

    fun tick() {
        Weather.askIfOld(context) { }
        val t = SystemClock.elapsedRealtime()
        if (t - phoneAt >= 5000) { phoneAt = t; PhoneInfo.askIfOld(context); if (isAttachedToWindow) AudioSwitch.quietRefresh(context); ph = phone() }
        if (key() != shown) invalidate()
    }

    override fun onDraw(c: Canvas) {
        if (phoneAt == 0L) ph = phone()
        shown = key()
        val k = minOf(width / 1280f, height / 720f)
        c.translate((width - 1280 * k) / 2, (height - 720 * k) / 2); c.scale(k, k)
        val mu = music()
        if (mu != null) drawMusic(c, mu) else c.drawBitmap(bg, 522f, 83f, img)
        val d = now()
        c.drawText(tf.format(d), 70f, 255f, clock)
        c.drawText(df.format(d).uppercase(Locale.GERMANY), 76f, 320f, date)
        temp()?.let { c.drawText("$it °C", 76f, 360f, deg) }
        speed()?.let { v -> val s = "$v"; c.drawText(s, 76f, 502f, race); val x = 76f + race.measureText(s) + 16f; c.drawText("km/h", x, 502f, kmh); gear()?.let { c.drawText("GANG $it", x, 462f, kmh) } }
        ph?.let { c.save(); c.translate(0f, 58f); drawPhone(c, it); c.restore() }
    }

    private fun drawMusic(c: Canvas, m: SaverMusic) {
        if (m.art !== rawArt) { rawArt = m.art; disc.set(m.art?.let { CoverArt.trim(it) }) }
        disc.cover(c, 940f, 304f, 240f, 0x66FFFFFF)
        disc.ring(c, 940f, 304f, 262f, 6f, m.fraction, (Sport.RED and 0xFFFFFF) or 0xA8000000.toInt(), 0x1AFFFFFF, false)
        fun mid(s: String, y: Float, p: TextPaint) { val t = if (p.measureText(s) <= 560f) s else s.take(p.breakText(s, true, 540f, null)).trimEnd() + "…"; c.drawText(t, 940f - p.measureText(t) / 2, y, p) }
        mid(m.title, 618f, song); mid(m.artist, 651f, band)
    }

    /** Gleiche Farben wie auf den anderen Seiten, nur gedimmt. */
    private fun drawPhone(c: Canvas, s: PhoneState) {
        val pale = 0xFFFFFFFF.toInt()
        val col = ringColor(s.battery, s.charging, pale)
        val layer = c.saveLayerAlpha(70f, 520f, 1280f, 600f, 125)
        c.save(); c.translate(76f, 532f); c.scale(52f / 48f, 52f / 48f)
        ring.set(s.battery, s.charging, col); ring.paintOn(c)
        c.restore()
        name.color = pale
        val line = s.battery >= 0 || s.temp > 0
        c.drawText(s.name, 144f, if (line) 551f else 565f, name)
        var x = 144f
        if (s.battery >= 0) { val b = "${s.battery} %"; value.color = col; c.drawText(b, x, 580f, value); x += value.measureText(b) + 18f }
        if (s.temp > 0) { value.color = heatColor(s.heat, pale); c.drawText("${s.temp} °C", x, 580f, value) }
        c.restoreToCount(layer)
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
