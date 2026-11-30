package com.lorris.mediacontrol

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/**
 * Follows every active media session on the phone (Brave, Spotify, VLC, YouTube...) and keeps
 * the one that matters: the one playing, else the last one used. Main thread only.
 */
object MediaHub {
    data class State(
        val access: Boolean = false,
        val active: Boolean = false,
        val packageName: String? = null,
        val appLabel: String = "",
        val title: String = "",
        val artist: String = "",
        val art: Bitmap? = null,
        val durationMs: Long = 0L,
        val playing: Boolean = false,
        val positionMs: Long = 0L,
        val positionUpdatedAt: Long = 0L,
        val speed: Float = 1f,
        val actions: Long = 0L,
    ) {
        /** Where playback is now, extrapolated from the last update. */
        fun positionNow(): Long {
            if (!active) return 0L
            var p = positionMs
            if (playing && positionUpdatedAt > 0L) {
                p += ((SystemClock.elapsedRealtime() - positionUpdatedAt) * speed).toLong()
            }
            if (durationMs > 0L) p = p.coerceAtMost(durationMs)
            return p.coerceAtLeast(0L)
        }
    }

    /** A pause longer than this starts a new continuous-playback count. */
    private const val RESET_AFTER_MS = 5 * 60_000L

    var state = State()
        private set

    private val listeners = LinkedHashSet<(State) -> Unit>()
    private val main = Handler(Looper.getMainLooper())
    private var app: Context? = null
    private var component: ComponentName? = null
    private var listeningForSessions = false
    private var access = false
    private var controllers: List<MediaController> = emptyList()
    private var current: MediaController? = null
    private val watched = HashMap<MediaSession.Token, Pair<MediaController, MediaController.Callback>>()
    private val labels = HashMap<String, String>()

    // Continuous playback counter ("session log").
    private var accumulatedMs = 0L
    private var playingSince = 0L
    private var pausedAt = 0L
    private val seenTitles = LinkedHashSet<String>()

    private val sessionsChanged = MediaSessionManager.OnActiveSessionsChangedListener { list ->
        setControllers(list.orEmpty())
    }

    fun init(context: Context) {
        if (app != null) return
        val a = context.applicationContext
        app = a
        component = ComponentName(a, MediaListenerService::class.java)
    }

    fun addListener(context: Context, l: (State) -> Unit) {
        init(context)
        listeners += l
        refresh()
        l(state)
    }

    fun removeListener(l: (State) -> Unit) {
        listeners -= l
    }

    fun hasAccess(): Boolean {
        val a = app ?: return false
        val comp = component ?: return false
        return a.getSystemService(NotificationManager::class.java)?.isNotificationListenerAccessGranted(comp) == true
    }

    /** Re-reads the sessions; call after Notification access may have changed. */
    fun refresh() {
        val a = app ?: return
        val comp = component ?: return
        val msm = a.getSystemService(MediaSessionManager::class.java) ?: return
        if (!hasAccess()) {
            if (listeningForSessions) {
                try {
                    msm.removeOnActiveSessionsChangedListener(sessionsChanged)
                } catch (e: Exception) {
                    // Not registered any more.
                }
                listeningForSessions = false
            }
            access = false
            setControllers(emptyList())
            return
        }
        try {
            if (!listeningForSessions) {
                msm.addOnActiveSessionsChangedListener(sessionsChanged, comp, main)
                listeningForSessions = true
            }
            access = true
            setControllers(msm.getActiveSessions(comp).orEmpty())
        } catch (e: SecurityException) {
            AppLog.i("Sessions média refusées : ${e.message}")
            access = false
            setControllers(emptyList())
        }
    }

    private fun setControllers(list: List<MediaController>) {
        val tokens = list.map { it.sessionToken }.toSet()
        for (token in watched.keys.filter { it !in tokens }) {
            watched.remove(token)?.let { (controller, callback) -> controller.unregisterCallback(callback) }
        }
        for (c in list) {
            if (watched.containsKey(c.sessionToken)) continue
            val callback = object : MediaController.Callback() {
                override fun onPlaybackStateChanged(state: PlaybackState?) {
                    pick()
                }

                override fun onMetadataChanged(metadata: MediaMetadata?) {
                    pick()
                }

                override fun onSessionDestroyed() {
                    refresh()
                }
            }
            c.registerCallback(callback, main)
            watched[c.sessionToken] = c to callback
        }
        controllers = list.map { watched[it.sessionToken]?.first ?: it }
        pick()
    }

