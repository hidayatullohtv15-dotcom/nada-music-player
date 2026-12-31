package com.aep.nadamusicplayer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.media.app.NotificationCompat.MediaStyle
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.abs

class MediaControlService : Service() {

    private lateinit var mediaSession: MediaSessionCompat
    private lateinit var notificationManager: NotificationManager

    private val handler = Handler(Looper.getMainLooper())
    private var detachRunnable: Runnable? = null
    private var serviceWakeLock: PowerManager.WakeLock? = null

    private var fallbackBitmap: Bitmap? = null
    private var currentArtBitmap: Bitmap? = null
    private var currentTitle = "Nada Music Player"
    private var currentArtist = "NADA Ruang Dengar"
    @Volatile private var currentArtUrl = ""
    private var currentlyPlaying = false
    private var currentBuffering = false
    private var currentPositionMs = 0L
    private var currentDurationMs = 0L
    private var currentRate = 1f
    private var lastReportedPosMs = 0L
    private var lastReportedAtMs = 0L
    private var lastNotifKey = ""
    @Volatile private var isServiceDestroyed = false

    companion object {
        private const val CHANNEL_ID = "nada_media_playback"
        private const val NOTIF_ID = 4101
        private const val TRANSITION_GRACE_MS = 20_000L

        const val ACTION_UPDATE = "com.aep.nadamusicplayer.ACTION_UPDATE"
        const val ACTION_PLAY = "com.aep.nadamusicplayer.ACTION_PLAY"
        const val ACTION_PAUSE = "com.aep.nadamusicplayer.ACTION_PAUSE"
        const val ACTION_NEXT = "com.aep.nadamusicplayer.ACTION_NEXT"
        const val ACTION_PREV = "com.aep.nadamusicplayer.ACTION_PREV"
        const val ACTION_STOP = "com.aep.nadamusicplayer.ACTION_STOP"

        private const val EXTRA_TITLE = "title"
        private const val EXTRA_ARTIST = "artist"
        private const val EXTRA_ART_URL = "art_url"
        private const val EXTRA_PLAYING = "playing"
        private const val EXTRA_KEEP_ALIVE = "keep_alive"
        private const val EXTRA_POSITION = "position"
        private const val EXTRA_DURATION = "duration"
        private const val EXTRA_RATE = "rate"
        private const val EXTRA_EXPECT_FGS = "expect_fgs"

        @Volatile var isRunning: Boolean = false
        var onMediaAction: ((action: String, seekMs: Long) -> Unit)? = null

        fun sendUpdate(
            context: Context,
            title: String,
            artist: String,
            artworkUrl: String,
            isPlaying: Boolean,
            keepAlive: Boolean,
            positionMs: Long,
            durationMs: Long,
            playbackRate: Float
        ) {
            val needFgs = (isPlaying || keepAlive) && !isRunning
            val intent = Intent(context, MediaControlService::class.java).apply {
                action = ACTION_UPDATE
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_ARTIST, artist)
                putExtra(EXTRA_ART_URL, artworkUrl)
                putExtra(EXTRA_PLAYING, isPlaying)
                putExtra(EXTRA_KEEP_ALIVE, keepAlive)
                putExtra(EXTRA_POSITION, positionMs)
                putExtra(EXTRA_DURATION, durationMs)
                putExtra(EXTRA_RATE, playbackRate)
                putExtra(EXTRA_EXPECT_FGS, needFgs)
            }
            if (needFgs) {
                ContextCompat.startForegroundService(context, intent)
            } else {
                try {
                    context.startService(intent)
                } catch (_: Exception) {
                    if (isPlaying || keepAlive) {
                        intent.putExtra(EXTRA_EXPECT_FGS, true)
                        ContextCompat.startForegroundService(context, intent)
                    }
                }
            }
        }

