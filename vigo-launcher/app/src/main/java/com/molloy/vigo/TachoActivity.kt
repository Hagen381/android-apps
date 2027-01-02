package com.molloy.vigo

import android.app.Activity
import android.content.Context
import android.graphics.*
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.FrameLayout
import android.widget.TextView
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.*

/**
 * Tacho im Stil „Lichtbogen“ (L3): Tempo vom GPS (Handy vor Radio), Navi-Hinweis aus Google Maps über die Brücke,
 * Steigung und Höhe. Drehzahl, Tank und Verbrauch kommen aus [Obd] – bis zum Adapter nur Beispielwerte.
 */
class TachoActivity : Activity() {
    private lateinit var page: TachoPage
    private lateinit var gpsTx: TextView
    private val log = SpeedLog.now
    private lateinit var root: FrameLayout
    // GPS-Seiten (Tempo, Steigung, Höhe) liegen in derselben Activity, damit das GPS weiterläuft
    private val sub = HashMap<String, Pair<DetailUi, DetailPage>>()
    private var shownPage: DetailPage? = null
    private val h = Handler(Looper.getMainLooper())
    private val pool = Executors.newSingleThreadExecutor()
    private val gps by lazy { GpsFeed(this) { fromGps() } }

    private var navIconKey = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        page = TachoPage(this)
        root = pageRoot(page)
        place(root, whiteHome(), 24, 12, 60, 46)
        placeTabs(root, 0)
        // Button: Tippen sucht das Handy-GPS neu und gibt ihm Vorrang
        gpsTx = flatButton("suche GPS …") { refreshGps() }.apply { textSize = 15f; ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(dp(8), 0, dp(8), 0) }
        place(root, gpsTx, 762, 12, 292, 46)
        placeBadge(root)
        page.placeTaps(this, root, "speed") { if (it == "nav") startActivity(android.content.Intent(this, NaviActivity::class.java).putExtra(NaviActivity.EXTRA_MIRROR, true)) else openAny(it) }
        page.trip = log.meters
        setContentView(root)
    }

    private fun openAny(key: String) { if (key == "tank" || key == "avgTank") startActivity(android.content.Intent(this, TankActivity::class.java)) else if (key in Gauges.gps) showGps(key) else openDetail(key) }
    private fun showGps(key: String) {
        val (u, p) = sub.getOrPut(key) {
            val p = DetailPage(this, Gauges.of(key))
            val u = DetailUi(this, p) { hideGps() }
            if (key == "speed") place(u.root, plateButton("Fahrt neu starten") { log.reset(); page.trip = 0.0; p.refresh() }, 834, 12, 220, 46)
            u to p
        }
        shownPage = p; gps.fill(p); p.refresh(); setContentView(u.root)
    }
    private fun hideGps() { shownPage = null; setContentView(root) }
    @Deprecated("") override fun onBackPressed() { if (shownPage != null) hideGps() else @Suppress("DEPRECATION") super.onBackPressed() }
    /** Neue Ortung: alles an die Seite weitergeben. */
    private fun fromGps() {
        page.heading = gps.heading; setSpeed(gps.speed); page.trip = log.meters
        page.alt = gps.altText; page.slope = gps.slopeText; page.value("slope", gps.slopePct.toFloat())
    }
    private fun setSpeed(v: Float) { page.value("speed", v); shownPage?.takeIf { it.def.key == "speed" }?.value("speed", v) }

    /** GPS-Button: Abfrage neu starten, Handy neu suchen, Radio-GPS 5 s zurückhalten. */
    private fun refreshGps() { gps.research(); gpsTx.text = "suche Handy-GPS …"; gpsTx.setTextColor(Dc.WHITE) }

    override fun onResume() {
        super.onResume()
        gps.start()
        h.post(tick)
    }

    override fun onPause() {
        super.onPause()
        gps.stop(); page.play = false
        h.removeCallbacks(tick)
    }

    /** Jede Sekunde: GPS-Zustand, alle 2 s Navi-Hinweis vom Handy holen. */
    private var n = 0
    private val tick = object : Runnable {
        override fun run() {
            gpsTx.text = gps.status(); gpsTx.setTextColor(if (gps.ok()) Dc.WHITE else Dc.DIM)
            setSpeed(gps.speed)
            page.refreshObd()
            page.play = gps.speed > 1f || Obd.get("rpm") > 0f
            shownPage?.let { gps.fill(it); it.refresh() }
            page.trip = log.meters; Weather.askIfOld(this@TachoActivity) { }
            if (n++ % 2 == 0) askNav()
            h.postDelayed(this, 1000)
        }
    }

    // ---------- Navi-Hinweis ----------

    private fun askNav() = pool.execute {
        var reply: String? = null
        // Zuerst der Benachrichtigungs-Leser in Vigo-Connector (mit Abbiegepfeil), sonst die Brücke (nur Text)
        for (port in intArrayOf(27186, 27185)) {
            try {
                DatagramSocket().use { s ->
                    s.broadcast = true; s.soTimeout = 1000
                    val q = "VIGONAVI-NAV?".toByteArray()
                    for (a in LightLink.targets(this)) try { s.send(DatagramPacket(q, q.size, a, port)) } catch (_: Exception) { }
                    val buf = ByteArray(60_000); val pk = DatagramPacket(buf, buf.size)
                    s.receive(pk); reply = String(pk.data, 0, pk.length, Charsets.UTF_8)
                }
            } catch (_: Exception) { }
            if (reply != null) break
        }
        h.post { showNav(reply) }
    }

    private fun showNav(r: String?) {
        if (r == null || !r.startsWith("VIGONAVI-NAV\t")) {
            navIconKey = ""
            page.nav(null, if (r == null) "Handy nicht erreichbar" else "Keine Navigation",
                if (r == null) "Vigo-Connector auf dem Handy an?" else "Ziel in Maps auf dem Handy starten", "–", "")
            return
        }
        val f = r.split('\t')
        val title = f.getOrElse(1) { "" }; val text = f.getOrElse(2) { "" }; val sub = f.getOrElse(3) { "" }; val ic = f.getOrElse(4) { "" }
        // Ankunftszeit: erste Uhrzeit in den Feldern; der Rest des Untertitels als Zusatz (Dauer, Strecke)
        val eta = Regex("""\b(\d{1,2}:\d{2})\b""").find("$sub · $text · $title")?.groupValues?.get(1)
        if (ic.isEmpty()) { navIconKey = ""; navBmp = null }
        else if (ic.hashCode().toString() != navIconKey) {
            navIconKey = ic.hashCode().toString()
            navBmp = try { android.util.Base64.decode(ic, android.util.Base64.DEFAULT).let { BitmapFactory.decodeByteArray(it, 0, it.size) } } catch (_: Exception) { null }
        }
        page.nav(navBmp, title, text, eta ?: "–", sub)
    }
    private var navBmp: Bitmap? = null
}

