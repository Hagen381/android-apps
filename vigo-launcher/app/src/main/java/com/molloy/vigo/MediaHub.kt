package com.molloy.vigo

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioManager
import android.media.session.MediaController
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.Executors

/** Platzhalter wie „Unknown artist“ (Tubee, Green Tuber) als leer behandeln. */
fun realMeta(s: String?): String {
    val t = s?.trim() ?: return ""
    val l = t.lowercase()
    return if (l.isEmpty() || l == "<unknown>" || l.startsWith("unknown ") || l == "unknown" || l == "unbekannt" || l.startsWith("unbekannte")) "" else t
}

data class Track(
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val duration: Long = 0L
)

/** Gemeinsamer Stand der laufenden Musik für Startbildschirm und Player. */
object MediaHub {
    @Volatile var track = Track()
    @Volatile var playing = false
    @Volatile var position = 0L
    @Volatile var positionTime = 0L
    @Volatile var speed = 1f
    @Volatile var art: Bitmap? = null
    @Volatile var source = ""
    @Volatile var controller: MediaController? = null
    @Volatile var listenerConnected = false

    private val main = Handler(Looper.getMainLooper())
    private val listeners = mutableSetOf<() -> Unit>()

    // Letzter Stand der Radio-Quelle (Bluetooth-Musik, USB …), solange das Handy angezeigt wird
    @Volatile var fromPhone = false
    @Volatile var phoneApp = ""
    private var rTrack = Track()
    private var rArt: Bitmap? = null
    private var rPlaying = false
    private var rPos = 0L
    private var rPosTime = 0L
    private var rSpeed = 1f
    private var rSource = ""

    fun listen(l: () -> Unit) { listeners += l }
    fun unlisten(l: () -> Unit) { listeners -= l }

    /** Startbildschirm und Player: Handy-Musik abfragen, solange sie sichtbar sind. */
    fun listen(ctx: Context, l: () -> Unit) { listeners += l; PhoneMedia.start(ctx) }
    fun unlisten(ctx: Context, l: () -> Unit) { listeners -= l; if (listeners.isEmpty()) PhoneMedia.stop() }

    /**
     * Stand vom Handy. Spielt das Handy, wird es angezeigt (auch wenn der Ton nicht übers Auto läuft).
     * Pausiert es, bleibt es nur stehen, solange das Radio selbst nichts abspielt.
     */
    @Synchronized fun offerPhone(ctx: Context, t: Track, cover: Bitmap?, isPlaying: Boolean, pos: Long, spd: Float, app: String) {
        if (!isPlaying && !fromPhone) return
        if (!isPlaying && rPlaying) { releasePhone(ctx); return }
        val newTrack = t != track || !fromPhone
        fromPhone = true; phoneApp = app; source = "handy"
        track = t
        if (cover != null) art = cover
        else if (newTrack) { art = null; if (t.title.isNotBlank()) CoverFetcher.fetch(ctx.applicationContext, t) }
        playing = isPlaying; position = pos; positionTime = SystemClock.elapsedRealtime()
        speed = if (spd == 0f) 1f else spd
        changed()
    }

    fun radioSource(s: String) { rSource = s; if (!fromPhone) source = s }

    @Synchronized fun radioArt(t: Track, b: Bitmap) { if (rTrack == t) rArt = b }

    /** Zurück zur Radio-Quelle. */
    @Synchronized fun releasePhone(ctx: Context) {
        if (!fromPhone) return
        fromPhone = false; phoneApp = ""
        track = rTrack; playing = rPlaying; position = rPos; positionTime = rPosTime; speed = rSpeed; source = rSource
        art = rArt
        if (art == null && rTrack.title.isNotBlank()) CoverFetcher.fetch(ctx.applicationContext, rTrack)
        changed()
    }
    fun changed() { main.post { listeners.toList().forEach { it() } } }

    fun currentPosition(): Long =
        if (playing && positionTime > 0)
            position + ((SystemClock.elapsedRealtime() - positionTime) * speed).toLong()
        else position

