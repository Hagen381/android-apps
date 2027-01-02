package com.molloy.vigo

/** Warnung eines Manometers: Startwert, Schrittweite, Grenzen; [below] = warnt beim Unterschreiten, [abs] = ± */
class AlarmDef(val limit: Float, val step: Float, val lo: Float, val hi: Float, val below: Boolean = false, val abs: Boolean = false)

/** Alles, was über einen Messwert bekannt ist – eine Stelle für Telemetrie, Tacho und Detailseite. */
class GaugeDef(
    val key: String, val title: String, val unit: String, val dec: Int,
    val min: Float, val max: Float, val step: Float, val sub: Int,
    val zones: List<Zone> = emptyList(), val div: Float = 1f, val labelDec: Int = 0, val labels: List<String>? = null,
    val mul: Float = 1f, val info: String, val related: List<String>, val alarm: AlarmDef? = null,
    /** Skala mit ungleichen Schritten; [max] ist dann der letzte Wert. */
    val marks: Marks? = null,
) {
    fun f(v: Float) = marks?.f(v) ?: ((v - min) / (max - min)).coerceIn(0f, 1f)
    fun dial(x: Float, y: Float, r: Float, fs: Float, rt: Float, bezel: Float, step: Float = this.step, sub: Int = this.sub) =
        Dial(x, y, r, min, max, step, sub, zones, labels, div, labelDec, fs = fs, rt = rt, bezel = bezel, marks = marks)
}

/**
 * Angaben mit „laut Handbuch“ stammen aus dem Hilux-Werkstatthandbuch (1KD-FTV, DR201E, Datenliste).
 * Alle anderen Farbgrenzen sind Platzhalter, bis echte Werte vom Auto vorliegen.
 */
object Gauges {
    /** Momentanverbrauch: bis 10 l/100 km die halbe Skala, darüber gröber bis 50 (Wunsch Hagen 02.01.2027). Mehr zeigt den Anschlag. */
    val CONS = Marks(0f, 5f, 10f, 30f, 50f)
    private val g = Dc.GREEN; private val y = Dc.YELLOW; private val r = Dc.RED
    private const val PH = "Die Farbgrenzen sind noch Platzhalter."

    private fun zyl(n: Int) = GaugeDef("zyl$n", "ZYLINDER $n", "mm³", 1, -6f, 6f, 3f, 3,
        listOf(Zone(-99f, -4.9f, r), Zone(-4.9f, -3f, y), Zone(-3f, 3.001f, g), Zone(3.001f, 4.901f, y), Zone(4.901f, 99f, r)),
        labels = listOf("−6", "−3", "0", "+3", "+6"),
        info = "So viel Diesel gleicht das Steuergerät an dieser Düse aus. Laut Handbuch im Leerlauf üblich: bis ±3,0. Über ±4,9 ist die Einspritzdüse zu prüfen.",
        related = (1..4).filter { it != n }.map { "zyl$it" } + "inj", alarm = AlarmDef(4.9f, 0.1f, 2f, 6f, abs = true))

