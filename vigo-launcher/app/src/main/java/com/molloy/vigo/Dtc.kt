package com.molloy.vigo

/** Ein Fehlercode: [blink] = Blinkcode der Motorlampe, [lamp] = Lampe leuchtet, [stored] = wird gespeichert, [page] = Handbuchseite. */
class Dtc(val code: String, val blink: String, val title: String, val causes: List<String>, val safe: String = "", val until: String = "",
          val page: String, val lamp: Boolean = true, val stored: Boolean = true)

/**
 * Fehlercodes des 1KD-FTV aus dem Hilux-Werkstatthandbuch (DR201E, Okt. 2010, S. 05-53 bis 05-55 und 05-61 bis 05-65),
 * ins Deutsche übertragen. Codes, die dort nur für den 2KD-FTV gelten, fehlen absichtlich.
 */
object Dtcs {
    private const val ECM = "Motorsteuergerät"
    private const val IGN = "bis die Zündung ausgeschaltet wird"
    private const val OK = "bis das Signal wieder in Ordnung ist"
    private const val POWER = "Motorleistung wird begrenzt"
    private const val STOP = "Motor wird abgestellt"
    private const val FIX = "Steuergerät rechnet mit festem Ersatzwert"
    private fun wire(s: String) = "Kabel oder Stecker $s (Unterbrechung oder Kurzschluss)"
    private const val PEDAL = "Gaspedalsensor"
    private val pedalEnd = listOf("Gaspedal", "Gaspedalarm verbogen", ECM)

    private val iat2 = listOf(wire("des Temperatursensors am Ansaugrohr"), "Temperatursensor am Ansaugrohr", ECM)
    private val maf = listOf(wire("des Luftmassenmessers"), "Luftmassenmesser", ECM)
    private val map = listOf(wire("des Ladedrucksensors"), "Ladedrucksensor", "Turbolader", "AGR-Ventil", ECM)
    private val iat = listOf(wire("des Ansaugluftsensors"), "Ansaugluftsensor (im Luftmassenmesser)", ECM)
    private val ect = listOf(wire("des Kühlmittelsensors"), "Kühlmittelsensor", ECM)
    private val fuelT = listOf(wire("des Dieseltemperatursensors"), "Dieseltemperatursensor", ECM)
    private val rail = listOf(wire("des Raildrucksensors"), "Raildrucksensor", ECM)
    private val clog = "Abgas- oder Ansauganlage verändert oder verstopft"

