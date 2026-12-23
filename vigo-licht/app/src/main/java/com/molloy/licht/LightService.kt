package com.molloy.licht

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue

/**
 * Hält die Verbindung zu den Unterboden-Steuergeräten (BLEDDM / ELK-BLEDOM) und nimmt
 * Befehle vom Autoradio über WLAN (UDP-Port 47777) entgegen.
 */
@SuppressLint("MissingPermission")
class LightService : Service() {
    companion object {
        const val PORT = 47777
        /** Ohne Lebenszeichen vom Radio so lange, dann beendet sich der Dienst (LEDs bleiben, wie sie sind). */
        const val IDLE_MS = 3 * 60_000L
        @Volatile var status = "aus"
        @Volatile var lastCmd = ""
        /** Test der Rückmeldung: Kanäle je Leuchte und empfangene Meldungen. */
        val diag = ConcurrentHashMap<String, String>()
        val lastWrite = ConcurrentHashMap<String, String>()
        val heardLog = java.util.concurrent.CopyOnWriteArrayList<String>()
        // Zuletzt gesetzter Zustand. Die Steuergeräte melden nichts zurück, deshalb merkt sich die App selbst, was eingestellt ist.
        @Volatile var stOn = 1; @Volatile var stColor = 0xFF0000; @Volatile var stBright = 100; @Volatile var stMode = -1; @Volatile var stSpeed = 50
        fun stateText() = "$stOn,${"%06X".format(stColor)},$stBright,$stMode,$stSpeed"
        fun overall() = LampState(stOn == 1, stColor, stBright, stMode, stSpeed)
        /** Stand je Leiste: 0 = Motor, 1 = Unterboden. */
        @Volatile var zones: List<LampState> = List(2) { LampState(true, 0xFF0000, 100, -1, 50) }
        val devices = ConcurrentHashMap<String, Lamp>()
        private val NAMES = listOf("BLEDDM", "ELK-", "BLEDOM", "MELK", "LEDBLE", "ELK_")
        fun isLamp(name: String?) = name != null && NAMES.any { name.uppercase().startsWith(it) }
        val SVC: UUID = UUID.fromString("0000fff0-0000-1000-8000-00805f9b34fb")
        val CHR: UUID = UUID.fromString("0000fff3-0000-1000-8000-00805f9b34fb")
        var instance: LightService? = null
    }

    class Lamp(val address: String, var name: String) {
        @Volatile var gatt: BluetoothGatt? = null
        @Volatile var chr: BluetoothGattCharacteristic? = null
        @Volatile var connected = false
        @Volatile var connecting = false
        @Volatile var tries = 0
        @Volatile var noResponse = true
        /** Befehle gingen verloren, solange die Leiste getrennt war: nach dem Verbinden nachholen. */
        @Volatile var missed = false
        @Volatile var lastSent = 0L
    }