    @Synchronized fun updateTrack(ctx: Context, t: Track, embeddedArt: Bitmap?) {
        if (t != rTrack) rArt = null
        rTrack = t; if (embeddedArt != null) rArt = embeddedArt
        if (fromPhone) return
        val newTrack = t != track
        track = t
        if (embeddedArt != null) art = embeddedArt
        else if (newTrack) {
            art = null
            if (t.title.isNotBlank()) CoverFetcher.fetch(ctx.applicationContext, t)
        }
        changed()
    }

    @Synchronized fun updateState(isPlaying: Boolean, pos: Long, posTime: Long, spd: Float) {
        rPlaying = isPlaying; rPos = pos; rPosTime = if (posTime > 0) posTime else SystemClock.elapsedRealtime()
        rSpeed = if (spd == 0f) 1f else spd
        if (fromPhone) return
        playing = isPlaying
        position = pos
        positionTime = if (posTime > 0) posTime else SystemClock.elapsedRealtime()
        speed = if (spd == 0f) 1f else spd
        changed()
    }

    /** Steuerung übers WLAN statt über Bluetooth. Im Kopfhörer-Modus immer: Ein Bluetooth-„Play“ vom Radio zieht den Ton aufs Auto. */
    private val viaBridge get() = fromPhone || AudioSwitch.mode == "kopf"

    fun playPause(ctx: Context) {
        if (viaBridge) {
            val start = !playing
            PhoneMedia.send(ctx, "toggle")
            // Ton liegt auf dem Radio, aber das Radio pausiert sofort wieder → Lautsprecher zurückholen
            if (start && AudioSwitch.mode == "auto") main.postDelayed({ if (!playing) resumeOnRadio(ctx, 0) }, 2800)
            return
        }
        val c = controller
        val wasPlaying = playing
        if (c != null) {
            if (wasPlaying) c.transportControls.pause() else c.transportControls.play()
        } else key(ctx, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        if (!wasPlaying) main.postDelayed({ if (!playing) claimBtAudio(ctx) }, 1500)
    }

    /** Bluetooth-Ton am Radio wieder freischalten und die Handy-Musik weiterlaufen lassen. */
    fun resumeOnRadio(ctx: Context, delay: Long) {
        main.postDelayed({
            // Nur wenn unsere Seite noch vorn ist – nicht über Karte oder Rückfahrkamera springen
            if (AudioSwitch.mode != "auto" || (ctx as? android.app.Activity)?.hasWindowFocus() == false) return@postDelayed
            android.util.Log.i("VigoAudio", "Bluetooth-Ton am Radio freischalten")
            claimBtAudio(ctx)
            main.postDelayed({
                android.util.Log.i("VigoAudio", "danach: spielt=$playing")
                if (!playing && AudioSwitch.mode == "auto") PhoneMedia.send(ctx, "play")
            }, 4000)
        }, delay)
    }

    /**
     * Das Radio gibt Bluetooth-Musik nach einem Verbindungswechsel (z. B. Handy kurz auf Kopfhörer)
     * keinen Lautsprecher mehr und pausiert selbst. Erst die eigene BT-Musik-App des Radios holt
     * den Lautsprecher zurück (und startet die Wiedergabe). Kurz öffnen, dann zurück zu uns.
     */
    fun claimBtAudio(ctx: Context) {
        try {
            ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_MAIN)
                .setClassName(PKG_PHONE, "com.jancar.bluetooth.activity.BluetoothMusicActivity")
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_NO_ANIMATION))
        } catch (_: Exception) { return }
        val back = (ctx as? android.app.Activity)?.javaClass ?: MainActivity::class.java
        main.postDelayed({
            try {
                ctx.startActivity(android.content.Intent(ctx, back)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or android.content.Intent.FLAG_ACTIVITY_NO_ANIMATION))
            } catch (_: Exception) { }
        }, 1200)
    }

    fun next(ctx: Context) {
        if (viaBridge) { PhoneMedia.send(ctx, "next"); return }
        val c = controller
        if (c != null) c.transportControls.skipToNext() else key(ctx, KeyEvent.KEYCODE_MEDIA_NEXT)
    }

    fun prev(ctx: Context) {
        if (viaBridge) { PhoneMedia.send(ctx, "prev"); return }
        val c = controller
        if (c != null) c.transportControls.skipToPrevious() else key(ctx, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
    }

    private fun key(ctx: Context, code: Int) {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }
}

