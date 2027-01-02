package com.molloy.navi
/** Nur Testzweig: Startwache im Emulator. */
object LinkProbe { @JvmStatic fun main(a: Array<String>) {
    val d = a[0]; var own = 0L
    val w = StartWatch { i, p -> val t = System.currentTimeMillis(); val u = if (t - own < 2000) null else i.dataString?.let { MapsLink.direct(it, p) }
        println("START ziel=$p act=${i.action} dat=${i.dataString} abgefangen=${u != null}")
        if (u != null) { own = t; Thread { println(ProcessBuilder("am","start","--display",d,"-f","0x10008000","-a","android.intent.action.VIEW","-d",u,"-p",MapsLink.PKG).redirectErrorStream(true).start().inputStream.bufferedReader().readText()) }.start() }
        u == null }
    w.on(); println("WACHE AN"); Thread.sleep(75_000); w.off(); println("WACHE AUS"); System.exit(0)
} }