    private val h = Handler(Looper.getMainLooper())
    private val queue = LinkedBlockingQueue<Pair<Int, ByteArray>>()
    /** An Leuchten senden: Bit 1 = Leiste A, Bit 2 = Leiste B (nach Adresse sortiert), 3 = beide. */
    private fun out(b: ByteArray, zone: Int = 3) { queue.offer(zone to b) }
    /** Zone 1 = Motor (ELK-BLEDDM BF, höhere Adresse), Zone 2 = Unterboden (ELK-BLEDDM 82) – so am Auto geprüft. */
    fun zoneOf(l: Lamp): Int = if (devices.keys.sorted().indexOf(l.address) == 1) 1 else 2
    fun zoneConnected(z: Int) = devices.values.any { it.connected && zoneOf(it) == z }
    private fun zonesText() = "A=${if (zoneConnected(1)) 1 else 0}/${zones[0].text("/")},B=${if (zoneConnected(2)) 1 else 0}/${zones[1].text("/")}"
    /** Antwort ans Radio: gemeinsamer Stand wie bisher, dahinter jede Leiste einzeln. */
    private fun replyText() = stateText() + "," + zonesText()
    /** Stand der Leisten ändern (Bit 1 = Motor, Bit 2 = Unterboden) und merken; sind beide gleich, ist das auch der gemeinsame Stand. */
    private fun setZones(zone: Int, f: (LampState) -> LampState) {
        zones = zones.mapIndexed { i, s -> if (zone and (i + 1) != 0) f(s) else s }
        split = !zones[0].looksLike(zones[1])
        if (!split) zones[0].let { stOn = if (it.on) 1 else 0; stColor = it.color; stBright = it.bright; stMode = it.mode; stSpeed = it.speed }
        prefs().edit().putString("state", stateText()).putString("zones", zonesText()).apply()
    }
    /** Ein laufendes Wechselspiel (oder ein vom Handy gerechneter Effekt) hört auf: die Leisten bleiben auf ihrer letzten Farbe stehen. */
    private fun freeze() {
        if (altOn) { val a = if (altFlip) altA else altB; val b = if (altFlip) altB else altA
            zones = listOf(zones[0].copy(color = a, mode = -1), zones[1].copy(color = b, mode = -1)) }
        else if (stMode >= 100) { val c = if (syncLast >= 0) syncLast else stColor
            stMode = -1; stColor = c; zones = zones.map { it.copy(color = c, mode = -1) } }
    }
    private var udp: DatagramSocket? = null
    private var lock: WifiManager.MulticastLock? = null
    @Volatile private var running = false
    @Volatile private var lastContact = android.os.SystemClock.elapsedRealtime()
    private val bt by lazy { (getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        getSharedPreferences("licht", MODE_PRIVATE).getString("state", null)?.split(",")?.let { s ->
            try { stOn = s[0].toInt(); stColor = s[1].toInt(16); stBright = s[2].toInt(); stMode = s[3].toInt(); stSpeed = s[4].toInt() } catch (_: Exception) { }
        }
        val zt = prefs().getString("zones", null)
        // Vom Handy gerechnete Effekte laufen nach einem Neustart nicht weiter
        zones = listOf("A", "B").map { n -> (zt?.let { LampState.zone(it, n)?.second } ?: overall()).let { if (it.mode >= 100) it.copy(mode = -1) else it } }
        split = !zones[0].looksLike(zones[1])
        reversing = prefs().getBoolean("reversing", false)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("licht", "Vigo LED", NotificationManager.IMPORTANCE_LOW))
        val pi = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, "licht").setSmallIcon(R.drawable.ic_light)
            .setContentTitle("Vigo LED").setContentText("Unterbodenlicht bereit fürs Autoradio")
            .setContentIntent(pi).setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        else startForeground(1, n)
        running = true
        lock = (applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager)
            .createMulticastLock("vigo-licht").apply { setReferenceCounted(false); acquire() }
        Thread(::udpLoop, "udp").start()
        Thread(::writeLoop, "ble-write").start()
        h.post(watchdog)
        h.postDelayed(resync, RESYNC_MS)
    }

    override fun onDestroy() {
        running = false
        h.removeCallbacksAndMessages(null)
        try { bt?.bluetoothLeScanner?.stopScan(scanCb) } catch (_: Exception) { }
        devices.values.forEach { try { it.gatt?.close() } catch (_: Exception) { } }
        devices.clear()
        try { udp?.close() } catch (_: Exception) { }
        lock?.release()
        instance = null
        status = "aus"
        super.onDestroy()
    }

    // ---------- Bluetooth LE ----------
    // Android verbindet zuverlässiger, wenn nicht gleichzeitig gesucht wird und immer nur ein Gerät
    // auf einmal verbunden wird. Deshalb: suchen → Suche stoppen → Geräte nacheinander verbinden.

    private var scanning = false
    @Volatile var lastError = ""
    private val watchdog = object : Runnable {
        override fun run() {
            if (devices.size < 2) loadKnown()
            val missing = devices.size < 2 || devices.values.any { !it.connected }
            if (missing && !scanning && devices.values.none { it.connecting }) {
                // Bekannte Leuchten direkt verbinden (schnell), nur ab und zu oder ohne bekannte Leuchten suchen
                if (known().size < 2 || ++scanRound % 4 == 0) scan() else connectNext()
            }
            // Radio aus (kein Lebenszeichen mehr): Verbindung trennen und Dienst beenden, spart Akku
            if (android.os.SystemClock.elapsedRealtime() - lastContact > IDLE_MS) { stopSelf(); return }
            updateStatus()
            h.postDelayed(this, 4000)
        }
    }
    private var scanRound = 0

    private val scanCb = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val d = result.device
            val name = result.scanRecord?.deviceName ?: d.name
            if (!isLamp(name)) return
            devices.getOrPut(d.address) { Lamp(d.address, name ?: d.address) }
            saveKnown()
            updateStatus()
            if (devices.size >= 2) stopScan()
        }
    }

    // Bekannte Leuchten merken: dann direkt verbinden statt suchen – klappt auch bei gesperrtem Handy
    private fun known(): List<Pair<String, String>> =
        (getSharedPreferences("licht", MODE_PRIVATE).getStringSet("lamps", emptySet()) ?: emptySet())
            .mapNotNull { s -> s.split("|", limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }
    private fun saveKnown() {
        val set = (known().map { it.first to it.second } + devices.values.map { it.address to it.name }).toMap()
            .map { "${it.key}|${it.value}" }.toSet()
        getSharedPreferences("licht", MODE_PRIVATE).edit().putStringSet("lamps", set).apply()
    }
    private fun loadKnown() { for ((a, n) in known()) devices.getOrPut(a) { Lamp(a, n) } }

    private fun scan() {
        val s = bt?.bluetoothLeScanner ?: return
        try {
            // Mit Filter auf die bekannten Leuchten: Android lässt nur gefilterte Suchen bei ausgeschaltetem Display laufen
            val filters = known().map { android.bluetooth.le.ScanFilter.Builder().setDeviceAddress(it.first).build() }.ifEmpty { null }
            s.startScan(filters, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), scanCb)
            scanning = true
            h.postDelayed({ stopScan() }, 6000)
        } catch (e: Exception) { lastError = "Suche: ${e.message}" }
    }

    private fun stopScan() {
        if (!scanning) return
        try { bt?.bluetoothLeScanner?.stopScan(scanCb) } catch (_: Exception) { }
        scanning = false
        h.postDelayed({ connectNext() }, 400)
    }

    private fun connectNext() {
        if (scanning || devices.values.any { it.connecting }) return
        val l = devices.values.filter { !it.connected }.minByOrNull { it.tries } ?: return
        connect(l)
    }

    private fun connect(l: Lamp) {
        val dev: BluetoothDevice = bt?.getRemoteDevice(l.address) ?: return
        l.connecting = true; l.tries++
        try { l.gatt?.close() } catch (_: Exception) { }
        val auto = l.tries % 3 == 0
        // Zeitlimit: hängt der Verbindungsaufbau, nach 12 s abbrechen und den nächsten versuchen
        h.postDelayed({ if (l.connecting) { lastError = "${l.name}: keine Antwort"; drop(l) } }, 8_000)
        l.gatt = dev.connectGatt(this, auto, object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, st: Int, newState: Int) {
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    h.postDelayed({ try { g.discoverServices() } catch (_: Exception) { } }, 150)
                } else {
                    if (st != 0) lastError = "${l.name}: Fehler $st"
                    drop(l, g)
                }
                updateStatus()
            }
            override fun onCharacteristicChanged(g: BluetoothGatt, ch: BluetoothGattCharacteristic, value: ByteArray) { heard(l, value) }
            override fun onCharacteristicRead(g: BluetoothGatt, ch: BluetoothGattCharacteristic, value: ByteArray, st: Int) { readDone(l, ch, value, st) }
            @Deprecated("") override fun onCharacteristicRead(g: BluetoothGatt, ch: BluetoothGattCharacteristic, st: Int) {
                if (Build.VERSION.SDK_INT < 33) @Suppress("DEPRECATION") readDone(l, ch, ch.value ?: ByteArray(0), st)
            }
            @Deprecated("") override fun onCharacteristicChanged(g: BluetoothGatt, ch: BluetoothGattCharacteristic) {
                if (Build.VERSION.SDK_INT < 33) @Suppress("DEPRECATION") heard(l, ch.value ?: return)
            }
            override fun onServicesDiscovered(g: BluetoothGatt, st: Int) {
                // Test: alle Kanäle auflisten; einen Meldekanal (Notify) einschalten, falls es einen gibt
                val sb = StringBuilder("${l.name} ${l.address}:")
                var notifyChr: BluetoothGattCharacteristic? = null
                for (s in g.services) for (ch in s.characteristics) {
                    val pr = ch.properties
                    val flags = listOfNotNull(if (pr and 0x02 != 0) "lesen" else null, if (pr and 0x04 != 0) "schreiben-ohne" else null,
                        if (pr and 0x08 != 0) "schreiben" else null, if (pr and 0x10 != 0) "melden" else null, if (pr and 0x20 != 0) "anzeigen" else null)
                    sb.append(" [").append(ch.uuid.toString().substring(4, 8)).append(" ").append(flags.joinToString("/")).append("]")
                    if (notifyChr == null && pr and 0x30 != 0) notifyChr = ch
                }
                diag[l.address] = sb.toString()
                // Meldekanal NICHT mehr einschalten: die Leuchten melden keinen Zustand, und danach reagierten sie nicht mehr (Test 20.12.)
                if (false) notifyChr?.let { nc ->
                    try {
                        g.setCharacteristicNotification(nc, true)
                        nc.getDescriptor(UUID.fromString("00002902-0000-1000-8000-00805f9b34fb"))?.let { dsc ->
                            if (Build.VERSION.SDK_INT >= 33) g.writeDescriptor(dsc, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                            else { @Suppress("DEPRECATION") run { dsc.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE; g.writeDescriptor(dsc) } }
                        }
                        diag[l.address] = diag[l.address] + " → Meldekanal ${nc.uuid.toString().substring(4, 8)} eingeschaltet"
                    } catch (e: Exception) { diag[l.address] = diag[l.address] + " → Meldekanal Fehler ${e.message}" }
                }
                var c = g.getService(SVC)?.getCharacteristic(CHR)
                if (c == null) c = g.services.flatMap { it.characteristics }.firstOrNull {
                    it.properties and (BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE or
                        BluetoothGattCharacteristic.PROPERTY_WRITE) != 0
                }
                l.chr = c
                l.connected = c != null; l.connecting = false
                if (c == null) lastError = "${l.name}: kein Schreibkanal"
                else { l.tries = 0; l.noResponse = c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0 }
                updateStatus()
                if (c != null) h.postDelayed({ catchUp(l) }, 300)
                // Beide Leisten wieder da: Effekt gleichzeitig neu starten
                if (c != null && devices.size >= 2 && devices.values.all { it.connected }) h.postDelayed({ resyncNow() }, 600)
                h.postDelayed({ connectNext() }, 150)
            }
        }, BluetoothDevice.TRANSPORT_LE)
    }

    private fun drop(l: Lamp, g: BluetoothGatt? = l.gatt) {
        // Kurz vor dem Abriss gesendete Befehle kamen womöglich nicht mehr an
        if (l.connected && l.lastSent > 0 && android.os.SystemClock.elapsedRealtime() - l.lastSent < 10_000) l.missed = true
        l.connected = false; l.connecting = false; l.chr = null
        try { g?.disconnect() } catch (_: Exception) { }
        try { g?.close() } catch (_: Exception) { }
        if (l.gatt == g) l.gatt = null
        updateStatus()
        h.postDelayed({ connectNext() }, 700)
    }
    private fun updateStatus() {
        val on = devices.values.count { it.connected }
        status = when {
            devices.isEmpty() -> "suche Leuchten …"
            else -> "$on von ${devices.size} Leuchten verbunden"
        }
    }

    /** Test: beide Kanäle jeder verbundenen Leuchte direkt lesen (nur Lesen, ändert nichts am Licht) – Ergebnis erscheint in „diag“ unter Meldungen. */
    private fun readAll(): String {
        val ls = devices.values.filter { it.connected && it.gatt != null }
        if (ls.isEmpty()) return "OK keine Leuchte verbunden"
        kotlin.concurrent.thread(name = "lesen") {
            for (l in ls) {
                val g = l.gatt ?: continue
                val chs = try { g.services.flatMap { it.characteristics }.filter { it.properties and 0x02 != 0 } } catch (t: Throwable) { emptyList() }
                for (ch in chs) {
                    val ok = try { @Suppress("DEPRECATION") g.readCharacteristic(ch) } catch (t: Throwable) { heardLog.add("lesen ${l.name}: ${t.javaClass.simpleName} ${t.message}"); false }
                    heardLog.add("lesen ${l.name} ${ch.uuid.toString().substring(4, 8)} angefragt: $ok")
                    try { Thread.sleep(900) } catch (_: Throwable) { }
                }
            }
        }
        return "OK lese ${ls.size} Leuchte(n) – Ergebnis in ein paar Sekunden mit diag"
    }

    private fun readDone(l: Lamp, ch: BluetoothGattCharacteristic, value: ByteArray, st: Int) {
        val hex = value.joinToString(" ") { "%02X".format(it) }
        try { heardLog.add("lesen ${l.name} ${ch.uuid.toString().substring(4, 8)}: " + (if (st != 0) "Fehler $st" else if (hex.isEmpty()) "leer" else hex)) } catch (_: Throwable) { }
    }

    /** Neuestes Bild der synchronen Effekte (nur das letzte zählt, ältere werden verworfen). */
    private val frame = java.util.concurrent.atomic.AtomicReference<ByteArray?>(null)

    private fun writeLoop() {
        while (running) {
            val item = try { queue.poll(25, java.util.concurrent.TimeUnit.MILLISECONDS) } catch (_: InterruptedException) { break }
            if (item != null) { writeAll(item.first, item.second, 15); Thread.sleep(20); continue }
            val f = frame.getAndSet(null) ?: continue
            writeAll(3, f, 3)
        }
    }

    /** An alle Leuchten der Zone schreiben, kurz nacheinander, damit beide fast gleichzeitig reagieren. */
    @Suppress("DEPRECATION")
    private fun writeAll(zone: Int, data: ByteArray, gapMs: Long) {
        for (l in devices.values) {
            if (zone and zoneOf(l) == 0) continue
            val g = l.gatt; val c = l.chr
            if (!l.connected || g == null || c == null) { l.missed = true; continue }
            var res: Any = false
            // Bluetooth noch beschäftigt: kurz warten und wiederholen (nicht bei den laufenden Bildern der Handy-Effekte)
            for (n in 1..(if (gapMs >= 15) 4 else 1)) {
            res = try {
                if (Build.VERSION.SDK_INT >= 33) {
                    g.writeCharacteristic(c, data, if (l.noResponse) BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE else BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT)
                } else {
                    c.writeType = if (l.noResponse) BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE else BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                    c.value = data
                    g.writeCharacteristic(c)
                }
            } catch (e: Exception) { e.javaClass.simpleName }
                if (res == true || res == 0) break
                if (gapMs >= 15) Thread.sleep(30)
            }
            if (res == true || res == 0) l.lastSent = android.os.SystemClock.elapsedRealtime() else if (gapMs >= 15) l.missed = true
            lastWrite[l.name] = "${data.joinToString(" ") { "%02X".format(it) }} → $res"
            Thread.sleep(gapMs)
        }
    }

    // ---------- Befehle ----------

    private fun pkt(vararg b: Int) = ByteArray(9).also { a ->
        val v = intArrayOf(0x7E, 0x00) + b + IntArray(maxOf(0, 6 - b.size)) + intArrayOf(0xEF)
        for (i in 0 until 9) a[i] = v[i].toByte()
    }

    /** Text-Befehl: on | off | color r g b | bright 0-100 | mode n | speed 0-100 */
    fun rescan() { devices.values.forEach { drop(it) }; devices.clear(); getSharedPreferences("licht", MODE_PRIVATE).edit().remove("lamps").apply(); h.postDelayed({ scan() }, 800) }

    // Rangierlicht: weiß und hell, danach jede Leiste zurück auf ihren eigenen Stand.
    // Wird dauerhaft gemerkt, damit das Zurückschalten auch nach einem Neustart der App noch klappt.
    @Volatile private var reversing = false
        set(v) { field = v; prefs().edit().putBoolean("reversing", v).apply() }
    private var revId = 0L
    private var restoreGen = 0
    private fun rangier(on: Boolean, id: Long): String {
        if (id > 0) {
            // Rundruf kommt mehrfach und manchmal verspätet an: Doppeltes und Überholtes nicht ausführen
            if (RevOrder.skip(id, revId)) return "OK $status|${replyText()}"
            revId = id
        }
        val gen = ++restoreGen
        if (on) {
            reversing = true; stopSync(); white(3)
            h.postDelayed({ if (reversing && gen == restoreGen) white(3) }, 500)
        } else if (reversing) {
            reversing = false
            restoreAll()
            // Die Leisten bestätigen nichts: sicherheitshalber noch einmal schicken, falls ein Befehl verloren ging
            if (stMode < 100) for (t in longArrayOf(600, 1800)) h.postDelayed({ if (!reversing && gen == restoreGen) restoreAll() }, t)
        }
        return "OK $status|${replyText()}"
    }
    private fun white(z: Int) { out(pkt(0x04, 0xF0, 0x00, 0x01, 0xFF, 0x00), z); out(colorPkt(0xFFFFFF), z); out(pkt(0x01, 100, 0, 0, 0, 0), z) }

    /** Vollständigen Stand senden. Auch bei „aus“ erst Farbe und Helligkeit, sonst käme beim nächsten Einschalten die alte Farbe. */
    private fun sendState(s: LampState, z: Int) {
        if (s.on) out(pkt(0x04, 0xF0, 0x00, 0x01, 0xFF, 0x00), z)
        val fx = s.mode in 0..99
        out(if (fx) pkt(0x03, 0x80 + s.mode, 0x03, 0, 0, 0) else colorPkt(s.color), z)
        out(pkt(0x01, s.bright, 0, 0, 0, 0), z)
        if (fx) out(pkt(0x02, s.speed, 0, 0, 0, 0), z)
        if (!s.on) { out(pkt(0x04, 0x00, 0x00, 0x00, 0xFF, 0x00), z); out(byteArrayOf(0x7E, 0x04, 0x04, 0, 0, 0, 0xFF.toByte(), 0, 0xEF.toByte()), z) }
    }
    private fun restoreAll() {
        if (altOn) { out(pkt(0x01, stBright, 0, 0, 0, 0)); return }   // Wechselspiel läuft von selbst weiter
        if (split) { sendState(zones[0], 1); sendState(zones[1], 2); return }
        sendState(zones[0], 3)
        if (stMode >= 100 && stOn == 1) startSync(stMode - 100)
    }
    /** Leiste ist wieder verbunden und hat zwischendurch Befehle verpasst. */
    private fun catchUp(l: Lamp) {
        if (!l.missed || !l.connected) return
        l.missed = false
        val z = zoneOf(l)
        if (reversing) white(z) else if (altOn) out(pkt(0x01, stBright, 0, 0, 0, 0), z) else sendState(zones[z - 1], z)
    }

    fun command(line: String): String {
        // mehrere Befehle mit ";" getrennt (z. B. Speicherplätze)
        if (line.contains(";")) { var r = ""; for (part in line.split(";")) if (part.isNotBlank()) r = command(part); return r }
        line.trim().split(Regex("\\s+")).let { r -> if (r[0] == "rangier") return rangier(r.getOrNull(1) == "an", r.getOrNull(2)?.toLongOrNull() ?: 0L) }
        lastContact = android.os.SystemClock.elapsedRealtime()
        // Nur eine Leiste: „a:color 255 0 0“ bzw. „b:…“ – ändert den gemerkten Gesamtzustand nicht
        var t = line.trim()
        val zone = when { t.startsWith("a:", true) -> 1; t.startsWith("b:", true) -> 2; else -> 3 }
        if (zone != 3) t = t.substring(2).trim()
        val p = t.split(Regex("\\s+"))
        fun n(i: Int) = p.getOrNull(i)?.toIntOrNull()?.coerceIn(0, 255) ?: 0
        when (p.firstOrNull()?.lowercase()) {
            // App-eigene Effekte und Einstellungen (die Steuergeräte können das nicht selbst)
            "alt" -> { startAlt((n(1) shl 16) or (n(2) shl 8) or n(3), (n(4) shl 16) or (n(5) shl 8) or n(6), p.getOrNull(7)?.toIntOrNull() ?: 800); return "OK $status|${replyText()}" }
            "sync" -> {
                // sync N R G B: Effekt vom Handy für beide Leisten im Gleichtakt
                if (p.size >= 5) stColor = (n(2) shl 16) or (n(3) shl 8) or n(4)
                out(pkt(0x04, 0xF0, 0x00, 0x01, 0xFF, 0x00)); out(pkt(0x01, stBright, 0, 0, 0, 0))
                startSync(n(1).coerceIn(0, SYNC_N - 1)); overall().let { o -> setZones(3) { o } }
                lastCmd = line.trim()
                prefs().edit().putString("state", stateText()).apply()
                return "OK $status|${replyText()}"
            }
            "blink" -> { blinkZone(if (p.getOrNull(1)?.lowercase() == "b") 2 else 1); return "OK $status|${replyText()}" }
            "sleep" -> { setSleep(p.getOrNull(1)?.toIntOrNull() ?: 0); return "OK $status|${replyText()}" }
            "opts" -> return "OK " + optsText()
            "fav" -> {
                // fav save N | fav del N | fav N
                if (p.getOrNull(1) == "del") { prefs().edit().remove("fav" + (p.getOrNull(2)?.toIntOrNull()?.coerceIn(0, 7) ?: 0)).apply(); return "OK " + favsText() }
                val save = p.getOrNull(1) == "save"
                val i = (if (save) p.getOrNull(2) else p.getOrNull(1))?.toIntOrNull()?.coerceIn(0, 7) ?: 0
                if (save) { prefs().edit().putString("fav$i", if (split && !altOn) replyText() else stateText()).apply(); return "OK " + favsText() }
                prefs().getString("fav$i", null)?.let { applyState(it) }
                return "OK $status|${replyText()}"
            }
            "favs" -> return "OK " + favsText()
        }
        if (p.firstOrNull()?.lowercase() in listOf("on", "off", "color", "mode")) { freeze(); stopAlt() }
        val data: ByteArray? = when (p.firstOrNull()?.lowercase()) {
            "on" -> pkt(0x04, 0xF0, 0x00, 0x01, 0xFF, 0x00)
            "off" -> pkt(0x04, 0x00, 0x00, 0x00, 0xFF, 0x00)
            "color" -> pkt(0x05, 0x03, n(1), n(2), n(3), 0x00)
            "bright" -> pkt(0x01, n(1).coerceIn(0, 100), 0, 0, 0, 0)
            "mode" -> pkt(0x03, 0x80 + n(1).coerceIn(0, 28), 0x03, 0, 0, 0)
            "speed" -> pkt(0x02, n(1).coerceIn(0, 100), 0, 0, 0, 0)
            else -> null
        }
        if (data != null) {
            restoreGen++   // neuer Wunsch: kein Nachsenden des alten Stands mehr
            out(data, zone)
            // manche BLEDDM-Varianten erwarten beim Ein/Aus 0x04 statt 0x00 an Stelle 2
            if (p[0].lowercase() == "on" || p[0].lowercase() == "off") out(data.copyOf().also { it[1] = 0x04 }, zone)
            lastCmd = line.trim()
            val cmd = p[0].lowercase()
            if (zone != 3) { setZones(zone) { it.after(cmd, n(1), n(2), n(3)) }; return "OK $status|${replyText()}" }
            when (cmd) {
                "on" -> stOn = 1
                "off" -> stOn = 0
                "color" -> { stColor = (n(1) shl 16) or (n(2) shl 8) or n(3); stMode = -1; stOn = 1 }
                "bright" -> stBright = n(1).coerceIn(0, 100)
                "mode" -> { stMode = n(1).coerceIn(0, 28); stOn = 1 }
                "speed" -> stSpeed = n(1).coerceIn(0, 100)
            }
            setZones(3) { it.after(cmd, n(1), n(2), n(3)) }
        }
        return "OK $status|${replyText()}"
    }

    // ---------- App-eigene Funktionen ----------
    private fun prefs() = getSharedPreferences("licht", MODE_PRIVATE)
    private fun optsText() = "schlaf=" + sleepLeftMin()
    private fun favsText() = (0..7).joinToString(";") { prefs().getString("fav$it", "") ?: "" }

    /** Gemerkten Zustand „an,FARBE,hell,effekt,tempo“ an die Leuchten schicken. */
    private fun applyState(s: String, zone: Int = 3) {
        val p = s.split(",")
        if (p.size < 5) return
        val on = p[0] == "1"; val col = p[1].toIntOrNull(16) ?: return
        val br = p[2].toIntOrNull() ?: 100; val mode = p[3].toIntOrNull() ?: -1; val sp = p[4].toIntOrNull() ?: 50
        // Speicherplatz mit verschieden eingestellten Leisten
        val za = LampState.zone(s, "A")?.second; val zb = LampState.zone(s, "B")?.second
        if (zone == 3 && za != null && zb != null && !za.looksLike(zb)) {
            stopAlt()
            setZones(1) { za }; setZones(2) { zb }
            applyState(za.text(), 1); applyState(zb.text(), 2)
            return
        }
        if (zone == 3) { stopAlt(); stOn = if (on) 1 else 0; stColor = col; stBright = br; stMode = mode; stSpeed = sp; overall().let { o -> setZones(3) { o } } }
        if (!on) { out(pkt(0x04, 0x00, 0x00, 0x00, 0xFF, 0x00), zone); return }
        out(pkt(0x04, 0xF0, 0x00, 0x01, 0xFF, 0x00), zone)
        if (mode in 0..99) out(pkt(0x03, 0x80 + mode, 0x03, 0, 0, 0), zone)
        else out(pkt(0x05, 0x03, col shr 16 and 255, col shr 8 and 255, col and 255, 0x00), zone)
        out(pkt(0x01, br, 0, 0, 0, 0), zone); out(pkt(0x02, sp, 0, 0, 0, 0), zone)
        if (mode >= 100 && zone == 3) startSync(mode - 100)
    }
    private fun colorPkt(c: Int) = pkt(0x05, 0x03, c shr 16 and 255, c shr 8 and 255, c and 255, 0x00)

    // Wechselspiel: Leiste A und B tauschen zwei Farben im Takt
    @Volatile private var altOn = false
    private var altA = 0; private var altB = 0; private var altMs = 800; private var altFlip = false
    private val altRun = object : Runnable {
        override fun run() {
            if (!altOn) return
            altFlip = !altFlip
            if (!reversing) { out(colorPkt(if (altFlip) altA else altB), 1); out(colorPkt(if (altFlip) altB else altA), 2) }
            h.postDelayed(this, altMs.toLong())
        }
    }
    private fun startAlt(a: Int, b: Int, ms: Int) {
        stopAlt(); altA = a; altB = b; altMs = ms.coerceIn(150, 5000); altOn = true
        stOn = 1; stMode = -1; stColor = a
        zones = listOf(a, b).map { LampState(true, it, stBright, LampState.ALT, stSpeed) }; split = true
        prefs().edit().putString("state", stateText()).putString("zones", zonesText()).apply()
        out(pkt(0x04, 0xF0, 0x00, 0x01, 0xFF, 0x00)); h.post(altRun)
    }
    // Eingebaute Effekte laufen je Steuergerät mit eigener Uhr und driften auseinander:
    // alle 5 Minuten (und wenn beide Leisten neu verbunden sind) den Effekt an beide gleichzeitig neu schicken.
    private val RESYNC_MS = 5 * 60_000L
    /** Leisten haben gerade verschiedene Einstellungen (Motor/Unterboden einzeln gesetzt): dann nicht angleichen. */
    @Volatile private var split = false
    private val resync = object : Runnable {
        override fun run() { resyncNow(); h.postDelayed(this, RESYNC_MS) }
    }
    private fun resyncNow() {
        if (stOn != 1 || stMode !in 0..99 || altOn || reversing || split) return
        if (devices.values.count { it.connected } < 2) return
        out(pkt(0x03, 0x80 + stMode, 0x03, 0, 0, 0)); out(pkt(0x02, stSpeed, 0, 0, 0, 0))
    }

    private fun stopAlt() { altOn = false; h.removeCallbacks(altRun); stopSync() }

    // Synchrone Effekte: das Handy rechnet die Farbe aus und schickt sie an beide Leisten gleichzeitig.
    // Die eingebauten Effekte laufen je Steuergerät mit eigener Uhr und driften deshalb auseinander.
    // Gemerkt als Effekt 100 + n: 0 Pulsieren, 1 Sprung 3, 2 Sprung 7, 3 Fließend 3, 4 Fließend 7, 5 Blitzen, 6 Blitzen bunt
    private val SYNC_N = 7
    private val PAL7 = intArrayOf(0xFF0000, 0x00FF00, 0x0000FF, 0xFFFF00, 0x00FFFF, 0xFF00FF, 0xFFFFFF)
    @Volatile private var syncGen = 0
    @Volatile private var syncLast = -1
    private fun startSync(k: Int) {
        altOn = false; h.removeCallbacks(altRun)
        val gen = ++syncGen
        stOn = 1; stMode = 100 + k
        kotlin.concurrent.thread(name = "sync") {
            val t0 = android.os.SystemClock.elapsedRealtime()
            var last = -1; var lastSent = 0L
            while (running && syncGen == gen) {
                val now = android.os.SystemClock.elapsedRealtime()
                val c = syncColor(k, now - t0)
                if (c != last || now - lastSent > 1000) { frame.set(colorPkt(c)); last = c; syncLast = c; lastSent = now }
                try { Thread.sleep(50) } catch (_: InterruptedException) { break }
            }
        }
    }
    private fun stopSync() { syncGen++; frame.set(null) }

    private fun scale(c: Int, f: Double): Int =
        (((c shr 16 and 255) * f).toInt() shl 16) or (((c shr 8 and 255) * f).toInt() shl 8) or ((c and 255) * f).toInt()
    private fun mix(a: Int, b: Int, f: Double): Int {
        fun ch(sh: Int) = (((a shr sh and 255) * (1 - f)) + ((b shr sh and 255) * f)).toInt().coerceIn(0, 255)
        return (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }
    private fun syncColor(k: Int, t: Long): Int {
        val sp = stSpeed.coerceIn(0, 100)
        return when (k) {
            0 -> { val per = 4000L - sp * 35; val ph = (t % per).toDouble() / per; scale(stColor, 0.04 + 0.96 * (0.5 - 0.5 * Math.cos(2 * Math.PI * ph))) }
            1, 2 -> { val n = if (k == 1) 3 else 7; val step = 1500L - sp * 13; PAL7[((t / step) % n).toInt()] }
            3, 4 -> {
                val n = if (k == 3) 3 else 7; val seg = 3000L - sp * 26
                val i = ((t / seg) % n).toInt(); mix(PAL7[i], PAL7[(i + 1) % n], (t % seg).toDouble() / seg)
            }
            5 -> { val step = 600L - sp * 5; if (t % step < step * 4 / 10) stColor else 0 }
            else -> { val step = 600L - sp * 5; if (t % step < step * 4 / 10) PAL7[((t / step) % 7).toInt()] else 0 }
        }
    }

    /** Leiste kurz weiß blinken lassen, damit man sieht, welche A und welche B ist; danach alter Zustand. */
    private fun blinkZone(z: Int) {
        for (i in 0 until 3) {
            h.postDelayed({ out(colorPkt(0xFFFFFF), z); out(pkt(0x01, 100, 0, 0, 0, 0), z) }, i * 700L)
            h.postDelayed({ out(colorPkt(0x000000), z) }, i * 700L + 350)
        }
        h.postDelayed({ if (!reversing) sendState(zones[z - 1], z) }, 2200)
    }

    // Schlaf-Timer
    private var sleepAt = 0L
    private val sleepRun = Runnable { sleepAt = 0; command("off") }
    private fun setSleep(min: Int) {
        h.removeCallbacks(sleepRun); sleepAt = 0
        if (min > 0) { sleepAt = android.os.SystemClock.elapsedRealtime() + min * 60_000L; h.postDelayed(sleepRun, min * 60_000L) }
    }
    private fun sleepLeftMin(): Int = if (sleepAt == 0L) 0 else ((sleepAt - android.os.SystemClock.elapsedRealtime()) / 60_000 + 1).toInt().coerceAtLeast(0)

    // Lebenszeichen der Brücke („ping“ alle 20 s, solange das Radio an ist): hält den Dienst wach
    fun pinged() { lastContact = android.os.SystemClock.elapsedRealtime() }

    private fun udpLoop() {
        try {
            val s = DatagramSocket(null).apply { reuseAddress = true; broadcast = true; bind(InetSocketAddress(PORT)) }
            udp = s
            val buf = ByteArray(256)
            while (running) {
                val pk = DatagramPacket(buf, buf.size)
                s.receive(pk)
                val msg = String(pk.data, 0, pk.length, Charsets.UTF_8)
                if (!msg.startsWith("VIGOLICHT ")) continue
                val body = msg.removePrefix("VIGOLICHT ")
                lastContact = android.os.SystemClock.elapsedRealtime()
                val reply = when (body.trim()) { "status" -> "OK $status|${replyText()}"; "diag" -> "OK " + diag.values.joinToString(" // ") + " // Schreiben: " + lastWrite.entries.joinToString(", ") { "${it.key}: ${it.value}" } + " // Meldungen: " + (if (heardLog.isEmpty()) "keine" else heardLog.joinToString(", ")); "query" -> { out(byteArrayOf(0xEF.toByte(), 0x01, 0x77)); "OK Abfrage gesendet" }; "lesen" -> readAll(); "ping" -> { pinged(); "OK ping" }; else -> command(body) }
                val out = "VIGOLICHT-ANTWORT $reply".toByteArray()
                try { s.send(DatagramPacket(out, out.size, pk.address, pk.port)) } catch (_: Exception) { }
            }
        } catch (_: Exception) { }
    }
}

private fun LightService.heard(l: LightService.Lamp, v: ByteArray) {
    val hex = v.joinToString(" ") { "%02X".format(it) }
    LightService.heardLog += "${java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.ROOT).format(java.util.Date())} ${l.name}: $hex"
    while (LightService.heardLog.size > 20) LightService.heardLog.removeAt(0)
}