    val all: List<Dtc> = listOf(
        Dtc("P0045", "34", "Ladedruckregelung: Stromkreis unterbrochen", listOf("Ansteuerung des Turbo-Stellmotors", wire("der Ansteuerung"), "Turbolader", ECM), POWER, IGN, "05-66"),
        Dtc("P0087", "49", "Raildruck zu niedrig", rail, POWER, IGN, "05-70"),
        Dtc("P0088", "78", "Raildruck zu hoch", listOf("Hochdruckpumpe (Saugsteuerventil)", "Druckbegrenzer", "Kurzschluss am Saugsteuerventil", ECM), POWER, IGN, "05-78"),
        Dtc("P0093", "78", "Großes Leck im Kraftstoffsystem", listOf("Leitung zwischen Hochdruckpumpe und Rail", "Leitungen zwischen Rail und Einspritzdüsen", "Hochdruckpumpe", "Rail", "Einspritzdüsen", "Druckbegrenzer",
            wire("des Düsentreibers EDU (dann auch P0200)"), wire("der Einspritzdüsen"), "Düsentreiber EDU (dann auch P0200)", ECM), "Leistung wird 1 Minute begrenzt, dann geht der Motor aus", IGN, "05-84"),
        Dtc("P0095", "23", "Temperatursensor am Ansaugrohr: Stromkreis", iat2, FIX, OK, "05-89", lamp = false),
        Dtc("P0097", "23", "Temperatursensor am Ansaugrohr: Signal zu niedrig", iat2, FIX, OK, "05-89", lamp = false),
        Dtc("P0098", "23", "Temperatursensor am Ansaugrohr: Signal zu hoch", iat2, FIX, OK, "05-89", lamp = false),
        Dtc("P0100", "31", "Luftmassenmesser: Stromkreis", maf, "AGR-Ventil bleibt auf fester Öffnung", OK, "05-93"),
        Dtc("P0102", "31", "Luftmassenmesser: Signal zu niedrig", maf, "AGR-Ventil bleibt auf fester Öffnung", OK, "05-93"),
        Dtc("P0103", "31", "Luftmassenmesser: Signal zu hoch", maf, "AGR-Ventil bleibt auf fester Öffnung", OK, "05-93"),
        Dtc("P0105", "35", "Ladedrucksensor: Stromkreis", map, "Ladedruck wird mit festem Ersatzwert gerechnet", OK, "05-101"),
        Dtc("P0107", "35", "Ladedrucksensor: Signal zu niedrig", map, "Ladedruck wird mit festem Ersatzwert gerechnet", OK, "05-101"),
        Dtc("P0108", "35", "Ladedrucksensor: Signal zu hoch", map, "Ladedruck wird mit festem Ersatzwert gerechnet", OK, "05-101"),
        Dtc("P0110", "24", "Ansauglufttemperatur: Stromkreis", iat, FIX, OK, "05-107", lamp = false),
        Dtc("P0112", "24", "Ansauglufttemperatur: Signal zu niedrig", iat, FIX, OK, "05-107", lamp = false),
        Dtc("P0113", "24", "Ansauglufttemperatur: Signal zu hoch", iat, FIX, OK, "05-107", lamp = false),
        Dtc("P0115", "22", "Kühlmitteltemperatur: Stromkreis", ect, FIX, OK, "05-114"),
        Dtc("P0117", "22", "Kühlmitteltemperatur: Signal zu niedrig", ect, FIX, OK, "05-114"),
        Dtc("P0118", "22", "Kühlmitteltemperatur: Signal zu hoch", ect, FIX, OK, "05-114"),
        Dtc("P0120", "41", "Drosselklappensensor: Stromkreis", listOf(wire("des Drosselklappensensors"), "Drosselklappensensor", ECM), POWER, IGN, "05-120"),
        Dtc("P0122", "41", "Drosselklappensensor: Signal zu niedrig", listOf("Drosselklappensensor", wire("der Signalleitung VLU"), "Versorgungsleitung VC unterbrochen", ECM), POWER, IGN, "05-120"),
        Dtc("P0123", "41", "Drosselklappensensor: Signal zu hoch", listOf("Drosselklappensensor", "Masseleitung E2 unterbrochen", "Leitungen VC und VTA haben Kurzschluss miteinander", ECM), POWER, IGN, "05-120"),
        Dtc("P0168", "39", "Dieseltemperatur zu hoch", listOf("Dieseltemperatursensor"), POWER, OK, "05-125"),
        Dtc("P0180", "39", "Dieseltemperatursensor: Stromkreis", fuelT, FIX, OK, "05-126"),
        Dtc("P0182", "39", "Dieseltemperatursensor: Signal zu niedrig", fuelT, FIX, OK, "05-126"),
        Dtc("P0183", "39", "Dieseltemperatursensor: Signal zu hoch", fuelT, FIX, OK, "05-126"),
        Dtc("P0190", "49", "Raildrucksensor: Stromkreis", rail, POWER, IGN, "05-70"),
        Dtc("P0192", "49", "Raildrucksensor: Signal zu niedrig", rail, POWER, IGN, "05-70"),
        Dtc("P0193", "49", "Raildrucksensor: Signal zu hoch", rail, POWER, IGN, "05-70"),
        Dtc("P0200", "97", "Einspritzdüsen: Stromkreis unterbrochen", listOf(wire("des Düsentreibers EDU"), "Einspritzdüse", "Düsentreiber EDU", ECM), "Eine Düse betroffen: Leistung begrenzt. Zwei oder mehr: Motor wird abgestellt", IGN, "05-130"),
        Dtc("P0234", "34", "Ladedruck zu hoch", listOf("Turbolader", "Ansteuerung des Turbo-Stellmotors", "Ladedrucksensor", "Luftmassenmesser", "AGR-Ventil klemmt geschlossen", clog, ECM), POWER, IGN, "05-138", lamp = false),
        Dtc("P0299", "34", "Ladedruck zu niedrig", listOf("Turbolader", "Ansteuerung des Turbo-Stellmotors", "Ladedrucksensor", "Luftmassenmesser", "AGR-Ventil klemmt offen", "Schlauch am Ladedrucksensor ab", clog, ECM), POWER, IGN, "05-138"),
        Dtc("P0335", "12", "Kurbelwellensensor: Stromkreis", listOf(wire("des Kurbelwellensensors"), "Kurbelwellensensor", "Geberscheibe des Kurbelwellensensors", ECM), STOP, OK, "05-143"),
        Dtc("P0339", "13", "Kurbelwellensensor: Signal setzt zeitweise aus", listOf(wire("des Kurbelwellensensors"), "Kurbelwellensensor", "Geberscheibe des Kurbelwellensensors", ECM), page = "05-143", lamp = false),
        Dtc("P0340", "12", "Nockenwellensensor: Stromkreis", listOf(wire("des Nockenwellensensors"), "Nockenwellensensor", "Antriebsrad der Hochdruckpumpe", ECM), POWER, OK, "05-148"),
        Dtc("P0488", "15", "Diesel-Drosselklappe arbeitet nicht richtig", listOf("Drosselklappe klemmt", "Drosselklappe schwergängig", wire("der Drosselklappe"), wire("des Drosselklappensensors"), "Drosselklappensensor (in der Drosselklappe)", ECM), POWER, IGN, "05-162"),
        Dtc("P0500", "42", "Geschwindigkeitssensor", listOf(wire("des Geschwindigkeitssensors"), "Geschwindigkeitssensor", "Kombiinstrument", ECM), "Tempo gilt im Steuergerät als 0 km/h", OK, "05-167"),
        Dtc("P0504", "51", "Bremslichtschalter: Signale passen nicht zusammen", listOf("Kurzschluss in der Leitung des Bremslichtschalters", "Bremslichtschalter", ECM), page = "05-171", lamp = false),
        Dtc("P0606", "", "Motorsteuergerät: Prozessor", listOf(ECM), page = "05-177", lamp = false, stored = false),
        Dtc("P0607", "89", "Motorsteuergerät: interne Störung", listOf(ECM), page = "05-177"),
        Dtc("P0627", "78", "Saugsteuerventil: Stromkreis unterbrochen", listOf(wire("des Saugsteuerventils"), "Saugsteuerventil", ECM), STOP, OK, "05-178"),
        Dtc("P1229", "78", "Hochdruckpumpe: Störung", listOf("Kurzschluss am Saugsteuerventil", "Hochdruckpumpe (Saugsteuerventil)", ECM), POWER, IGN, "05-78"),
        Dtc("P1251", "34", "Turbo-Stellmotor: Störung zeitweise", listOf("Ansteuerung des Turbo-Stellmotors", wire("der Ansteuerung"), "Turbolader", "Ladedrucksensor", "Luftmassenmesser", "AGR-Ventil", clog, ECM), POWER, IGN, "05-138"),
        Dtc("P1601", "89", "Korrekturwerte der Einspritzdüsen", listOf("Düsencode nicht richtig hinterlegt", ECM), page = "05-181"),
        Dtc("P1611", "17", "Motorsteuergerät: Laufsignal", listOf(ECM), STOP, IGN, "05-177"),
        Dtc("P2008", "58", "Drallklappen: Stromkreis unterbrochen", listOf("Magnetventil der Drallklappen", wire("des Magnetventils"), "Ansaugkrümmer (Drallklappen)", "AGR-Ventil klemmt offen", "Luftmassenmesser", ECM), page = "05-183"),
        Dtc("P2120", "19", "Gaspedalsensor 1: Stromkreis", listOf(PEDAL) + pedalEnd, POWER, IGN, "05-188"),
        Dtc("P2121", "19", "Gaspedalsensor 1: Signal unplausibel", listOf("Stromkreis des Gaspedalsensors", PEDAL, ECM), POWER, IGN, "05-196"),
        Dtc("P2122", "19", "Gaspedalsensor 1: Signal zu niedrig", listOf(PEDAL, "Versorgungsleitung VCPA unterbrochen", "Signalleitung VPA unterbrochen oder Masseschluss") + pedalEnd, POWER, IGN, "05-188"),
        Dtc("P2123", "19", "Gaspedalsensor 1: Signal zu hoch", listOf(PEDAL, "Masseleitung EPA unterbrochen") + pedalEnd, POWER, IGN, "05-188"),
        Dtc("P2125", "19", "Gaspedalsensor 2: Stromkreis", listOf(PEDAL) + pedalEnd, POWER, IGN, "05-188"),
        Dtc("P2127", "19", "Gaspedalsensor 2: Signal zu niedrig", listOf(PEDAL, "Versorgungsleitung VCP2 unterbrochen", "Signalleitung VPA2 unterbrochen oder Masseschluss") + pedalEnd, POWER, IGN, "05-188"),
        Dtc("P2128", "19", "Gaspedalsensor 2: Signal zu hoch", listOf(PEDAL, "Masseleitung EPA2 unterbrochen") + pedalEnd, POWER, IGN, "05-188"),
        Dtc("P2138", "19", "Gaspedalsensoren 1 und 2 passen nicht zusammen", listOf("Leitungen VPA und VPA2 haben Kurzschluss miteinander", PEDAL) + pedalEnd, POWER, IGN, "05-188"),
        Dtc("P2226", "A5", "Luftdrucksensor im Steuergerät", listOf(ECM), "Luftdruck wird mit festem Ersatzwert gerechnet", OK, "05-199"),
        Dtc("P2228", "A5", "Luftdrucksensor im Steuergerät: zu niedrig", listOf(ECM), "Luftdruck wird mit festem Ersatzwert gerechnet", OK, "05-199"),
        Dtc("P2229", "A5", "Luftdrucksensor im Steuergerät: zu hoch", listOf(ECM), "Luftdruck wird mit festem Ersatzwert gerechnet", OK, "05-199"),
        Dtc("U0001", "A2", "Verbindung zwischen Motor- und Getriebesteuergerät", listOf(wire("zwischen Motor- und Getriebesteuergerät"), "Getriebesteuergerät", ECM), page = "05-200"),
        Dtc("B2799", "99", "Wegfahrsperre", listOf("Wegfahrsperre"), page = "05-795", lamp = false),
    )
    private val byCode = all.associateBy { it.code }
    fun find(code: String): Dtc? = byCode[code.uppercase()]

    /** Zwei Bytes aus dem Steuergerät in die übliche Schreibweise (SAE J2012), z. B. 02 99 → P0299. */
    fun decode(a: Int, b: Int): String = "PCBU"[(a shr 6) and 3].toString() + ((a shr 4) and 3) + "%X%02X".format(a and 15, b and 255)
}