/** Der gezeichnete Tacho: Tempo in der Mitte, Drehzahl und Verbrauch als Bogen und Uhr, Tankuhr, Navigation, Fahrtwerte. */
class TachoPage(ctx: Context) : RingPage(ctx) {
    override val frameMs = 40L
    override val scale = Scale(0f, 180f, 20f, 4, zones = listOf(Zone(0f, 90f, Dc.GREEN), Zone(90f, 120f, Dc.YELLOW), Zone(120f, 180f, Dc.RED)))
    override val hubR = 99f
    override val dialFs = 18f
    override val dialLr = 0.66f
    private val arcRpm = Bogen(cy, 128f, 232f, 44) { Rc.rpm(it) }
    private val arcCons = Bogen(cy, 52f, -52f, 44, 16) { Rc.cons(it) }
    private val rpmU = uhr(238f, 186f, 90f, Scale(0f, 5000f, 1000f, 4, 1000f, 4300f, zones = LedPainter.RPM))
    private val tankU = uhr(224f, 391f, 70f, Scale(0f, 4f, 1f, 2, low = 0.5f, labels = listOf("E", "", "½", "", "F"), zones = Gauges.of("tank").zones), 14f)
    private val consU = uhr(1056f, 391f, 70f, Scale(0f, 50f, 5f, 5, red = 40f, marks = Gauges.CONS, zones = Gauges.of("cons").zones))
    private val tempo = ChromeDigits(ctx, 84f, Rc.M)
    private val num = ChromeDigits(ctx, 36f, Rc.GRU); private val num2 = ChromeDigits(ctx, 36f, Rc.GEL)
    private val art = SlopeArt()
    private val tb = TankLive(ctx)
    private val hRpm = Recent(); private val hCons = Recent()
    var heading = -1f
    var trip = 0.0
    var slope = "0 %"
    var alt = "– m"
    /** Außentemperatur vom Wetterdienst. */
    var temp: () -> Int? = { Weather.now() }
    private var icon: Bitmap? = null
    private var title = "Keine Navigation"; private var text = ""; private var eta = "–"; private var etaSub = ""
    private val arrow = ctx.getDrawable(R.drawable.ic_nav)!!.mutate()
    // Maps liefert den Pfeil meist weiß auf durchsichtig → in der Leitfarbe zeigen; ein Bild mit Hintergrund bleibt, wie es ist
    private val ip = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val tint = PorterDuffColorFilter(Rc.mix(Rc.M, Color.WHITE, 0.25f), PorterDuff.Mode.MULTIPLY)
    private val ir = RectF(1132f, 120f, 1232f, 220f)

