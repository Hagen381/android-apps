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

/**
 * Lenkradtaste für Mirror: In der Tasten-App des Radios „AVM“ anlernen (Rundumkamera, gibt es im Vigo nicht).
 * Ohne Kamera-App reicht das Radio die Taste nur an angemeldete Apps weiter, deshalb geht sie überall.
 * Ein Druck öffnet Mirror, der nächste schließt ihn.
 */
object WheelMirror {
    private const val TAG = "VigoWheelMirror"
    private const val CAR = "com.jancar.services.car.ICar"
    private const val CALLBACK = "com.jancar.services.car.ICarCallback"
    private const val T_REGISTER = 3
    private const val ON_KEY = 10
    private const val KEY_AVM = 108

    private val h = Handler(Looper.getMainLooper())
    private var svc: IBinder? = null
    private var started = false
    private var keyAt = 0L
    private lateinit var app: Context

    private val callback = object : Binder() {
        init { attachInterface(null, CALLBACK) }
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code == INTERFACE_TRANSACTION) { reply?.writeString(CALLBACK); return true }
            if (code !in 1..34) return super.onTransact(code, data, reply, flags)
            data.enforceInterface(CALLBACK)
            if (code == ON_KEY && data.readInt() == KEY_AVM) h.post { onKey() }
            reply?.writeNoException()
            return true
        }
    }

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(n: ComponentName?, b: IBinder?) {
            svc = b
            val d = Parcel.obtain(); val r = Parcel.obtain()
            try {
                d.writeInterfaceToken(CAR); d.writeStrongBinder(callback)
                b!!.transact(T_REGISTER, d, r, 0); r.readException()
                Log.i(TAG, "verbunden")
            } catch (e: Exception) { Log.w(TAG, "Anmelden fehlgeschlagen", e) }
            finally { d.recycle(); r.recycle() }
        }
        override fun onServiceDisconnected(n: ComponentName?) { svc = null; Log.i(TAG, "getrennt") }
    }

    fun start(c: Context) {
        if (started) return
        started = true
        app = c.applicationContext
        h.postDelayed(object : Runnable {
            override fun run() {
                if (svc == null) try {
                    if (!app.bindService(Intent("com.jancar.services.action.car").setPackage("com.jancar.services"), conn, Context.BIND_AUTO_CREATE))
                        Log.w(TAG, "Radio-Fahrzeugdienst nicht gefunden")
                } catch (e: Exception) { Log.w(TAG, "Verbinden fehlgeschlagen", e) }
                h.postDelayed(this, 30_000)
            }
        }, 5500)
    }

    private fun onKey() {
        val now = SystemClock.elapsedRealtime()
        if (now - keyAt < 1000 || Saver.busy()) return      // nicht bei Anruf oder Rückwärtsgang
        keyAt = now
        val dark = Saver.normal()
        val open = NaviActivity.front
        Log.i(TAG, "Mirror-Taste: ${if (open != null && !dark) "schließen" else "öffnen"}")
        if (open != null) { if (!dark) open.finish(); return }
        try {
            app.startActivity(Intent(app, NaviActivity::class.java).putExtra(NaviActivity.EXTRA_MIRROR, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) { Log.w(TAG, "Mirror öffnen fehlgeschlagen", e) }
    }
}
