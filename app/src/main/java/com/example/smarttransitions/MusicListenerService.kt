package com.example.smarttransitions

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max

/**
 * Tracks active media playback via MediaSessionManager + MediaController.Callback so pause, stop,
 * track-end, and swiped-away sessions (e.g. YouTube, Spotify, Salt Player) are detected immediately
 * even when players update MediaSession state without re-posting notifications.
 */
class MusicListenerService : NotificationListenerService() {

    companion object {
        const val ACTION_MUSIC_UPDATE = "SMART_TRANSITIONS_MUSIC_UPDATE"
        const val ACTION_MUSIC_SYNC_REQUEST = "SMART_TRANSITIONS_MUSIC_SYNC_REQUEST"
        const val EXTRA_VERIFY_ONLY = "verify_only"
        // Re-check album art hash for 4s after track changes to catch late-loading streaming covers.
        private const val LATE_ART_GRACE_MS = 4000L
        // Hold steady across brief track-skip buffering spikes before treating playback as stopped.
        private const val BUFFERING_GRACE_MS = 2500L
    }

    private data class TrackedSession(
        val controller: MediaController,
        val callback: MediaController.Callback
    )

    // Auto-expiring single-thread disk writer (0 idle threads after 15s of inactivity).
    private val ioExecutor = ThreadPoolExecutor(1, 1, 15L, TimeUnit.SECONDS, LinkedBlockingQueue()).apply {
        allowCoreThreadTimeOut(true)
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val stateSeq = AtomicLong(0L)

    // All session map & tracking state below is mutated strictly on mainHandler.
    private val trackedSessions = LinkedHashMap<MediaSession.Token, TrackedSession>()
    private var mediaSessionManager: MediaSessionManager? = null
    private var isSessionsListenerRegistered = false
    private var isSyncReceiverRegistered = false
    private var isPrefsListenerRegistered = false
    private var isConnected = false

    private var activePlayingToken: MediaSession.Token? = null
    private var lastTrackKey: String? = null
    private var lastArtHash: Long = 0L
    private var lastTrackChangeElapsedMs: Long = 0L
    private var lastPlayingState: Boolean = false

    private val bufferingTimeoutRunnable = Runnable {
        evaluateActiveSessions(forceBroadcast = false, allowBufferingGrace = false)
    }

    private val activeSessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
        syncTrackedControllers(controllers.orEmpty())
        evaluateActiveSessions(forceBroadcast = false)
    }

    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "music_background") {
            mainHandler.post {
                if (!isConnected) return@post
                if (isMusicBackgroundEnabled()) {
                    attachMediaSessions()
                    resetTrackedState()
                    evaluateActiveSessions(forceBroadcast = true)
                } else {
                    detachMediaSessions()
                    stopAndClearState(broadcastStop = true)
                }
            }
        }
    }

    private val syncReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val verifyOnly = intent?.getBooleanExtra(EXTRA_VERIFY_ONLY, false) ?: false
            mainHandler.post {
                if (!isMusicBackgroundEnabled()) {
                    detachMediaSessions()
                    stopAndClearState(broadcastStop = true)
                    return@post
                }
                if (isConnected) {
                    attachMediaSessions()
                    refreshSessionsFromManager()
                }
                if (!verifyOnly) {
                    // Fresh sync (e.g. engine startup or toggled ON mid-song): force cover delivery.
                    resetTrackedState()
                    evaluateActiveSessions(forceBroadcast = true)
                } else {
                    // Self-heal check on Lock Screen wake: stay silent if same track is still playing,
                    // or immediately clear if playback stopped silently.
                    evaluateActiveSessions(forceBroadcast = false, broadcastStopEvenIfIdle = true)
                }
            }
        }
    }

    private fun isMusicBackgroundEnabled(): Boolean {
        return getSharedPreferences("WallpaperPrefs", Context.MODE_PRIVATE)
            .getBoolean("music_background", false)
    }

    private fun resetTrackedState() {
        mainHandler.removeCallbacks(bufferingTimeoutRunnable)
        activePlayingToken = null
        lastTrackKey = null
        lastArtHash = 0L
        lastTrackChangeElapsedMs = 0L
        lastPlayingState = false
    }

    private fun stopAndClearState(broadcastStop: Boolean) {
        val wasPlaying = lastPlayingState
        stateSeq.incrementAndGet()
        resetTrackedState()
        if (broadcastStop || wasPlaying) {
            broadcastMusicState(false, null)
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        mainHandler.post {
            isConnected = true
            if (!isSyncReceiverRegistered) {
                val filter = IntentFilter(ACTION_MUSIC_SYNC_REQUEST)
                registerReceiver(syncReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
                isSyncReceiverRegistered = true
            }
            if (!isPrefsListenerRegistered) {
                getSharedPreferences("WallpaperPrefs", Context.MODE_PRIVATE)
                    .registerOnSharedPreferenceChangeListener(prefsListener)
                isPrefsListenerRegistered = true
            }
            if (isMusicBackgroundEnabled()) {
                attachMediaSessions()
                evaluateActiveSessions(forceBroadcast = true)
            }
        }
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        mainHandler.post {
            isConnected = false
            detachMediaSessions()
            unregisterReceiversSafe()
            stopAndClearState(broadcastStop = true)
        }
    }

    override fun onDestroy() {
        isConnected = false
        mainHandler.removeCallbacksAndMessages(null)
        detachMediaSessions()
        unregisterReceiversSafe()
        resetTrackedState()
        ioExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun unregisterReceiversSafe() {
        if (isSyncReceiverRegistered) {
            try { unregisterReceiver(syncReceiver) } catch (_: Exception) {}
            isSyncReceiverRegistered = false
        }
        if (isPrefsListenerRegistered) {
            try {
                getSharedPreferences("WallpaperPrefs", Context.MODE_PRIVATE)
                    .unregisterOnSharedPreferenceChangeListener(prefsListener)
            } catch (_: Exception) {}
            isPrefsListenerRegistered = false
        }
    }

    private fun attachMediaSessions() {
        if (isSessionsListenerRegistered) return
        val mgr = mediaSessionManager ?: (getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager)
            ?.also { mediaSessionManager = it } ?: return
        val component = ComponentName(this, MusicListenerService::class.java)
        try {
            mgr.addOnActiveSessionsChangedListener(activeSessionsListener, component, mainHandler)
            isSessionsListenerRegistered = true
            syncTrackedControllers(mgr.getActiveSessions(component))
        } catch (_: SecurityException) {
            // Notification access may have just been revoked; stay safe without crashing.
            isSessionsListenerRegistered = false
        } catch (_: Exception) {}
    }

    private fun refreshSessionsFromManager() {
        val mgr = mediaSessionManager ?: return
        val component = ComponentName(this, MusicListenerService::class.java)
        try {
            syncTrackedControllers(mgr.getActiveSessions(component))
        } catch (_: Exception) {}
    }

    private fun detachMediaSessions() {
        mainHandler.removeCallbacks(bufferingTimeoutRunnable)
        if (isSessionsListenerRegistered) {
            try {
                mediaSessionManager?.removeOnActiveSessionsChangedListener(activeSessionsListener)
            } catch (_: Exception) {}
            isSessionsListenerRegistered = false
        }
        trackedSessions.values.forEach { entry ->
            try { entry.controller.unregisterCallback(entry.callback) } catch (_: Exception) {}
        }
        trackedSessions.clear()
    }

    private fun syncTrackedControllers(controllers: List<MediaController>) {
        val nextMap = LinkedHashMap<MediaSession.Token, TrackedSession>(controllers.size)
        for (controller in controllers) {
            val token = controller.sessionToken
            val existing = trackedSessions.remove(token)
            if (existing != null) {
                nextMap[token] = existing
            } else {
                val cb = object : MediaController.Callback() {
                    override fun onPlaybackStateChanged(state: PlaybackState?) {
                        evaluateActiveSessions(forceBroadcast = false)
                    }

                    override fun onMetadataChanged(metadata: MediaMetadata?) {
                        evaluateActiveSessions(forceBroadcast = false)
                    }

                    override fun onSessionDestroyed() {
                        trackedSessions.remove(token)?.let { dead ->
                            try { dead.controller.unregisterCallback(dead.callback) } catch (_: Exception) {}
                        }
                        evaluateActiveSessions(forceBroadcast = false)
                    }
                }
                try {
                    controller.registerCallback(cb, mainHandler)
                    nextMap[token] = TrackedSession(controller, cb)
                } catch (_: Exception) {}
            }
        }
        // Unregister callbacks for sessions that are no longer active.
        trackedSessions.values.forEach { stale ->
            try { stale.controller.unregisterCallback(stale.callback) } catch (_: Exception) {}
        }
        trackedSessions.clear()
        trackedSessions.putAll(nextMap)
    }

    // Backup hooks for players whose notification changes ahead of MediaSessionManager updates.
    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        super.onNotificationPosted(sbn)
        if (!isMusicBackgroundEnabled()) return
        val notification = sbn?.notification ?: return
        val token = getMediaSessionToken(notification) ?: return
        mainHandler.post {
            if (!isMusicBackgroundEnabled()) return@post
            if (isConnected) attachMediaSessions()
            if (!trackedSessions.containsKey(token)) {
                try {
                    val controller = MediaController(this, token)
                    val merged = trackedSessions.values.map { it.controller } + controller
                    syncTrackedControllers(merged)
                } catch (_: Exception) {}
            }
            evaluateActiveSessions(forceBroadcast = false)
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        super.onNotificationRemoved(sbn)
        if (!isMusicBackgroundEnabled()) return
        val notification = sbn?.notification ?: return
        if (getMediaSessionToken(notification) == null) return
        mainHandler.post {
            if (isConnected) refreshSessionsFromManager()
            evaluateActiveSessions(forceBroadcast = false)
        }
    }

    private fun getMediaSessionToken(notification: android.app.Notification): MediaSession.Token? {
        return notification.extras.getParcelable(
            android.app.Notification.EXTRA_MEDIA_SESSION,
            MediaSession.Token::class.java
        )
    }

    private fun isTransientPlaybackState(state: Int?): Boolean {
        return state == PlaybackState.STATE_BUFFERING ||
            state == PlaybackState.STATE_CONNECTING ||
            state == PlaybackState.STATE_SKIPPING_TO_NEXT ||
            state == PlaybackState.STATE_SKIPPING_TO_PREVIOUS ||
            state == PlaybackState.STATE_SKIPPING_TO_QUEUE_ITEM ||
            state == PlaybackState.STATE_FAST_FORWARDING ||
            state == PlaybackState.STATE_REWINDING
    }

    private fun evaluateActiveSessions(
        forceBroadcast: Boolean,
        allowBufferingGrace: Boolean = true,
        broadcastStopEvenIfIdle: Boolean = false
    ) {
        if (!isMusicBackgroundEnabled()) {
            detachMediaSessions()
            stopAndClearState(broadcastStop = broadcastStopEvenIfIdle)
            return
        }

        val controllers = trackedSessions.values.map { it.controller }

        // Prefer the first actively PLAYING session (ordered by MediaSessionManager priority).
        val playingController = controllers.firstOrNull { ctrl ->
            try {
                ctrl.playbackState?.state == PlaybackState.STATE_PLAYING
            } catch (_: Exception) {
                false
            }
        }

        if (playingController != null) {
            mainHandler.removeCallbacks(bufferingTimeoutRunnable)
            handlePlayingController(playingController, forceBroadcast)
            return
        }

        // If the currently displayed session briefly enters BUFFERING/SKIPPING between tracks,
        // hold steady for up to BUFFERING_GRACE_MS so rapid skips never flicker to the lock wallpaper.
        if (allowBufferingGrace && lastPlayingState && activePlayingToken != null) {
            val activeCtrl = trackedSessions[activePlayingToken]?.controller
            val activeState = try { activeCtrl?.playbackState?.state } catch (_: Exception) { null }
            if (isTransientPlaybackState(activeState)) {
                mainHandler.removeCallbacks(bufferingTimeoutRunnable)
                mainHandler.postDelayed(bufferingTimeoutRunnable, BUFFERING_GRACE_MS)
                return
            }
        }

        // No session is playing (paused, stopped, ended, or swiped closed) -> clear immediately.
        mainHandler.removeCallbacks(bufferingTimeoutRunnable)
        if (lastPlayingState || forceBroadcast || broadcastStopEvenIfIdle) {
            stopAndClearState(broadcastStop = true)
        }
    }

    private fun handlePlayingController(controller: MediaController, forceBroadcast: Boolean) {
        try {
            val token = controller.sessionToken
            val metadata = controller.metadata
            val trackKey = buildTrackKey(metadata)
            val nowElapsed = SystemClock.elapsedRealtime()
            val sameSession = (token == activePlayingToken)

            // Skip Binder bitmap extraction on 1s seekbar ticks once the track and cover settle.
            if (!forceBroadcast &&
                lastPlayingState &&
                sameSession &&
                trackKey != null &&
                trackKey == lastTrackKey &&
                lastArtHash != 0L &&
                (nowElapsed - lastTrackChangeElapsedMs) > LATE_ART_GRACE_MS
            ) {
                return
            }

            val art = metadata?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: metadata?.getBitmap(MediaMetadata.METADATA_KEY_ART)
                ?: metadata?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)

            if (art == null) {
                // Keep tracking the active playing token so late onMetadataChanged() updates cleanly,
                // and pause/stop still clears any previous cover.
                activePlayingToken = token
                if (trackKey != lastTrackKey) {
                    lastTrackKey = trackKey
                    lastTrackChangeElapsedMs = nowElapsed
                }
                return
            }

            val artHash = computeFastArtHash(art)
            if (!forceBroadcast && lastPlayingState && sameSession && artHash == lastArtHash) {
                if (trackKey != null && lastTrackKey == null) {
                    lastTrackKey = trackKey
                    lastTrackChangeElapsedMs = nowElapsed
                }
                return
            }

            if (trackKey != lastTrackKey || !sameSession) {
                lastTrackChangeElapsedMs = nowElapsed
            }
            activePlayingToken = token
            lastPlayingState = true
            lastTrackKey = trackKey
            lastArtHash = artHash

            val seq = stateSeq.incrementAndGet()
            val fileStamp = System.currentTimeMillis()

            ioExecutor.execute {
                try {
                    if (stateSeq.get() != seq) return@execute
                    val fileName = "portada_${fileStamp}_${seq}.webp"
                    val file = File(cacheDir, fileName)
                    FileOutputStream(file).use { out ->
                        art.compress(Bitmap.CompressFormat.WEBP_LOSSY, 92, out)
                    }

                    // Clean stale cache files on ioExecutor before delivering the ordered broadcast on mainHandler.
                    if (stateSeq.get() == seq) {
                        cacheDir.listFiles()
                            ?.filter { it.name.startsWith("portada_") && it.name != fileName }
                            ?.forEach { it.delete() }
                        mainHandler.post {
                            if (stateSeq.get() == seq) {
                                broadcastMusicState(true, file.absolutePath)
                            }
                        }
                    } else {
                        file.delete()
                    }
                } catch (_: Exception) {}
            }
        } catch (_: Exception) {}
    }

    /**
     * Zero-allocation 64-bit FNV-1a perceptual hash sampled on a 16x16 grid.
     * Avoids retaining a full ~4 MB lastArtBitmap copy and running pixel-by-pixel sameAs().
     */
    private fun computeFastArtHash(bmp: Bitmap): Long {
        val w = bmp.width
        val h = bmp.height
        if (w <= 0 || h <= 0) return 0L
        var hash = -0x340d631b7bdddcdbL // FNV-1a 64-bit offset basis
        hash = (hash xor w.toLong()) * 0x100000001b3L
        hash = (hash xor h.toLong()) * 0x100000001b3L
        val stepX = max(1, w / 16)
        val stepY = max(1, h / 16)
        var y = stepY / 2
        while (y < h) {
            var x = stepX / 2
            while (x < w) {
                hash = (hash xor bmp.getPixel(x, y).toLong()) * 0x100000001b3L
                x += stepX
            }
            y += stepY
        }
        return if (hash == 0L) 1L else hash
    }

    private fun buildTrackKey(metadata: MediaMetadata?): String? {
        if (metadata == null) return null
        val mediaId = metadata.getString(MediaMetadata.METADATA_KEY_MEDIA_ID).orEmpty()
        val title = metadata.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty()
        val artist = metadata.getString(MediaMetadata.METADATA_KEY_ARTIST).orEmpty()
        val album = metadata.getString(MediaMetadata.METADATA_KEY_ALBUM).orEmpty()
        if (mediaId.isBlank() && title.isBlank() && artist.isBlank() && album.isBlank()) return null
        return "$mediaId|$title|$artist|$album"
    }

    private fun broadcastMusicState(isPlaying: Boolean, path: String?) {
        val intent = Intent(ACTION_MUSIC_UPDATE)
        intent.setPackage(packageName)
        intent.putExtra("is_playing", isPlaying)
        if (path != null) intent.putExtra("art_path", path)
        sendBroadcast(intent)
    }
}