        fun stop(context: Context) {
            if (!isRunning) return
            try {
                context.stopService(Intent(context, MediaControlService::class.java))
            } catch (_: Exception) {
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        isServiceDestroyed = false
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        ensureChannel()
        fallbackBitmap = BitmapFactory.decodeResource(resources, R.mipmap.ic_launcher)

        mediaSession = MediaSessionCompat(this, "NadaMusicPlayerSession").apply {
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() {
                    cancelDetach()
                    currentlyPlaying = true
                    currentBuffering = false
                    lastReportedAtMs = SystemClock.elapsedRealtime()
                    updatePlaybackState()
                    promoteToForeground(buildNotification())
                    onMediaAction?.invoke("play", 0L)
                }

                override fun onPause() {
                    detachForegroundNow()
                    onMediaAction?.invoke("pause", 0L)
                }

                override fun onSkipToNext() {
                    enterTransitionMode()
                    onMediaAction?.invoke("next", 0L)
                }

                override fun onSkipToPrevious() {
                    enterTransitionMode()
                    onMediaAction?.invoke("prev", 0L)
                }

                override fun onSeekTo(pos: Long) {
                    val safePos = pos.coerceAtLeast(0L)
                    currentPositionMs = safePos
                    lastReportedPosMs = safePos
                    lastReportedAtMs = SystemClock.elapsedRealtime()
                    updatePlaybackState()
                    onMediaAction?.invoke("seek", safePos)
                }

                override fun onStop() {
                    onMediaAction?.invoke("pause", 0L)
                    stopAndClear()
                }
            })
            isActive = true
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: return START_NOT_STICKY
        when (action) {
            ACTION_STOP -> {
                onMediaAction?.invoke("pause", 0L)
                stopAndClear()
                return START_NOT_STICKY
            }
            ACTION_PLAY -> {
                cancelDetach()
                currentlyPlaying = true
                currentBuffering = false
                lastReportedAtMs = SystemClock.elapsedRealtime()
                updatePlaybackState()
                promoteToForeground(buildNotification())
                onMediaAction?.invoke("play", 0L)
            }
            ACTION_PAUSE -> {
                detachForegroundNow()
                onMediaAction?.invoke("pause", 0L)
            }
            ACTION_NEXT -> {
                enterTransitionMode()
                onMediaAction?.invoke("next", 0L)
            }
            ACTION_PREV -> {
                enterTransitionMode()
                onMediaAction?.invoke("prev", 0L)
            }
            ACTION_UPDATE -> {
                val expectFgs = intent.getBooleanExtra(EXTRA_EXPECT_FGS, false)
                val newTitle = intent.getStringExtra(EXTRA_TITLE) ?: "Nada Music Player"
                val newArtist = intent.getStringExtra(EXTRA_ARTIST) ?: "NADA Ruang Dengar"
                val newArtUrl = intent.getStringExtra(EXTRA_ART_URL) ?: ""
                val newPlaying = intent.getBooleanExtra(EXTRA_PLAYING, false)
                val keepAlive = intent.getBooleanExtra(EXTRA_KEEP_ALIVE, false)
                val newPos = intent.getLongExtra(EXTRA_POSITION, 0L)
                val newDur = intent.getLongExtra(EXTRA_DURATION, 0L)
                val newRate = intent.getFloatExtra(EXTRA_RATE, 1f).let { if (it > 0f) it else 1f }

                val newBuffering = !newPlaying && keepAlive
                val metaChanged = newTitle != currentTitle || newArtist != currentArtist
                val durChanged = abs(newDur - currentDurationMs) > 1000L
                val playingChanged = newPlaying != currentlyPlaying
                val bufferingChanged = newBuffering != currentBuffering
                val artChanged = newArtUrl != currentArtUrl

                val now = SystemClock.elapsedRealtime()
                val expectedPos = lastReportedPosMs +
                    if (currentlyPlaying && lastReportedAtMs > 0L) ((now - lastReportedAtMs) * currentRate).toLong() else 0L
                val posJumped = abs(newPos - expectedPos) > 1800L
                val rateChanged = abs(newRate - currentRate) > 0.01f

                currentTitle = newTitle
                currentArtist = newArtist
                currentlyPlaying = newPlaying
                currentBuffering = newBuffering
                currentPositionMs = newPos
                currentDurationMs = newDur
                currentRate = newRate
                lastReportedPosMs = newPos
                lastReportedAtMs = now

                if (artChanged) {
                    currentArtUrl = newArtUrl
                    if (newArtUrl.isBlank() || newArtUrl.endsWith(".svg", ignoreCase = true)) {
                        currentArtBitmap = null
                    } else {
                        fetchArtworkAsync(newArtUrl)
                    }
                }

                if (metaChanged || durChanged || artChanged) {
                    updateMetadata()
                }
                if (playingChanged || bufferingChanged || posJumped || rateChanged || durChanged || lastNotifKey.isEmpty()) {
                    updatePlaybackState()
                }

                val notifKey = "$currentTitle|$currentArtist|$currentlyPlaying|$currentBuffering|$currentArtUrl"
                val shouldUpdateNotif = expectFgs || playingChanged || bufferingChanged || metaChanged || notifKey != lastNotifKey
                if (shouldUpdateNotif) {
                    lastNotifKey = notifKey
                }

                if (currentlyPlaying) {
                    cancelDetach()
                    if (shouldUpdateNotif) promoteToForeground(buildNotification())
                    else ensureWakeLock()
                } else if (keepAlive) {
                    if (shouldUpdateNotif) promoteToForeground(buildNotification())
                    else ensureWakeLock()
                    scheduleDetach()
                } else {
                    cancelDetach()
                    releaseWakeLock()
                    val notif = buildNotification()
                    if (expectFgs) promoteToForeground(notif)
                    stopForeground(STOP_FOREGROUND_DETACH)
                    if (shouldUpdateNotif) notificationManager.notify(NOTIF_ID, notif)
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun enterTransitionMode() {
        currentlyPlaying = false
        currentBuffering = true
        lastReportedAtMs = SystemClock.elapsedRealtime()
        updatePlaybackState()
        promoteToForeground(buildNotification())
        scheduleDetach()
    }

    private fun detachForegroundNow() {
        cancelDetach()
        currentlyPlaying = false
        currentBuffering = false
        lastReportedAtMs = SystemClock.elapsedRealtime()
        releaseWakeLock()
        updatePlaybackState()
        val notif = buildNotification()
        stopForeground(STOP_FOREGROUND_DETACH)
        notificationManager.notify(NOTIF_ID, notif)
    }

    private fun scheduleDetach() {
        cancelDetach()
        val r = Runnable {
            if (!isServiceDestroyed && !currentlyPlaying) {
                currentBuffering = false
                releaseWakeLock()
                updatePlaybackState()
                stopForeground(STOP_FOREGROUND_DETACH)
                try {
                    notificationManager.notify(NOTIF_ID, buildNotification())
                } catch (_: Exception) {
                }
            }
        }
        detachRunnable = r
        handler.postDelayed(r, TRANSITION_GRACE_MS)
    }

    private fun cancelDetach() {
        detachRunnable?.let { handler.removeCallbacks(it) }
        detachRunnable = null
    }

    private fun ensureWakeLock() {
        try {
            if (serviceWakeLock == null) {
                val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
                serviceWakeLock = pm?.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    "NadaMusicPlayer::MediaServiceLock"
                )?.apply {
                    setReferenceCounted(false)
                }
            }
            if (serviceWakeLock?.isHeld == false) {
                serviceWakeLock?.acquire(3 * 60 * 60 * 1000L)
            }
        } catch (_: Exception) {
        }
    }

    private fun releaseWakeLock() {
        try {
            if (serviceWakeLock?.isHeld == true) {
                serviceWakeLock?.release()
            }
        } catch (_: Exception) {
        }
    }

    private fun fetchArtworkAsync(urlStr: String) {
        Thread {
            var bmp: Bitmap? = null
            try {
                val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 5000
                    readTimeout = 5000
                    instanceFollowRedirects = true
                }
                if (conn.responseCode in 200..299) {
                    bmp = conn.inputStream.use { BitmapFactory.decodeStream(it) }
                }
                conn.disconnect()
            } catch (_: Exception) {
            }
            if (isServiceDestroyed || urlStr != currentArtUrl) return@Thread
            currentArtBitmap = bmp
            updateMetadata()
            val notif = buildNotification()
            try {
                notificationManager.notify(NOTIF_ID, notif)
            } catch (_: Exception) {
            }
        }.start()
    }

    private fun updateMetadata() {
        val art = currentArtBitmap ?: fallbackBitmap
        val builder = MediaMetadataCompat.Builder()
            .putString(MediaMetadataCompat.METADATA_KEY_TITLE, currentTitle)
            .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, currentArtist)
            .putString(MediaMetadataCompat.METADATA_KEY_ALBUM, "NADA Ruang Dengar")
        if (currentDurationMs > 0L) {
            builder.putLong(MediaMetadataCompat.METADATA_KEY_DURATION, currentDurationMs)
        }
        if (art != null) {
            builder.putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, art)
            builder.putBitmap(MediaMetadataCompat.METADATA_KEY_DISPLAY_ICON, art)
        }
        mediaSession.setMetadata(builder.build())
    }