    val all: List<GaugeDef> = listOf(
        GaugeDef("boost", "LADEDRUCK", "bar", 2, 0f, 1.6f, 0.4f, 4, listOf(Zone(0f, 1.2f, g), Zone(1.2f, 1.4f, y), Zone(1.4f, 9f, r)), labelDec = 1,
            info = "Druck, den der Turbo aufbaut. Laut Handbuch ohne Last: im Leerlauf etwa 0, bei 3000 U/min 0,1 bis 0,35 bar. $PH",
            related = listOf("pedal", "rpm", "vnt", "maf"), alarm = AlarmDef(1.4f, 0.05f, 0.5f, 1.6f)),
        GaugeDef("cool", "KÜHLMITTEL", "°C", 0, 40f, 130f, 15f, 3, listOf(Zone(75f, 95f, g), Zone(95f, 105f, y), Zone(105f, 999f, r)),
            info = "Laut Handbuch bei warmem Motor 75 bis 90 °C. Steigt es weiter: Klima aus, Last wegnehmen, bei Rot anhalten und abkühlen lassen. Gelb und Rot sind Platzhalter.",
            related = listOf("iat", "load", "rpm", "atf"), alarm = AlarmDef(105f, 1f, 80f, 125f)),
        GaugeDef("atf", "GETRIEBEÖL", "°C", 0, 40f, 140f, 20f, 4, listOf(Zone(60f, 100f, g), Zone(100f, 120f, y), Zone(120f, 999f, r)),
            info = "Temperatur im Automatikgetriebe, steigt vor allem am Berg und mit Anhänger. Auf deiner ersten aufgezeichneten Fahrt waren es 45 bis 76 °C. $PH",
            related = listOf("cool", "load", "rpm"), alarm = AlarmDef(120f, 1f, 80f, 140f)),
        GaugeDef("rail", "RAILDRUCK", "bar", 0, 0f, 1800f, 300f, 3,
            info = "Druck in der Einspritzleitung. Laut Handbuch im Leerlauf 300 bis 400 bar, bei 3000 U/min ohne Last 500 bis 700 bar. Wichtig ist, dass Soll und Ist dicht beieinander liegen.",
            related = listOf("railSoll", "inj", "rpm", "load")),
        GaugeDef("bat", "BATTERIE", "Volt", 1, 10f, 16f, 1f, 2, listOf(Zone(0f, 11.8f, r), Zone(11.8f, 12.2f, y), Zone(12.2f, 14.8f, g), Zone(14.8f, 15.2f, y), Zone(15.2f, 99f, r)),
            info = "Bei stehendem Motor sind etwa 12,2 bis 12,8 V normal, bei laufendem Motor waren es auf deiner ersten Fahrt 13,2 bis 13,9 V. Bleibt sie während der Fahrt unter 13 V, lädt die Lichtmaschine nicht richtig. $PH",
            related = listOf("alt", "rpm"), alarm = AlarmDef(11.8f, 0.1f, 11f, 13.5f, below = true)),
        GaugeDef("load", "MOTORLAST", "%", 0, 0f, 100f, 20f, 4, info = "Wie stark der Motor gerade arbeitet. Laut Handbuch im Leerlauf 11 bis 16 %, bei 2500 U/min ohne Last 13 bis 19 %.",
            related = listOf("pedal", "rpm", "boost", "cons")),
        GaugeDef("inj", "EINSPRITZMENGE", "mm³", 1, 0f, 100f, 20f, 4, info = "Diesel je Einspritzung. Laut Handbuch im Leerlauf 5 bis 12 mm³. Daraus und aus der Drehzahl wird der Verbrauch berechnet.",
            related = listOf("cons", "rpm", "rail", "load")),
        GaugeDef("maf", "LUFTMASSE", "g/s", 0, 0f, 140f, 20f, 4, info = "Angesaugte Luft. Laut Handbuch im Leerlauf 5 bis 12 g/s, bei 2000 U/min ohne Last 28 bis 46 g/s. Dauerhaft weniger kann auf einen verschmutzten Luftfilter hinweisen.",
            related = listOf("boost", "rpm", "iat", "load")),
        GaugeDef("iat", "ANSAUGLUFT", "°C", 0, 0f, 100f, 20f, 4, listOf(Zone(0f, 60f, g), Zone(60f, 75f, y), Zone(75f, 999f, r)),
            info = "Temperatur der Luft am Ansaugrohr. Heiße Luft kostet Leistung. $PH", related = listOf("cool", "boost", "maf"), alarm = AlarmDef(75f, 1f, 40f, 100f)),
        GaugeDef("pedal", "GASPEDAL", "%", 0, 0f, 100f, 20f, 4, info = "Stellung des Gaspedals. Losgelassen sind es 0 %. Ganz durchgetreten sind es 100 %. Der Sensor selbst meldet dabei 16 und 71 %, das Radio rechnet um.", related = listOf("load", "boost", "rpm")),
        GaugeDef("fuelT", "DIESELTEMPERATUR", "°C", 0, 0f, 100f, 20f, 4, info = "Temperatur des Diesels an der Hochdruckpumpe. Auf deiner ersten aufgezeichneten Fahrt waren es 42 bis 56 °C.", related = listOf("cool", "rail", "inj")),
        GaugeDef("vnt", "TURBOSTEUERUNG", "%", 0, 0f, 100f, 20f, 4, info = "Stellung der verstellbaren Turboschaufeln. Sie arbeitet laut Handbuch im ganzen Bereich von 0 bis 100 %, eine feste Grenze gibt es nicht.", related = listOf("boost", "rpm", "pedal")),
        GaugeDef("alt", "LICHTMASCHINE", "%", 0, 0f, 100f, 20f, 4, listOf(Zone(0f, 85f, g), Zone(85f, 101f, y)),
            info = "Auslastung der Lichtmaschine. Laut Handbuch ohne große Verbraucher 20 bis 60 %, mit vielen Verbrauchern bis 100 %. $PH", related = listOf("bat", "rpm")),
        zyl(1), zyl(2), zyl(3), zyl(4),
        GaugeDef("rpm", "DREHZAHL", "U/min", 0, 0f, 5000f, 1000f, 10, listOf(Zone(4300f, 5000f, r)), div = 1000f,
            info = "Laut Handbuch im Leerlauf 700 bis 800 U/min. Der rote Bereich ist noch ein Platzhalter.", related = listOf("cons", "load", "boost"), alarm = AlarmDef(4300f, 100f, 2000f, 5000f)),
        GaugeDef("cons", "VERBRAUCH", "l/100 km", 1, 0f, 50f, 5f, 5, listOf(Zone(0f, 10f, g), Zone(10f, 40f, y), Zone(40f, 999f, r)), marks = CONS, info = "Wird aus Einspritzmenge, Drehzahl und Tempo berechnet. Bis 10 l ist die Skala feiner geteilt, beim Beschleunigen sind kurz 30 bis 50 l normal. Der Abgleich mit deinen echten Tankfüllungen steht noch aus.",
            related = listOf("inj", "load", "rpm", "tank")),
        GaugeDef("lph", "VERBRAUCH JE STUNDE", "l/h", 1, 0f, 40f, 10f, 5, info = "Diesel je Stunde, berechnet aus Einspritzmenge und Drehzahl. Das gilt auch im Stand: Im Leerlauf waren es bei deinem Vigo etwa 1,1 l/h.",
            related = listOf("cons", "inj", "rpm", "load")),
        GaugeDef("ac", "KLIMAANLAGE", "%", 0, 0f, 100f, 20f, 4, info = "So viel von den letzten zwei Minuten lief der Kompressor. Viel heißt: Die Klima muss stark kühlen. Auf deinen Fahrten am 2. Januar waren es anfangs 73 %, später meist 45 bis 55 %.",
            related = listOf("acL", "lph", "load", "rpm")),
        GaugeDef("acL", "KLIMA-VERBRAUCH", "l/h", 2, 0f, 0.8f, 0.2f, 4, labelDec = 1, info = "Geschätzt: Im Leerlauf braucht der Motor 0,62 l/h mehr, solange der Kompressor läuft. Das wird mit seinem Zeitanteil malgenommen. Unterwegs kann es abweichen.",
            related = listOf("ac", "lph", "load", "rpm")),
        GaugeDef("kmh", "TEMPO VOM AUTO", "km/h", 0, 0f, 180f, 20f, 4, info = "Geschwindigkeit aus dem Motorsteuergerät. Der Tacho nutzt denselben Wert und springt nur ohne ihn auf GPS um.",
            related = listOf("rpm", "cons", "pedal")),
        GaugeDef("tank", "TANK", "%", 0, 0f, 4f, 1f, 2, listOf(Zone(0f, 0.5f, r)), labels = listOf("E", "¼", "½", "¾", "F"), mul = 25f,
            info = "Wird aus dem Verbrauch seit dem Volltanken berechnet. Einen Füllstand gibt das Motorsteuergerät nach bisherigem Stand nicht aus.", related = listOf("cons"),
            alarm = AlarmDef(0.6f, 0.2f, 0.2f, 2f, below = true)),
        // Zahlen aus der unteren Leiste des Tachos
        GaugeDef("avg", "Ø FAHRT", "l/100 km", 1, 0f, 20f, 5f, 5, info = "Durchschnittsverbrauch seit dem Start dieser Fahrt.", related = listOf("cons", "avgTank", "used", "cost")),
        GaugeDef("avgTank", "Ø SEIT TANKEN", "l/100 km", 1, 0f, 20f, 5f, 5, info = "Durchschnittsverbrauch seit dem letzten Tanken, gemessen über OBD. Je länger die Strecke, desto genauer.", related = listOf("cons", "avg", "tank")),
        GaugeDef("used", "VERBRAUCHT", "l", 1, 0f, 20f, 5f, 5, info = "So viel Diesel hat der Motor auf dieser Fahrt verbraucht.", related = listOf("cost", "avg", "cons")),
        GaugeDef("cost", "SPRITKOSTEN", "THB", 0, 0f, 600f, 100f, 4, info = "Verbrauchte Liter mal Dieselpreis. Gerechnet wird mit dem Literpreis deiner letzten Tankung.", related = listOf("used", "avg", "avgTank")),
        GaugeDef("slope", "STEIGUNG", "%", 0, -30f, 30f, 10f, 2, info = "Aus Strecke und Höhe der letzten 80 m berechnet, am genauesten mit dem Luftdruck vom Handy. Das Bild ist doppelt so steil gezeichnet.", related = emptyList()),
        GaugeDef("height", "HÖHE", "m", 0, 0f, 1000f, 200f, 4, info = "Höhe über dem Meer vom Handy. Das Radio-GPS allein ist deutlich ungenauer.", related = emptyList()),
        GaugeDef("speed", "TEMPO", "km/h", 0, 0f, 180f, 20f, 4, info = "", related = emptyList(), alarm = AlarmDef(120f, 5f, 30f, 160f)),
    )
    private val byKey = all.associateBy { it.key }
    /** Farbbereich eines Werts. Bei laufendem Motor ist eine Spannung unter 13 V nicht mehr „normal“. */
    fun colorOf(key: String, d: Dial, v: Float): Int { val z = d.colorOf(v); return if (key == "bat" && z == g && v < 13f && Obd.get("rpm") > 500f) y else z }
    fun of(key: String): GaugeDef = byKey.getValue(key)
    /** Vom GPS: diese Seiten liegen im Tacho, damit die Messung weiterläuft. */
    val gps = setOf("speed", "slope", "height")
    /** Reihenfolge beim Blättern. */
    val pages = all.filter { it.key !in gps }
}
