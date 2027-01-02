package com.molloy.navi

import android.content.Intent
import android.os.Binder
import android.os.IBinder
import android.os.Parcel

/**
 * Meldet jeden App-Start, bevor Android ihn ausführt, mit dem vollständigen Aufruf (wie „am monitor“).
 * „dumpsys“ kürzt Weblinks auf manchen Geräten zu „https://www.google.com/…“, dann fehlt der Ort.
 * [onStart] bekommt Aufruf und Ziel-App; false = Start nicht ausführen. Android wartet so lange: sofort antworten.
 * Aktiv nur, solange der Mirror läuft; endet die Brücke, entfernt Android den Wächter von selbst.
 */
class StartWatch(private val onStart: (Intent, String) -> Boolean) : Binder() {
    private val stub = Class.forName("$DESC\$Stub")
    private fun code(name: String, std: Int) = try { stub.getDeclaredField("TRANSACTION_$name").apply { isAccessible = true }.getInt(null) } catch (_: Throwable) { std }
    private val starting = code("activityStarting", 1); private val resuming = code("activityResuming", 2); private val crashed = code("appCrashed", 3)
    private val early = code("appEarlyNotResponding", 4); private val anr = code("appNotResponding", 5); private val system = code("systemNotResponding", 6)
    init { attachInterface(null, DESC) }

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        // Alles außer dem Kartenlink läuft wie ohne Wächter: starten lassen, Abstürze normal behandeln
        val answer = when (code) {
            starting -> if (try { data.enforceInterface(DESC); val i = if (data.readInt() != 0) Intent.CREATOR.createFromParcel(data) else null; val p = data.readString().orEmpty(); i == null || onStart(i, p) } catch (_: Throwable) { true }) 1 else 0
            resuming, crashed -> 1
            early, anr -> 0
            system -> -1
            else -> return super.onTransact(code, data, reply, flags)
        }
        reply?.writeNoException(); reply?.writeInt(answer)
        return true
    }
    fun on() = set(this)
    fun off() = set(null)

    private fun set(w: StartWatch?) {
        val ctl = Class.forName(DESC)
        val am = Class.forName("android.app.ActivityManager").getMethod("getService").invoke(null)!!
        val x = if (w == null) null else stub.getMethod("asInterface", IBinder::class.java).invoke(null, w)
        Class.forName("android.app.IActivityManager").getMethod("setActivityController", ctl, Boolean::class.javaPrimitiveType).invoke(am, x, false)
    }
    private companion object { const val DESC = "android.app.IActivityController" }
}