    private fun pick() {
        val list = controllers
        val playing = list.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
        val kept = current?.let { cur -> list.firstOrNull { it.sessionToken == cur.sessionToken } }
        current = playing ?: kept ?: list.firstOrNull()
        publish(build(current))
    }

    private fun build(c: MediaController?): State {
        if (c == null) return State(access = access)
        val md = c.metadata
        val ps = c.playbackState
        val s = ps?.state ?: PlaybackState.STATE_NONE
        return State(
            access = true,
            active = true,
            packageName = c.packageName,
            appLabel = label(c.packageName),
            title = md?.getString(MediaMetadata.METADATA_KEY_TITLE)
                ?: md?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
                ?: "",
            artist = md?.getString(MediaMetadata.METADATA_KEY_ARTIST)
                ?: md?.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)
                ?: md?.getString(MediaMetadata.METADATA_KEY_ALBUM)
                ?: "",
            art = md?.getBitmap(MediaMetadata.METADATA_KEY_ART)
                ?: md?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: md?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON),
            durationMs = (md?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L).coerceAtLeast(0L),
            playing = s == PlaybackState.STATE_PLAYING || s == PlaybackState.STATE_BUFFERING,
            positionMs = ps?.position ?: 0L,
            positionUpdatedAt = ps?.lastPositionUpdateTime ?: 0L,
            speed = ps?.playbackSpeed ?: 1f,
            actions = ps?.actions ?: 0L,
        )
    }

    private fun label(packageName: String): String = labels.getOrPut(packageName) {
        try {
            val pm = app!!.packageManager
            @Suppress("DEPRECATION")
            pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
        } catch (e: Exception) {
            packageName.substringAfterLast('.').replaceFirstChar { it.uppercase() }
        }
    }

    private fun publish(s: State) {
        countPlayback(s)
        state = s
        for (l in listeners.toList()) l(s)
    }

    private fun countPlayback(s: State) {
        val now = SystemClock.elapsedRealtime()
        if (s.playing) {
            if (playingSince == 0L) {
                if (pausedAt != 0L && now - pausedAt > RESET_AFTER_MS) {
                    accumulatedMs = 0L
                    seenTitles.clear()
                }
                playingSince = now
            }
            if (s.title.isNotBlank()) seenTitles += s.title
        } else if (playingSince != 0L) {
            accumulatedMs += now - playingSince
            playingSince = 0L
            pausedAt = now
        }
    }

    /** Continuous playback time: it pauses with the media, and restarts after a long pause. */
    fun sessionPlayMs(): Long {
        val live = if (playingSince != 0L) SystemClock.elapsedRealtime() - playingSince else 0L
        return accumulatedMs + live
    }

    /** How many different titles played during that time. */
    fun sessionItems(): Int = seenTitles.size

    // Controls

    fun playPause() {
        val c = current ?: return
        if (state.playing) c.transportControls.pause() else c.transportControls.play()
    }

    fun next() {
        current?.transportControls?.skipToNext()
    }

    fun previous() {
        current?.transportControls?.skipToPrevious()
    }

    fun seekBy(deltaMs: Long) {
        val c = current ?: return
        var target = (state.positionNow() + deltaMs).coerceAtLeast(0L)
        if (state.durationMs > 0L) target = target.coerceAtMost(state.durationMs)
        c.transportControls.seekTo(target)
    }

    fun seekToFraction(fraction: Float) {
        val d = state.durationMs
        if (d <= 0L) return
        current?.transportControls?.seekTo((d * fraction.coerceIn(0f, 1f)).toLong())
    }

    fun canNext(): Boolean = state.active && (state.actions and PlaybackState.ACTION_SKIP_TO_NEXT) != 0L

    fun canPrevious(): Boolean = state.active && (state.actions and PlaybackState.ACTION_SKIP_TO_PREVIOUS) != 0L
}