    fun nav(b: Bitmap?, t: String, x: String, e: String, s: String) {
        icon = b; title = t; text = x; eta = e; etaSub = s
        ip.colorFilter = if (b != null && Color.alpha(b.getPixel(0, 0)) < 40) tint else null
        invalidate()
    }
    fun refreshObd() { for (k in listOf("rpm", "tank", "cons", "avg", "avgTank", "cool")) { val x = tb.value(k) ?: Obd.get(k); value(k, x); Alarms.check(context, Gauges.of(k), x, tb.real(k)) }; if (tb.changed()) redrawBase() else invalidate() }
    fun direction() = directionText(heading)

    override val taps = listOf(Tap("ac", "Klimaanlage", 496, 652, 288, 62), Tap("rpm", "Drehzahl", 30, 82, 310, 202), Tap("tank", "Tank", 30, 308, 266, 160), Tap("cons", "Verbrauch", 984, 308, 266, 160), Tap("nav", "Navigation", 930, 82, 320, 202)) +
        listOf("avg", "cool", "", "speed").withIndex().filter { it.value.isNotEmpty() }.map { (i, k) -> Tap(k, k, 32, 494 + i * 50, 290, 48) } +
        listOf("avgTank", "height", "slope").mapIndexed { i, k -> Tap(k, k, 958, if (i == 2) 644 else 494 + i * 50, 290, 48) }

    override fun drawHub(c: Canvas) { dp.text(c, "km/h ›", 640f, cy + 62f, 20f, Rc.SUB) }
    override fun drawBase(c: Canvas) {
        ground(c); hint(c)
        tafel(c, -1, 76f, 290f, Rc.GRU, "Drehzahl"); tafel(c, -1, 302f, 480f, Rc.M, "Tank"); tafel(c, -1, 492f, 706f, Rc.GREY, "")
        tafel(c, 1, 76f, 290f, Rc.M, "Navigation"); tafel(c, 1, 302f, 480f, Rc.GEL, "Verbrauch"); tafel(c, 1, 492f, 706f, Rc.GREY, "")
        arcRpm.base(c); arcCons.base(c); rpmU.face(c); tankU.face(c); consU.face(c)
        dp.text(c, "U/min", 92f, 223f, 18f, Rc.SUB); dp.text(c, "km Reichweite", 92f, 425f, 16f, Rc.SUB); dp.text(c, "l/100 km", 1188f, 425f, 17f, Rc.SUB)
        listOf("Ø Fahrt", "Kühlmittel", "", "Strecke").forEachIndexed { i, s -> if (i == 2) dp.text(c, "Außentemperatur", 44f, 626f, 20f, Rc.SUB, Paint.Align.LEFT) else rowTitle(c, s, 44f, 526f + i * 50); if (i > 0) rowLine(c, 44f, 306f, 493f + i * 50) }
        listOf("Seit Tanken", "Höhe", "", "Steigung").forEachIndexed { i, s -> if (i == 2) dp.text(c, "Richtung", 976f, 626f, 20f, Rc.SUB, Paint.Align.LEFT) else rowTitle(c, s, 976f, 526f + i * 50); if (i > 0) rowLine(c, 976f, 1236f, 493f + i * 50) }
    }

