package com.molloy.navi
/** Nur Testzweig: Startwache und Kurzlink im Emulator. */
object LinkProbe { @JvmStatic fun main(a: Array<String>) {
    val d = a[0]; var own = 0L
    fun go(u: String) { own = System.currentTimeMillis(); println(ProcessBuilder("am","start","--display",d,"-f","0x10008000","-a","android.intent.action.VIEW","-d",u,"-p",MapsLink.PKG).redirectErrorStream(true).start().inputStream.bufferedReader().readText()) }
    val w = StartWatch { i, p -> val t = System.currentTimeMillis(); val u = if (t - own < 4000) null else i.dataString?.let { MapsLink.direct(it, p) }
        println("START ziel=$p ${MapsLink.shape(i.dataString)} abgefangen=${u != null}")
        if (u != null) { own = t; Thread { val x = if (MapsLink.isShort(u)) MapsLink.expand(u) else u; println("AUFGELOEST ${x?.take(90)}"); if (x != null) go(x) }.start() }
        u == null }
    w.on(); println("WACHE AN"); Thread.sleep(40_000); w.off(); println("WACHE AUS"); System.exit(0)
} }