    private fun updatePlaybackState() {
        val stateCode = when {
            currentlyPlaying -> PlaybackStateCompat.STATE_PLAYING
            currentBuffering -> PlaybackStateCompat.STATE_BUFFERING
            else -> PlaybackStateCompat.STATE_PAUSED
        }
        val actions = PlaybackStateCompat.ACTION_PLAY or
            PlaybackStateCompat.ACTION_PAUSE or
            PlaybackStateCompat.ACTION_PLAY_PAUSE or
            PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
            PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
            PlaybackStateCompat.ACTION_SEEK_TO or
            PlaybackStateCompat.ACTION_STOP

        val state = PlaybackStateCompat.Builder()
            .setActions(actions)
            .setState(stateCode, currentPositionMs, if (currentlyPlaying) currentRate else 0f)
            .build()
        mediaSession.setPlaybackState(state)
    }

    private fun buildNotification(): Notification {
        val showPause = currentlyPlaying || currentBuffering
        val playPauseIcon = if (showPause) R.drawable.ic_ctrl_pause else R.drawable.ic_ctrl_play
        val playPauseLabel = if (showPause) "Jeda" else "Putar"
        val playPauseAction = if (showPause) ACTION_PAUSE else ACTION_PLAY

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_nada)
            .setContentTitle(currentTitle)
            .setContentText(currentArtist)
            .setSubText(if (currentBuffering) "Memuat lagu..." else "Nada Music Player")
            .setLargeIcon(currentArtBitmap ?: fallbackBitmap)
            .setContentIntent(openAppIntent())
            .setDeleteIntent(actionIntent(ACTION_STOP, 104))
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setOngoing(showPause)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .addAction(R.drawable.ic_ctrl_prev, "Sebelumnya", actionIntent(ACTION_PREV, 101))
            .addAction(playPauseIcon, playPauseLabel, actionIntent(playPauseAction, 102))
            .addAction(R.drawable.ic_ctrl_next, "Berikutnya", actionIntent(ACTION_NEXT, 103))
            .setStyle(
                MediaStyle()
                    .setMediaSession(mediaSession.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2)
            )
            .build()
    }

    private fun promoteToForeground(notification: Notification) {
        ensureWakeLock()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIF_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun openAppIntent(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            this,
            100,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun actionIntent(action: String, reqCode: Int): PendingIntent {
        val intent = Intent(this, MediaControlService::class.java).apply {
            this.action = action
        }
        return PendingIntent.getService(
            this,
            reqCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Pemutar Musik Nada",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Kontrol pemutaran Nada Music Player di notifikasi dan layar kunci"
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            notificationManager.createNotificationChannel(channel)
        }
    }

    private fun stopAndClear() {
        cancelDetach()
        releaseWakeLock()
        stopForeground(STOP_FOREGROUND_REMOVE)
        notificationManager.cancel(NOTIF_ID)
        stopSelf()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        stopAndClear()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        isServiceDestroyed = true
        isRunning = false
        cancelDetach()
        releaseWakeLock()
        try {
            mediaSession.isActive = false
            mediaSession.release()
        } catch (_: Exception) {
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
