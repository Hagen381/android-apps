package com.molloy.navi

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.SystemClock
import rikka.shizuku.Shizuku

/**
 * Hält die Verbindung zur Brücke (Shizuku-Dienst) für App und Wächter gemeinsam.
 * ensure() verbindet neu, wenn die Brücke weg ist, und startet sie, wenn sie gestoppt ist.
 */
object Bridge {
    @Volatile var svc: INaviService? = null
        private set
    @Volatile private var bindingSince = 0L
    private var appDir = ""
    private var pkg = ""
    private var app: Context? = null

    private val args by lazy {
        Shizuku.UserServiceArgs(ComponentName(pkg, NaviService::class.java.name))
            .daemon(true).processNameSuffix("bruecke").debuggable(true).version(BuildConfig.VERSION_CODE)
    }

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(n: ComponentName?, b: IBinder?) {
            svc = if (b != null && b.pingBinder()) INaviService.Stub.asInterface(b) else null
            bindingSince = 0
            startIfStopped()
            app?.let { sendZiele(it) }
        }
        override fun onServiceDisconnected(n: ComponentName?) { svc = null; bindingSince = 0 }
    }

    fun shizukuRunning(): Boolean = try { Shizuku.pingBinder() } catch (_: Exception) { false }

    fun shizukuOk(): Boolean = try {
        Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (_: Exception) { false }

    /** Brücke sicherstellen: verbinden bzw. neu verbinden und starten. */
    fun ensure(ctx: Context) {
        app = ctx.applicationContext; pkg = ctx.packageName; appDir = ctx.applicationInfo.sourceDir
        val s = svc
        if (s != null) {
            val alive = try { s.asBinder().pingBinder() } catch (_: Exception) { false }
            if (alive) { startIfStopped(); return }
            svc = null
        }
        if (!shizukuOk()) return
        // Hängt ein Verbindungsversuch länger als 8 s, neu versuchen
        if (bindingSince != 0L && SystemClock.elapsedRealtime() - bindingSince < 8000) return
        bindingSince = SystemClock.elapsedRealtime()
        try { Shizuku.bindUserService(args, conn) } catch (_: Exception) { bindingSince = 0 }
    }

    private fun startIfStopped() {
        val s = svc ?: return
        try { if (s.status().startsWith("Brücke gestoppt")) s.start(appDir) } catch (_: Exception) { }
    }

    /** Schnellziele an die Brücke geben – beim Verbinden und nach jeder Änderung. */
    fun sendZiele(ctx: Context) {
        val s = svc ?: return
        for (i in 1..Ziele.NAMEN.size) try { s.ziel(i, Ziele.ziel(ctx, i)) } catch (_: Exception) { }
    }

    fun status(): String? = try { svc?.status() } catch (_: Exception) { svc = null; null }
    fun start(): String = try { svc?.start(appDir) ?: "noch nicht verbunden" } catch (e: Exception) { "Fehler: ${e.message}" }
    fun stop() { try { svc?.stop() } catch (_: Exception) { } }

    fun destroy() {
        try { Shizuku.unbindUserService(args, conn, true) } catch (_: Exception) { }
        svc = null; bindingSince = 0
    }
}
