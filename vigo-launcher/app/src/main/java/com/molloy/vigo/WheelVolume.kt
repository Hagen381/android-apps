package com.molloy.vigo

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.os.SystemClock
import android.util.Log
import android.widget.Toast

/**
 * Rechnet gemeldete Radio-Lautstärken in Schritte um (+ lauter, − leiser). Ohne Android, damit testbar.
 * Das eigene Zurückstellen und Sprünge (Schieberegler am Radio) zählen nicht als Tastendruck.
 */
class VolSteps {
    private val last = HashMap<Int, Int>()
    private var stepId = -1
    private var stepAt = -10_000L

    /** Stand ohne Schritt merken – auch vor dem eigenen Zurückstellen, dann ist dessen Meldung keine Änderung mehr. */
    fun set(id: Int, v: Int) { last[id] = v }
    fun value(id: Int): Int? = last[id]

    fun change(id: Int, v: Int, now: Long): Int {
        val old = last.put(id, v)
        if (id !in IDS || old == null) return 0
        val d = v - old
        if (d == 0 || d > MAX_STEP || d < -MAX_STEP) return 0
        // Ein Tastendruck kann auf mehreren Kanälen zugleich gemeldet werden
        if (id != stepId && now - stepAt < 150) return 0
        stepId = id; stepAt = now
        return d
    }

    companion object {
        const val MAX_STEP = 3
        /** Gesamt, Medien, Bluetooth, Medien (CCD), Radio – nicht Telefon, Klingeln, Navi */
        val IDS = setOf(10, 11, 12, 15, 19)
        /** Zielwert beim Zurückstellen: nie ganz am Anschlag, sonst meldet das Radio dort keine Änderung mehr. */
        fun park(base: Int, min: Int, max: Int): Int = if (max - min < 3) base else base.coerceIn(min + 1, max - 1)
    }
}

/**
 * Lautstärketasten am Lenkrad: Liegt der Ton auf den Kopfhörern, gehen Lauter/Leiser an die Brücke im
 * Handy, und das Radio wird auf seinen alten Wert zurückgestellt. Antwortet das Handy nicht oder liegt
 * der Ton auf „Auto“, bleibt die Änderung am Radio stehen – die Tasten wirken dann ganz normal.
 */
object WheelVolume {
    private const val TAG = "VigoWheel"
    private const val AUDIO = "com.jancar.services.audio.IAudio"
    private const val CALLBACK = "com.jancar.services.audio.IAudioCallback"
    private const val T_REGISTER = 2
    private const val T_GET = 8
    private const val T_SET = 9
    private const val T_HIDE_BAR = 40
    private const val T_ACTIVE = 43
    private const val T_MIN = 44
    private const val T_MAX = 45

    private val h = Handler(Looper.getMainLooper())
    private val steps = VolSteps()
    private var svc: IBinder? = null
    private var started = false
    private var min = 0
    private var max = 0
    private var baseId = -1
    private var base = 0
    private var toast: Toast? = null
    @Volatile var status = "nicht verbunden"

    /** Meldungen des Radio-Audiodienstes */
    private val callback = object : Binder() {
        init { attachInterface(null, CALLBACK) }
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code == IBinder.INTERFACE_TRANSACTION) { reply?.writeString(CALLBACK); return true }
            if (code !in 1..5) return super.onTransact(code, data, reply, flags)
            data.enforceInterface(CALLBACK)
            if (code == 1) {
                val id = data.readInt(); val v = data.readInt()
                h.post { onVolume(id, v) }
            }
            reply?.writeNoException()
            return true
        }
    }

    private var ctx: Context? = null
    private val conn = object : ServiceConnection {
        override fun onServiceConnected(n: ComponentName?, b: IBinder?) {
            svc = b
            try {
                call(T_REGISTER) { it.writeStrongBinder(callback) }
                min = call(T_MIN) ?: 0; max = call(T_MAX) ?: 0
                status = "verbunden"
                sync()
                Log.i(TAG, "verbunden, Bereich $min–$max, aktiv ${call(T_ACTIVE)}")
            } catch (e: Exception) { status = "Fehler: ${e.message}"; Log.w(TAG, "Anmelden fehlgeschlagen", e) }
        }
        override fun onServiceDisconnected(n: ComponentName?) { svc = null; status = "getrennt"; Log.i(TAG, "getrennt") }
    }

    fun start(c: Context) {
        if (started) return
        started = true
        val app = c.applicationContext
        ctx = app
        h.postDelayed(object : Runnable {
            override fun run() {
                if (svc == null) bind(app) else if (baseId < 0) sync()
                AudioSwitch.quietRefresh(app)
                h.postDelayed(this, 30_000)
            }
        }, 6000)
    }

    private fun bind(c: Context) {
        try {
            val ok = c.bindService(Intent("com.jancar.services.action.audio").setPackage("com.jancar.services"), conn, Context.BIND_AUTO_CREATE)
            if (!ok) { status = "Radio-Audiodienst nicht gefunden"; Log.w(TAG, status) }
        } catch (e: Exception) { status = "Fehler: ${e.message}"; Log.w(TAG, "Verbinden fehlgeschlagen", e) }
    }

    /** Aufruf am Audiodienst; Rückgabe ist die Zahl aus der Antwort (falls vorhanden). */
    private fun call(code: Int, args: (Parcel) -> Unit = {}): Int? {
        val b = svc ?: return null
        val d = Parcel.obtain(); val r = Parcel.obtain()
        return try {
            d.writeInterfaceToken(AUDIO); args(d)
            if (!b.transact(code, d, r, 0)) return null
            r.readException()
            if (r.dataAvail() >= 4) r.readInt() else null
        } finally { d.recycle(); r.recycle() }
    }

    private fun sync() {
        try {
            val id = call(T_ACTIVE) ?: return
            if (id !in VolSteps.IDS) return
            steps.set(id, call(T_GET) { it.writeInt(id) } ?: return)
        } catch (e: Exception) { Log.w(TAG, "Stand lesen fehlgeschlagen", e) }
    }

    private fun onVolume(id: Int, v: Int) {
        val c = ctx ?: return
        val before = steps.value(id)
        val d = steps.change(id, v, SystemClock.elapsedRealtime())
        Log.i(TAG, "Kanal $id: $before → $v, Schritt $d, Ton ${AudioSwitch.mode}")
        if (d == 0 || before == null || AudioSwitch.mode != "kopf") return
        if (baseId != id) { h.removeCallbacks(restore); baseId = id; base = before }
        AudioSwitch.volume(c, d) { r ->
            if (r == null) {
                h.removeCallbacks(restore); baseId = -1     // Handy antwortet nicht: Radio behält die neue Lautstärke
            } else {
                try { call(T_HIDE_BAR) } catch (_: Exception) { }
                show(c, r)
                h.removeCallbacks(restore); h.postDelayed(restore, 700)
            }
        }
    }

    private val restore = Runnable {
        val id = baseId
        baseId = -1
        if (id < 0) return@Runnable
        val v = VolSteps.park(base, min, max)
        if (steps.value(id) == v) return@Runnable
        steps.set(id, v)
        try { call(T_SET) { it.writeInt(id); it.writeInt(v) } } catch (e: Exception) { Log.w(TAG, "Zurückstellen fehlgeschlagen", e) }
    }

    private fun show(c: Context, text: String) {
        toast?.cancel()
        toast = Toast.makeText(c, "Kopfhörer $text", Toast.LENGTH_SHORT).also { it.show() }
    }
}
