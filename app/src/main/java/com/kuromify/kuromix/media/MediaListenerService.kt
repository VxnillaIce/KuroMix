package com.kuromify.kuromix.media

import android.app.Notification
import android.content.ComponentName
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.view.KeyEvent
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.graphics.scale
import com.kuromify.kuromix.core.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/**
 * Notification access gives us the active media sessions (title, artist, art, position) and the
 * notification ticker that some players use for status-bar lyrics.
 */
class MediaListenerService : NotificationListenerService() {
    private var sessions: MediaSessionManager? = null
    private var controller: MediaController? = null
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var appsJob: Job? = null

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { pick(it) }

    private val callback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = publishTrack()
        override fun onPlaybackStateChanged(state: PlaybackState?) {
            publishPlayback()
            // a different session may have started playing
            sessions?.getActiveSessions(component())?.let { pick(it) }
        }
        override fun onSessionDestroyed() {
            sessions?.getActiveSessions(component())?.let { pick(it) }
        }
    }

    private fun component() = ComponentName(this, MediaListenerService::class.java)

    override fun onListenerConnected() {
        NowPlaying.listenerConnected.value = true
        NowPlaying.commandHandler = { cmd -> main.post { runCommand(cmd) } }
        val msm = getSystemService(MediaSessionManager::class.java)
        sessions = msm
        try {
            msm.addOnActiveSessionsChangedListener(sessionsListener, component(), main)
            pick(msm.getActiveSessions(component()))
        } catch (_: SecurityException) {
        }
        // re-pick when the music-app list changes
        appsJob?.cancel()
        appsJob = scope.launch {
            Settings.lyricsApps.flow.drop(1).collect {
                runCatching { sessions?.getActiveSessions(component()) }.getOrNull()?.let { pick(it) }
            }
        }
    }

    override fun onListenerDisconnected() {
        NowPlaying.listenerConnected.value = false
        NowPlaying.commandHandler = null
        appsJob?.cancel()
        sessions?.removeOnActiveSessionsChangedListener(sessionsListener)
        controller?.unregisterCallback(callback)
        controller = null
    }

    private fun allowed(c: MediaController): Boolean {
        val apps = Settings.lyricsApps.value
        return apps.isEmpty() || c.packageName in apps
    }

    private fun pick(list: List<MediaController>?) {
        val list = list.orEmpty().filter(::allowed)
        val best = list.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: list.firstOrNull { it.sessionToken == controller?.sessionToken }
            ?: list.firstOrNull()
        if (best?.sessionToken == controller?.sessionToken) return
        controller?.unregisterCallback(callback)
        controller = best
        best?.registerCallback(callback, main)
        publishTrack()
        publishPlayback()
    }

    private fun publishTrack() {
        val c = controller
        val md = c?.metadata
        if (c == null || md == null) {
            NowPlaying.track.value = null
            return
        }
        // Some players (e.g. BitChord) leave TITLE/ARTIST empty and only fill the description.
        fun pick(vararg v: CharSequence?) = v.firstOrNull { !it.isNullOrBlank() }?.toString()?.trim() ?: ""
        val desc = md.description
        val title = pick(
            md.getString(MediaMetadata.METADATA_KEY_TITLE),
            md.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE),
            desc?.title,
        )
        val artist = pick(
            md.getString(MediaMetadata.METADATA_KEY_ARTIST),
            md.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST),
            md.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE),
            desc?.subtitle,
        )
        val album = pick(md.getString(MediaMetadata.METADATA_KEY_ALBUM), desc?.description)
        val art = (md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: md.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: md.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON))?.let(::shrink)
        val t = Track(
            packageName = c.packageName,
            title = title,
            artist = artist,
            album = album,
            durationMs = md.getLong(MediaMetadata.METADATA_KEY_DURATION),
            art = art,
        )
        val old = NowPlaying.track.value
        if (old?.id != t.id) NowPlaying.ticker.value = null
        // keep previous art while the new one has not arrived for the same song
        NowPlaying.track.value = if (old?.id == t.id && t.art == null) t.copy(art = old.art) else t
    }

    private fun runCommand(cmd: String) {
        val c = controller ?: return
        when (cmd) {
            "restart" -> {
                c.transportControls.seekTo(0)
                // Some players (BitChord) ignore seeks from other apps; their "previous" restarts
                // the song once it is a few seconds in, so fall back to that.
                main.postDelayed({
                    if ((c.playbackState?.position ?: 0L) > 2500) mediaKey(c, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
                }, 500)
            }
            // a real "previous song", not "restart this one", when the player offers it
            "previous" -> notificationAction(c.packageName, Regex("(?i)previous (item|track|song)"))?.let { runCatching { it.send() } }
                ?: mediaKey(c, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            // Only the session's own custom action: the notification's custom-action buttons are
            // not safe to press from outside (in BitChord "Favorite" there toggled shuffle).
            "favorite" -> c.playbackState?.customActions?.firstOrNull(::isFavorite)
                ?.let { c.transportControls.sendCustomAction(it, it.extras) }
        }
    }

    private fun mediaKey(c: MediaController, code: Int) {
        c.dispatchMediaButtonEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        c.dispatchMediaButtonEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }

    /** A button on the player's own media notification (what the lock screen presses). */
    private fun notificationAction(pkg: String, title: Regex): android.app.PendingIntent? =
        runCatching { activeNotifications }.getOrNull().orEmpty()
            .filter { it.packageName == pkg }
            .flatMap { it.notification.actions.orEmpty().toList() }
            .firstOrNull { title.containsMatchIn(it.title ?: "") }
            ?.actionIntent

    private val favoriteWords = Regex("(?i)fav|like|heart|love|thumb")
    private val likedWords = Regex("(?i)unfav|unlike|un-like|remove|liked|favou?rited|saved|undo|dislike")

    private fun isFavorite(a: PlaybackState.CustomAction) =
        favoriteWords.containsMatchIn(a.name ?: "") || favoriteWords.containsMatchIn(a.action ?: "")

    private fun publishPlayback() {
        val s = controller?.playbackState
        NowPlaying.favorite.value = s?.customActions?.firstOrNull(::isFavorite)?.let { a ->
            val name = a.name?.toString().orEmpty()
            FavoriteAction(name, likedWords.containsMatchIn(name))
        }
        NowPlaying.playback.value = if (s == null) Playback() else Playback(
            playing = s.state == PlaybackState.STATE_PLAYING,
            positionMs = s.position,
            updatedAt = if (s.lastPositionUpdateTime > 0) s.lastPositionUpdateTime else SystemClock.elapsedRealtime(),
            speed = if (s.playbackSpeed > 0f) s.playbackSpeed else 1f,
        )
    }

    private fun shrink(b: Bitmap): Bitmap {
        val max = 600
        if (b.width <= max && b.height <= max) return b
        val f = max.toFloat() / maxOf(b.width, b.height)
        return b.scale((b.width * f).toInt().coerceAtLeast(1), (b.height * f).toInt().coerceAtLeast(1))
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val n = sbn.notification ?: return
        // Flyme/"status bar lyrics" protocol used by many players.
        val showTicker = n.flags and FLAG_ALWAYS_SHOW_TICKER != 0 || n.flags and FLAG_ONLY_UPDATE_TICKER != 0
        if (!showTicker) return
        val text = n.tickerText?.toString()?.trim().orEmpty()
        if (text.isEmpty()) return
        val playingPkg = controller?.packageName
        if (playingPkg != null && playingPkg != sbn.packageName) return
        NowPlaying.ticker.value = TickerLine(text, sbn.packageName, SystemClock.elapsedRealtime())
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        if (sbn.notification?.category == Notification.CATEGORY_TRANSPORT &&
            NowPlaying.ticker.value?.packageName == sbn.packageName
        ) NowPlaying.ticker.value = null
    }

    companion object {
        const val FLAG_ALWAYS_SHOW_TICKER = 0x01000000
        const val FLAG_ONLY_UPDATE_TICKER = 0x02000000
    }
}