    override fun drawLive(c: Canvas) {
        val demo = demoCol(); val t = now
        val rpm = v("rpm"); val cons = v("cons"); val speed = v("speed"); hRpm.add(t, rpm); hCons.add(t, cons)
        mitte(c, speed, speed / 130f, rpm / 3500f)
        tempo.draw(c, "${speed.roundToInt()}", 636f, cy + 30f, maxW = 168f)
        arcRpm.live(c, rpm / 5000f, hRpm.peak(t, 5000) / 5000f, glow); arcCons.live(c, Gauges.CONS.f(cons), Float.NaN, glow)
        gaenge(c, 104f)
        rpmU.live(c, rpm, Rc.GRU); num.draw(c, dp.tens(rpm), 90f, 196f, tint = demo(), maxW = 94f)
        tankU.live(c, v("tank"), if (v("tank") <= 0.5f) Rc.HOT else Rc.M); num.draw(c, tb.range ?: if (Obd.live) "–" else "540", 92f, 400f, tint = demo(tb.real("tank")), maxW = 110f)
        consU.live(c, cons, Rc.GEL); num2.draw(c, dp.num(cons, 1), 1188f, 400f, tint = demo(), maxW = 104f)
        // Navigation
        val b = icon
        if (b != null) c.drawBitmap(b, null, ir, ip) else { arrow.setTint(Dc.DIM); arrow.setBounds(1142, 130, 1222, 210); arrow.draw(c) }
        if (title.length <= 10) led.num(c, title, 1020f, 158f, 34f, maxW = 200f) else dp.text(c, title, 1026f, 156f, 24f, Dc.WHITE, maxW = 196f)
        dp.center2(c, text, 1026f, 188f, 18f, Rc.SUB, 196f)
        dp.text(c, "Ankunft $eta", 1236f, 250f, 24f, Dc.WHITE, Paint.Align.RIGHT); dp.text(c, etaSub, 1236f, 276f, 18f, Rc.SUB, Paint.Align.RIGHT, maxW = 262f)
        // Fahrt, Tank, Strecke
        rowVal(c, dp.num(v("avg"), 1), "l/100", 306f, 527f, demo); rowVal(c, dp.num(v("cool"), 0), "°C", 306f, 577f, if (!Obd.live) demo else if (v("cool") > 105f) 0xFFFF6A5A.toInt() else if (v("cool") > 100f) Rc.GEL else Dc.WHITE); rowVal(c, temp()?.toString() ?: "–", "°C", 306f, 627f, Dc.WHITE); rowVal(c, dp.num((trip / 1000).toFloat(), 1), "km", 306f, 677f, Dc.WHITE)
        rowVal(c, dp.num(v("avgTank"), 1), "l/100", 1236f, 527f, demoCol(tb.real("avgTank"))); rowVal(c, alt.removeSuffix(" m"), "m", 1236f, 577f, Dc.WHITE)
        dp.text(c, direction(), 1236f, 627f, 22f, Dc.WHITE, Paint.Align.RIGHT); rowVal(c, slope.removeSuffix(" %"), "%", 1236f, 677f, Dc.WHITE)
        art.draw(c, 876f, 644f, 90f, 54f, v("slope"), 64f)
        val sp = Gauges.of("speed")
        if (Alarms.image(context, sp) && Alarms.active(context, sp, speed)) {
            dp.box(c, 470f, 652f, 340f, 44f, 0xFFD8141C.toInt(), 0xFF96090F.toInt(), Dc.WHITE)
            dp.text(c, "Tempo über ${Alarms.limit(context, sp).roundToInt()} km/h", 640f, 682f, 23f, Dc.WHITE)
        } else klima(c)
    }
}