/** Holt Cover über die kostenlose iTunes-Suche (Titel + Interpret) und speichert sie zwischen. */
object CoverFetcher {
    private val pool = Executors.newSingleThreadExecutor()

    private fun key(t: Track): String {
        val md = MessageDigest.getInstance("MD5")
        val b = md.digest("${t.artist.lowercase()}|${t.title.lowercase()}".toByteArray())
        return b.joinToString("") { "%02x".format(it) }
    }

    fun fetch(ctx: Context, t: Track) {
        pool.execute {
            try {
                // Alter Zwischenspeicher enthielt falsche Treffer → einmal verwerfen
                for (old in listOf("covers", "covers2"))
                    File(ctx.filesDir, old).let { if (it.exists()) it.deleteRecursively() }
                val dir = File(ctx.filesDir, "covers3").apply { mkdirs() }
                val k = key(t)
                val img = File(dir, "$k.jpg")
                val none = File(dir, "$k.none")
                var bmp: Bitmap? = null
                if (none.exists() && System.currentTimeMillis() - none.lastModified() > 24 * 3600_000L) none.delete()
                if (img.exists()) bmp = BitmapFactory.decodeFile(img.path)
                else if (!none.exists()) {
                    // 1. Musik (Interpret + Titel), 2. Podcast (Album = Sendung, sonst Interpret)
                    val src = words("${t.title} ${t.artist} ${t.album}")
                    val song = listOf(t.artist, clean(t.title)).filter { it.isNotBlank() }.joinToString(" ")
                    val show = t.album.ifBlank { t.artist }
                    val searches = mutableListOf(
                        "https://itunes.apple.com/search?media=music&entity=song&limit=8&term=" +
                            URLEncoder.encode(song, "UTF-8") to false)
                    // YouTube-Apps: Titel oft „Interpret - Lied (Official Video)“, Interpret = Kanal
                    val ct = clean(t.title)
                    if (ct.contains(" - ")) searches += "https://itunes.apple.com/search?media=music&entity=song&limit=8&term=" +
                        URLEncoder.encode(ct.replace(" - ", " "), "UTF-8") to false
                    if (show.isNotBlank()) searches += "https://itunes.apple.com/search?media=podcast&entity=podcast&limit=5&term=" +
                        URLEncoder.encode(show, "UTF-8") to true
                    // Podcasts liefern oft Interpret = Album = Sendungsname → Podcast zuerst suchen
                    if (t.artist.isNotBlank() && t.artist.equals(t.album, ignoreCase = true)) searches.reverse()
                    var art = ""
                    var answered = false
                    for ((u, podcast) in searches) {
                        val json = get(u)?.toString(Charsets.UTF_8) ?: continue
                        answered = true
                        val res = JSONObject(json).optJSONArray("results") ?: continue
                        for (i in 0 until res.length()) {
                            val o = res.getJSONObject(i)
                            // Sendungsname muss fast ganz im Titel/Interpret/Album stehen,
                            // sonst passt „Manteca Nius Cast“ zu „NIUS“
                            val ok = if (podcast) covered(words(o.optString("collectionName")), src) >= 0.8
                            else covered(words(clean(o.optString("trackName"))), src) >= 0.8 &&
                                covered(words(o.optString("artistName")), src) >= 0.5
                            if (ok) {
                                art = o.optString("artworkUrl600", "").ifBlank { o.optString("artworkUrl100", "") }
                                if (art.isNotBlank()) break
                            }
                        }
                        if (art.isNotBlank()) break
                    }
                    if (art.isNotBlank()) {
                        val big = art.replace("100x100bb", "600x600bb")
                        val bytes = get(big) ?: get(art)
                        if (bytes != null) {
                            img.writeBytes(bytes)
                            bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                        }
                    } else {
                        // 3. YouTube: Tubee/Green Tuber schicken den Videotitel → Vorschaubild
                        val yt = youtube(t)
                        if (yt != null) {
                            val (bytes, b) = yt
                            img.writeBytes(bytes)
                            bmp = b
                        } else if (answered) none.writeText("")
                    }
                }
                if (bmp != null) MediaHub.radioArt(t, bmp)
                if (bmp != null && MediaHub.track == t && MediaHub.art == null) {
                    MediaHub.art = bmp
                    MediaHub.changed()
                }
            } catch (_: Exception) { }
        }
    }

