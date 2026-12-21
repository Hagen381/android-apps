package com.molloy.vigo

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.notification.NotificationListenerService

/**
 * Liest über den Benachrichtigungszugriff die aktiven Mediensitzungen aus
 * (Titel, Interpret, Album, Cover, Zeit) und steuert sie.
 * Zusätzlich: ältere „metachanged“-Broadcasts, die manche Player senden.
 */
class MediaListener : NotificationListenerService() {
    private var msm: MediaSessionManager? = null
    private var current: MediaController? = null
    private val main = Handler(Looper.getMainLooper())

    private val callback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = pushMeta(metadata)
        override fun onPlaybackStateChanged(state: PlaybackState?) {
            pushState(state)
            if (state?.state == PlaybackState.STATE_PLAYING) return
            pick(null)
        }
        override fun onSessionDestroyed() { current = null; pick(null) }
    }

    private val sessionsListener =
        MediaSessionManager.OnActiveSessionsChangedListener { list -> pick(list) }

    private val metaReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (current != null) return
            val t = Track(
                title = i.getStringExtra("track") ?: "",
                artist = realMeta(i.getStringExtra("artist")),
                album = realMeta(i.getStringExtra("album")),
                duration = i.getLongExtra("duration", 0L)
            )
            if (t.title.isNotBlank()) MediaHub.updateTrack(this@MediaListener, t, null)
            if (i.hasExtra("playing")) {
                MediaHub.updateState(i.getBooleanExtra("playing", false),
                    i.getLongExtra("position", 0L), SystemClock.elapsedRealtime(), 1f)
            }
        }
    }

    override fun onListenerConnected() {
        MediaHub.listenerConnected = true
        val cn = ComponentName(this, MediaListener::class.java)
        val m = getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
        msm = m
        try {
            m.addOnActiveSessionsChangedListener(sessionsListener, cn, main)
            pick(m.getActiveSessions(cn))
        } catch (_: SecurityException) { }
        val f = IntentFilter().apply {
            addAction("com.android.music.metachanged")
            addAction("com.android.music.playstatechanged")
        }
        registerReceiver(metaReceiver, f)
        MediaHub.changed()
    }

    override fun onListenerDisconnected() {
        MediaHub.listenerConnected = false
        try { msm?.removeOnActiveSessionsChangedListener(sessionsListener) } catch (_: Exception) { }
        try { unregisterReceiver(metaReceiver) } catch (_: Exception) { }
        current?.unregisterCallback(callback)
        current = null
        MediaHub.controller = null
    }

    private fun pick(given: List<MediaController>?) {
        val m = msm ?: return
        val list = given ?: try {
            m.getActiveSessions(ComponentName(this, MediaListener::class.java))
        } catch (_: SecurityException) { emptyList() }
        val best = list.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: list.firstOrNull { it.sessionToken == current?.sessionToken }
            ?: list.firstOrNull()
        if (best != null && best.sessionToken == current?.sessionToken) return
        current?.unregisterCallback(callback)
        current = best
        MediaHub.controller = best
        MediaHub.radioSource(best?.packageName ?: "")
        if (best != null) {
            best.registerCallback(callback, main)
            pushMeta(best.metadata)
            pushState(best.playbackState)
        } else MediaHub.changed()
    }

    private fun pushMeta(m: MediaMetadata?) {
        if (m == null) return
        val artist = realMeta(m.getString(MediaMetadata.METADATA_KEY_ARTIST))
            .ifEmpty { realMeta(m.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)) }
        val t = Track(
            title = m.getString(MediaMetadata.METADATA_KEY_TITLE)
                ?: m.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE) ?: "",
            artist = artist,
            album = realMeta(m.getString(MediaMetadata.METADATA_KEY_ALBUM)),
            duration = m.getLong(MediaMetadata.METADATA_KEY_DURATION)
        )
        val bmp: Bitmap? = m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: m.getBitmap(MediaMetadata.METADATA_KEY_ART)
        MediaHub.updateTrack(this, t, bmp)
    }

    private fun pushState(s: PlaybackState?) {
        if (s == null) return
        MediaHub.updateState(s.state == PlaybackState.STATE_PLAYING, s.position,
            s.lastPositionUpdateTime, s.playbackSpeed)
    }
}
