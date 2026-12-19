package org.jellyfin.mobile.remote

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.VolumeProvider
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.IBinder
import androidx.core.content.getSystemService
import coil3.ImageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jellyfin.mobile.R
import org.jellyfin.mobile.utils.Constants
import org.jellyfin.mobile.utils.createMediaNotificationChannel
import org.jellyfin.sdk.model.api.GeneralCommandType
import org.jellyfin.sdk.model.api.PlaystateCommand
import org.koin.android.ext.android.inject
import java.util.UUID

/** Keeps the selected remote session available in Android's media controls when the screen is closed. */
class RemoteControlService : Service() {
    private val controller: RemoteSessionController by inject()
    private val imageLoader: ImageLoader by inject()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val notifications: NotificationManager by lazy { requireNotNull(getSystemService()) }
    private lateinit var mediaSession: MediaSession
    private var artwork: Bitmap? = null
    private var artworkItem: UUID? = null
    private var artworkJob: Job? = null
    private val volumeProvider = object : VolumeProvider(VOLUME_CONTROL_ABSOLUTE, 100, 0) {
        override fun onSetVolumeTo(volume: Int) = sendVolume(volume)
        override fun onAdjustVolume(direction: Int) = sendVolume(currentVolume + direction * 5)
    }

    override fun onCreate() {
        super.onCreate()
        controller.serviceRunning = true
        createMediaNotificationChannel(notifications)
        mediaSession = MediaSession(this, "Jellyfin remote").apply {
            setSessionActivity(openRemote())
            setPlaybackToRemote(volumeProvider)
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() = command(PlaystateCommand.UNPAUSE)
                override fun onPause() = command(PlaystateCommand.PAUSE)
                override fun onStop() = command(PlaystateCommand.STOP)
                override fun onSkipToNext() = command(PlaystateCommand.NEXT_TRACK)
                override fun onSkipToPrevious() = command(PlaystateCommand.PREVIOUS_TRACK)
                override fun onFastForward() = command(PlaystateCommand.FAST_FORWARD)
                override fun onRewind() = command(PlaystateCommand.REWIND)
                override fun onSeekTo(pos: Long) = command(PlaystateCommand.SEEK, pos * 10_000)
            })
            isActive = true
        }
        scope.launch {
            while (true) {
                controller.refresh(restoreSelection = false)
                delay(2_000)
            }
        }
        scope.launch {
            controller.state.collect { state ->
                if (state.selectedId == null) {
                    stopSelf()
                } else {
                    updateMediaSession(state)
                    notifications.notify(NOTIFICATION_ID, notification(state))
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIFICATION_ID, notification(controller.state.value))
        when (intent?.action) {
            ACTION_PLAY -> command(PlaystateCommand.UNPAUSE)
            ACTION_PAUSE -> command(PlaystateCommand.PAUSE)
            ACTION_PREVIOUS -> command(PlaystateCommand.PREVIOUS_TRACK)
            ACTION_NEXT -> command(PlaystateCommand.NEXT_TRACK)
            ACTION_DISCONNECT -> {
                controller.select(null)
                stopSelf()
            }
        }
        if (controller.state.value.selectedId == null) stopSelf()
        return START_NOT_STICKY
    }

    private fun command(command: PlaystateCommand, ticks: Long? = null) {
        scope.launch { controller.playback(command, ticks) }
    }

    private fun sendVolume(volume: Int) {
        if (GeneralCommandType.SET_VOLUME !in controller.state.value.target?.supportedCommands.orEmpty()) return
        scope.launch { controller.general(GeneralCommandType.SET_VOLUME, mapOf("Volume" to volume.coerceIn(0, 100).toString())) }
    }

    private fun updateMediaSession(state: RemoteSessionController.State) {
        val item = state.target?.nowPlayingItem
        val play = state.target?.playState
        val available = state.connected && item != null && play != null
        val playbackState = when {
            !state.connected || state.target == null -> PlaybackState.STATE_CONNECTING
            !available -> PlaybackState.STATE_STOPPED
            play.isPaused -> PlaybackState.STATE_PAUSED
            else -> PlaybackState.STATE_PLAYING
        }
        var actions = if (available) PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
            PlaybackState.ACTION_STOP or PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_SKIP_TO_NEXT else 0L
        if (available && play.canSeek) actions = actions or PlaybackState.ACTION_SEEK_TO or PlaybackState.ACTION_REWIND or PlaybackState.ACTION_FAST_FORWARD
        mediaSession.setPlaybackState(PlaybackState.Builder().setActions(actions).setState(
            playbackState, play?.positionTicks?.div(10_000) ?: 0L, if (playbackState == PlaybackState.STATE_PLAYING) 1f else 0f,
        ).build())
        play?.volumeLevel?.let { volumeProvider.currentVolume = it.coerceIn(0, 100) }

        if (artworkItem != item?.id) {
            artworkItem = item?.id
            artwork = null
            artworkJob?.cancel()
            val url = item?.let(controller::imageUrl)
            if (url != null) artworkJob = scope.launch {
                val request = ImageRequest.Builder(this@RemoteControlService).data(url).size(320).allowHardware(false).build()
                artwork = imageLoader.execute(request).image?.toBitmap()
                updateMetadata(controller.state.value)
                notifications.notify(NOTIFICATION_ID, notification(controller.state.value))
            }
        }
        updateMetadata(state)
    }

    private fun updateMetadata(state: RemoteSessionController.State) {
        val item = state.target?.nowPlayingItem
        mediaSession.setMetadata(MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, item?.name ?: getString(R.string.remote_title))
            .putString(MediaMetadata.METADATA_KEY_ARTIST, state.target?.deviceName ?: getString(R.string.remote_device_unavailable))
            .putLong(MediaMetadata.METADATA_KEY_DURATION, item?.runTimeTicks?.div(10_000) ?: 0L)
            .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, artwork)
            .build())
    }

    @Suppress("DEPRECATION")
    private fun notification(state: RemoteSessionController.State): Notification {
        val target = state.target
        val play = target?.playState
        val available = state.connected && target?.nowPlayingItem != null && play != null
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, Constants.MEDIA_NOTIFICATION_CHANNEL_ID) else Notification.Builder(this)
        builder.setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(target?.nowPlayingItem?.name ?: getString(R.string.remote_title))
            .setContentText(target?.deviceName ?: getString(R.string.remote_device_unavailable))
            .setContentIntent(openRemote())
            .setDeleteIntent(actionIntent(ACTION_DISCONNECT))
            .setOngoing(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(true)
            .setLargeIcon(artwork)
        val style = Notification.MediaStyle().setMediaSession(mediaSession.sessionToken)
        if (available) {
            builder.addAction(R.drawable.ic_skip_previous_black_32dp, getString(R.string.remote_previous), actionIntent(ACTION_PREVIOUS))
            if (play.isPaused) builder.addAction(R.drawable.ic_play_black_42dp, getString(R.string.remote_play), actionIntent(ACTION_PLAY))
            else builder.addAction(R.drawable.ic_pause_black_42dp, getString(R.string.remote_pause), actionIntent(ACTION_PAUSE))
            builder.addAction(R.drawable.ic_skip_next_black_32dp, getString(R.string.remote_next), actionIntent(ACTION_NEXT))
            style.setShowActionsInCompactView(0, 1, 2)
        }
        builder.addAction(R.drawable.ic_stop_black_32dp, getString(R.string.remote_disconnect), actionIntent(ACTION_DISCONNECT))
        if (!available) style.setShowActionsInCompactView(0)
        return builder.setStyle(style).build()
    }

    private fun actionIntent(action: String): PendingIntent = PendingIntent.getService(this, 0,
        Intent(this, RemoteControlService::class.java).setAction(action), Constants.PENDING_INTENT_FLAGS)

    private fun openRemote(): PendingIntent = PendingIntent.getActivity(this, 0,
        Intent(this, RemoteActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), Constants.PENDING_INTENT_FLAGS)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        controller.serviceRunning = false
        scope.cancel()
        mediaSession.release()
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE) else stopForeground(true)
        super.onDestroy()
    }

    companion object {
        private const val NOTIFICATION_ID = 100
        private const val ACTION_PLAY = "org.jellyfin.mobile.remote.PLAY"
        private const val ACTION_PAUSE = "org.jellyfin.mobile.remote.PAUSE"
        private const val ACTION_PREVIOUS = "org.jellyfin.mobile.remote.PREVIOUS"
        private const val ACTION_NEXT = "org.jellyfin.mobile.remote.NEXT"
        private const val ACTION_DISCONNECT = "org.jellyfin.mobile.remote.DISCONNECT"
    }
}