    private const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36"
    private val ytItem = Regex("\"videoRenderer\":\\{\"videoId\":\"([A-Za-z0-9_-]{11})\"")
    private val ytTitle = Regex("\"title\":\\{\"runs\":\\[\\{\"text\":\"((?:[^\"\\\\]|\\\\.)*)\"")

    /** Sucht den Titel auf YouTube, nimmt das erste Video mit passendem Titel und liefert dessen Vorschaubild. */
    private fun youtube(t: Track): Pair<ByteArray, Bitmap>? {
        val want = words(t.title)
        if (want.size < 2) return null
        val q = if (t.artist.isNotBlank() && !t.title.contains(t.artist, true)) "${t.title} ${t.artist}" else t.title
        val html = get("https://www.youtube.com/results?hl=de&search_query=" + URLEncoder.encode(q, "UTF-8"), browser = true)
            ?.toString(Charsets.UTF_8) ?: return null
        var id: String? = null
        for ((n, m) in ytItem.findAll(html).withIndex()) {
            if (n >= 6) break
            val tm = ytTitle.find(html.substring(m.range.last, minOf(html.length, m.range.last + 3000))) ?: continue
            val title = try { JSONObject("{\"t\":\"${tm.groupValues[1]}\"}").getString("t") } catch (_: Exception) { tm.groupValues[1] }
            if (covered(want, words(title)) >= 0.7) { id = m.groupValues[1]; break }
        }
        if (id == null) return null
        for (name in listOf("maxresdefault", "hqdefault")) {
            val bytes = get("https://i.ytimg.com/vi/$id/$name.jpg") ?: continue
            var b = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: continue
            // hqdefault ist 4:3 mit schwarzen Balken oben und unten → auf 16:9 zuschneiden
            if (b.height * 4 >= b.width * 3 - 4) {
                val h = b.width * 9 / 16
                b = Bitmap.createBitmap(b, 0, (b.height - h) / 2, b.width, h)
                val out = java.io.ByteArrayOutputStream()
                b.compress(Bitmap.CompressFormat.JPEG, 90, out)
                return out.toByteArray() to b
            }
            return bytes to b
        }
        return null
    }

    /** Klammerzusätze wie „(Official Video)“, „[HD]“, „feat. …“ entfernen. */
    private fun clean(s: String): String =
        s.replace(Regex("[(\\[{][^)\\]}]*[)\\]}]"), " ")
            .replace(Regex("(?i)\\b(feat|ft|featuring)\\b.*"), " ")
            .replace(Regex("(?i)\\b(official|video|audio|lyrics?|music|hd|4k|remaster(ed)?)\\b"), " ")
            .replace(Regex("\\s+"), " ").trim()

    private val stop = setOf("the", "a", "an", "and", "der", "die", "das", "und", "of", "von", "to", "in", "-")

    private fun words(s: String): Set<String> =
        s.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").split(" ")
            .filter { it.isNotBlank() && it !in stop }.toSet()

    /** Anteil der Wörter aus [need], die in [have] vorkommen (0 wenn [need] leer). */
    private fun covered(need: Set<String>, have: Set<String>): Double =
        if (need.isEmpty()) 0.0 else need.count { it in have }.toDouble() / need.size

    private fun get(url: String, browser: Boolean = false): ByteArray? {
        val c = URL(url).openConnection() as HttpURLConnection
        return try {
            c.connectTimeout = 6000; c.readTimeout = 10000
            if (browser) {
                c.setRequestProperty("User-Agent", UA)
                c.setRequestProperty("Accept-Language", "de-DE,de;q=0.9")
                c.setRequestProperty("Cookie", "SOCS=CAI; CONSENT=YES+1")
            } else c.setRequestProperty("User-Agent", "VigoStart/1.0")
            if (c.responseCode == 200) c.inputStream.use { it.readBytes() } else null
        } catch (_: Exception) { null } finally { c.disconnect() }
    }
}
