package com.n4231.bluetoothlemusicremotecontroller.media

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.util.Log
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import com.n4231.bluetoothlemusicremotecontroller.ble.ArtworkCodec
import com.n4231.bluetoothlemusicremotecontroller.ble.BlePermissionHelper
import com.n4231.bluetoothlemusicremotecontroller.data.model.BleCommand
import com.n4231.bluetoothlemusicremotecontroller.data.model.HistoryTrackItemDto
import com.n4231.bluetoothlemusicremotecontroller.data.model.MediaMetadataDto
import com.n4231.bluetoothlemusicremotecontroller.data.model.PlaybackQueueDto
import com.n4231.bluetoothlemusicremotecontroller.data.model.PlaybackStateDto
import com.n4231.bluetoothlemusicremotecontroller.data.model.QueueTrackItemDto
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class LocalMediaSnapshot(
    val isListenerConnected: Boolean = false,
    val activePackageName: String = "",
    val metadata: MediaMetadataDto = MediaMetadataDto(),
    val playbackState: PlaybackStateDto = PlaybackStateDto(),
    val playbackQueue: PlaybackQueueDto = PlaybackQueueDto(),
    val artworkBitmap: Bitmap? = null
)

/**
 * Tracks active external media sessions (Spotify, YouTube Music, Apple Music, local players, etc.)
 * via NotificationListenerService + MediaSessionManager, extracts metadata, artwork, and playback queue,
 * and executes transport/volume/queue commands.
 */
class MediaMonitorListener : NotificationListenerService() {

    companion object {
        private const val TAG = "MediaMonitorListener"
        private const val ACTION_VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"
        private const val MAX_QUEUE_WINDOW = 30
        private const val MAX_HISTORY_ITEMS = 15

        private val _mediaSnapshot = MutableStateFlow(LocalMediaSnapshot())
        val mediaSnapshot: StateFlow<LocalMediaSnapshot> = _mediaSnapshot.asStateFlow()

        private val historyLock = Any()
        private val recentHistory = ArrayDeque<HistoryTrackItemDto>()

        @Volatile
        private var activeInstance: MediaMonitorListener? = null

        var onRefreshAllRequested: (() -> Unit)? = null
        var onQueueRefreshRequested: (() -> Unit)? = null

        fun refreshSessionSnapshot(context: Context) {
            val instance = activeInstance
            if (instance != null) {
                instance.refreshFromSystem()
                return
            }
            val audioManager = context.getSystemService(AUDIO_SERVICE) as? AudioManager
            val vol = audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0
            val maxVol = audioManager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 15

            if (BlePermissionHelper.isNotificationListenerEnabled(context)) {
                try {
                    val msm = context.getSystemService(MEDIA_SESSION_SERVICE) as? MediaSessionManager
                    val component = ComponentName(context, MediaMonitorListener::class.java)
                    val controller = selectBestController(msm?.getActiveSessions(component))
                    if (controller != null) {
                        val (meta, art) = extractMetadata(controller.metadata)
                        recordTrackHistory(meta)
                        val pb = extractPlaybackState(controller.playbackState, vol, maxVol)
                        val queueDto = extractQueueDto(context, controller, meta)
                        _mediaSnapshot.update {
                            it.copy(
                                activePackageName = controller.packageName ?: "",
                                metadata = meta,
                                playbackState = pb,
                                playbackQueue = queueDto,
                                artworkBitmap = art
                            )
                        }
                        return
                    }
                } catch (e: SecurityException) {
                    Log.w(TAG, "SecurityException querying MediaSessionManager", e)
                }
            }

            _mediaSnapshot.update {
                it.copy(
                    playbackState = it.playbackState.copy(
                        volume = vol,
                        maxVolume = maxVol,
                        timestamp = System.currentTimeMillis()
                    )
                )
            }
        }

        fun executeCommand(context: Context, command: BleCommand) {
            val audioManager = context.getSystemService(AUDIO_SERVICE) as? AudioManager
            val controller = resolveCurrentController(context)

            when (command.cmd) {
                BleCommand.PLAY_PAUSE -> {
                    if (controller != null) {
                        val pbState = controller.playbackState?.state
                        if (pbState == PlaybackState.STATE_PLAYING ||
                            pbState == PlaybackState.STATE_BUFFERING
                        ) {
                            controller.transportControls.pause()
                        } else {
                            controller.transportControls.play()
                        }
                    } else {
                        dispatchMediaKey(audioManager, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
                    }
                }
                BleCommand.PLAY -> {
                    if (controller != null) {
                        controller.transportControls.play()
                    } else {
                        dispatchMediaKey(audioManager, KeyEvent.KEYCODE_MEDIA_PLAY)
                    }
                }
                BleCommand.PAUSE -> {
                    if (controller != null) {
                        controller.transportControls.pause()
                    } else {
                        dispatchMediaKey(audioManager, KeyEvent.KEYCODE_MEDIA_PAUSE)
                    }
                }
                BleCommand.NEXT -> {
                    if (controller != null) {
                        controller.transportControls.skipToNext()
                    } else {
                        dispatchMediaKey(audioManager, KeyEvent.KEYCODE_MEDIA_NEXT)
                    }
                }
                BleCommand.PREV -> {
                    if (controller != null) {
                        controller.transportControls.skipToPrevious()
                    } else {
                        dispatchMediaKey(audioManager, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
                    }
                }
                BleCommand.SEEK_TO -> {
                    val pos = command.positionMs ?: return
                    controller?.transportControls?.seekTo(pos.coerceAtLeast(0L))
                    activeInstance?.publishCurrentPlaybackState()
                }
                BleCommand.SKIP_TO_QUEUE_ITEM -> {
                    val queueId = command.queueId ?: return
                    try {
                        controller?.transportControls?.skipToQueueItem(queueId)
                    } catch (e: Exception) {
                        Log.w(TAG, "skipToQueueItem($queueId) failed", e)
                    }
                }
                BleCommand.REQUEST_QUEUE -> {
                    refreshSessionSnapshot(context)
                    onQueueRefreshRequested?.invoke()
                }
                BleCommand.VOL_UP -> {
                    audioManager?.adjustStreamVolume(
                        AudioManager.STREAM_MUSIC,
                        AudioManager.ADJUST_RAISE,
                        0
                    )
                    refreshVolumeOnly(context)
                }
                BleCommand.VOL_DOWN -> {
                    audioManager?.adjustStreamVolume(
                        AudioManager.STREAM_MUSIC,
                        AudioManager.ADJUST_LOWER,
                        0
                    )
                    refreshVolumeOnly(context)
                }
                BleCommand.VOL_SET -> {
                    val target = command.value ?: return
                    if (audioManager != null) {
                        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                        audioManager.setStreamVolume(
                            AudioManager.STREAM_MUSIC,
                            target.coerceIn(0, max),
                            0
                        )
                    }
                    refreshVolumeOnly(context)
                }
                BleCommand.REFRESH_ALL -> {
                    refreshSessionSnapshot(context)
                    onRefreshAllRequested?.invoke()
                }
            }
        }

        private fun recordTrackHistory(meta: MediaMetadataDto) {
            if (meta.title.isBlank() || meta.trackId.isBlank()) return
            synchronized(historyLock) {
                if (recentHistory.firstOrNull()?.trackId == meta.trackId) return
                val timeStr = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
                recentHistory.addFirst(
                    HistoryTrackItemDto(
                        trackId = meta.trackId,
                        title = meta.title.take(64),
                        artist = meta.artist.take(48),
                        album = meta.album.take(48),
                        playedAtLabel = timeStr
                    )
                )
                while (recentHistory.size > MAX_HISTORY_ITEMS) {
                    recentHistory.removeLast()
                }
            }
        }

        private fun snapshotHistory(): List<HistoryTrackItemDto> {
            synchronized(historyLock) {
                return recentHistory.toList()
            }
        }

        private fun resolveAppDisplayName(context: Context, packageName: String?): String {
            if (packageName.isNullOrBlank()) return ""
            return try {
                val pm = context.packageManager
                val appInfo = pm.getApplicationInfo(packageName, 0)
                pm.getApplicationLabel(appInfo).toString()
            } catch (_: Exception) {
                packageName.substringAfterLast('.')
            }
        }

        private fun extractQueueDto(
            context: Context,
            controller: MediaController?,
            currentMeta: MediaMetadataDto
        ): PlaybackQueueDto {
            val history = snapshotHistory()
            if (controller == null) {
                return PlaybackQueueDto(historyItems = history)
            }

            val appName = resolveAppDisplayName(context, controller.packageName)
            val queueTitle = controller.queueTitle?.toString()?.trim().orEmpty()
            val rawQueue = try {
                controller.queue.orEmpty()
            } catch (_: Exception) {
                emptyList()
            }

            if (rawQueue.isEmpty()) {
                return PlaybackQueueDto(
                    appName = appName,
                    queueTitle = queueTitle,
                    queueItems = emptyList(),
                    historyItems = history
                )
            }

            val activeQueueId = controller.playbackState?.activeQueueItemId
                ?: MediaSession.QueueItem.UNKNOWN_ID.toLong()

            val activeIndex = rawQueue.indexOfFirst { item ->
                (activeQueueId != MediaSession.QueueItem.UNKNOWN_ID.toLong() && item.queueId == activeQueueId) ||
                    (currentMeta.title.isNotBlank() &&
                        item.description.title?.toString()?.trim() == currentMeta.title.trim())
            }

            val startIdx = if (activeIndex >= 0) {
                (activeIndex - 3).coerceAtLeast(0)
            } else {
                0
            }
            val endIdx = (startIdx + MAX_QUEUE_WINDOW).coerceAtMost(rawQueue.size)
            val windowed = rawQueue.subList(startIdx, endIdx).mapIndexed { idx, item ->
                val globalIndex = startIdx + idx
                val desc = item.description
                val title = desc.title?.toString()?.trim().orEmpty().take(64)
                val artist = desc.subtitle?.toString()?.trim().orEmpty().take(48)
                QueueTrackItemDto(
                    queueId = item.queueId,
                    title = title.ifBlank { "トラック ${globalIndex + 1}" },
                    artist = artist,
                    isCurrent = (globalIndex == activeIndex)
                )
            }

            return PlaybackQueueDto(
                appName = appName,
                queueTitle = queueTitle,
                queueItems = windowed,
                historyItems = history
            )
        }

        private fun resolveCurrentController(context: Context): MediaController? {
            activeInstance?.activeController?.let { return it }
            if (!BlePermissionHelper.isNotificationListenerEnabled(context)) return null
            return try {
                val msm = context.getSystemService(MEDIA_SESSION_SERVICE) as? MediaSessionManager
                val component = ComponentName(context, MediaMonitorListener::class.java)
                selectBestController(msm?.getActiveSessions(component))
            } catch (_: Exception) {
                null
            }
        }

        private fun refreshVolumeOnly(context: Context) {
            val instance = activeInstance
            if (instance != null) {
                instance.publishCurrentPlaybackState()
                return
            }
            val am = context.getSystemService(AUDIO_SERVICE) as? AudioManager ?: return
            val vol = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            _mediaSnapshot.update {
                it.copy(
                    playbackState = it.playbackState.copy(
                        volume = vol,
                        maxVolume = maxVol,
                        timestamp = System.currentTimeMillis()
                    )
                )
            }
        }

        private fun dispatchMediaKey(audioManager: AudioManager?, keyCode: Int) {
            if (audioManager == null) return
            val now = SystemClock.uptimeMillis()
            audioManager.dispatchMediaKeyEvent(
                KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0)
            )
            audioManager.dispatchMediaKeyEvent(
                KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0)
            )
        }

        private fun selectBestController(controllers: List<MediaController>?): MediaController? {
            if (controllers.isNullOrEmpty()) return null
            return controllers.firstOrNull {
                val state = it.playbackState?.state
                state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING
            } ?: controllers.firstOrNull()
        }

        private fun extractMetadata(meta: MediaMetadata?): Pair<MediaMetadataDto, Bitmap?> {
            if (meta == null) {
                return MediaMetadataDto() to null
            }
            val title = meta.getString(MediaMetadata.METADATA_KEY_TITLE)
                ?: meta.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
                ?: ""
            val artist = meta.getString(MediaMetadata.METADATA_KEY_ARTIST)
                ?: meta.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
                ?: meta.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)
                ?: ""
            val album = meta.getString(MediaMetadata.METADATA_KEY_ALBUM)
                ?: meta.getString(MediaMetadata.METADATA_KEY_DISPLAY_DESCRIPTION)
                ?: ""
            val duration = meta.getLong(MediaMetadata.METADATA_KEY_DURATION).coerceAtLeast(0L)

            val bitmap = meta.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: meta.getBitmap(MediaMetadata.METADATA_KEY_ART)
                ?: meta.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)

            val trackId = ArtworkCodec.computeTrackId(title, artist, album)
            val dto = MediaMetadataDto(
                trackId = trackId,
                title = title,
                artist = artist,
                album = album,
                durationMs = duration,
                hasArtwork = bitmap != null && trackId.isNotBlank()
            )
            return dto to bitmap
        }

        private fun extractPlaybackState(
            pb: PlaybackState?,
            volume: Int,
            maxVolume: Int
        ): PlaybackStateDto {
            if (pb == null) {
                return PlaybackStateDto(
                    state = PlaybackStateDto.STATE_NONE,
                    positionMs = 0L,
                    volume = volume,
                    maxVolume = maxVolume,
                    timestamp = System.currentTimeMillis()
                )
            }

            val mappedState = when (pb.state) {
                PlaybackState.STATE_PLAYING,
                PlaybackState.STATE_BUFFERING,
                PlaybackState.STATE_FAST_FORWARDING,
                PlaybackState.STATE_REWINDING -> PlaybackStateDto.STATE_PLAYING

                PlaybackState.STATE_PAUSED,
                PlaybackState.STATE_CONNECTING -> PlaybackStateDto.STATE_PAUSED

                PlaybackState.STATE_STOPPED,
                PlaybackState.STATE_ERROR -> PlaybackStateDto.STATE_STOPPED

                else -> PlaybackStateDto.STATE_NONE
            }

            val rawPos = pb.position.coerceAtLeast(0L)
            val extrapolatedPos = if (
                pb.state == PlaybackState.STATE_PLAYING &&
                pb.lastPositionUpdateTime > 0L
            ) {
                val elapsed = (SystemClock.elapsedRealtime() - pb.lastPositionUpdateTime)
                    .coerceAtLeast(0L)
                val speed = if (pb.playbackSpeed > 0f) pb.playbackSpeed else 1f
                (rawPos + (elapsed * speed).toLong()).coerceAtLeast(0L)
            } else {
                rawPos
            }

            return PlaybackStateDto(
                state = mappedState,
                positionMs = extrapolatedPos,
                volume = volume,
                maxVolume = maxVolume,
                timestamp = System.currentTimeMillis()
            )
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var mediaSessionManager: MediaSessionManager? = null
    private var activeController: MediaController? = null
    private var volumeReceiverRegistered = false

    private val sessionListener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
        updateActiveController(selectBestController(controllers))
    }

    private val controllerCallback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) {
            publishCurrentMetadataAndQueue(metadata)
        }

        override fun onPlaybackStateChanged(state: PlaybackState?) {
            publishCurrentPlaybackState(state)
            publishQueueOnly()
            if (state?.state == PlaybackState.STATE_STOPPED ||
                state?.state == PlaybackState.STATE_NONE
            ) {
                recheckActiveSessions()
            }
        }

        override fun onQueueChanged(queue: MutableList<MediaSession.QueueItem>?) {
            publishQueueOnly()
        }

        override fun onQueueTitleChanged(title: CharSequence?) {
            publishQueueOnly()
        }

        override fun onSessionDestroyed() {
            recheckActiveSessions()
        }
    }

    private val volumeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == ACTION_VOLUME_CHANGED) {
                publishCurrentPlaybackState()
            }
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        activeInstance = this
        _mediaSnapshot.update { it.copy(isListenerConnected = true) }
        registerVolumeReceiver()
        setupMediaSessionTracking()
    }

    override fun onListenerDisconnected() {
        teardownMediaSessionTracking()
        unregisterVolumeReceiver()
        if (activeInstance === this) {
            activeInstance = null
        }
        _mediaSnapshot.update { it.copy(isListenerConnected = false) }
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        teardownMediaSessionTracking()
        unregisterVolumeReceiver()
        if (activeInstance === this) {
            activeInstance = null
        }
        super.onDestroy()
    }

    private fun setupMediaSessionTracking() {
        try {
            val msm = getSystemService(MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return
            mediaSessionManager = msm
            val component = ComponentName(this, MediaMonitorListener::class.java)
            msm.addOnActiveSessionsChangedListener(sessionListener, component, mainHandler)
            val currentSessions = msm.getActiveSessions(component)
            updateActiveController(selectBestController(currentSessions))
        } catch (e: SecurityException) {
            Log.w(TAG, "NotificationListener lacks permission for MediaSessionManager", e)
        } catch (e: Exception) {
            Log.e(TAG, "Error setting up MediaSessionManager listener", e)
        }
    }

    private fun teardownMediaSessionTracking() {
        try {
            mediaSessionManager?.removeOnActiveSessionsChangedListener(sessionListener)
        } catch (_: Exception) {
        }
        try {
            activeController?.unregisterCallback(controllerCallback)
        } catch (_: Exception) {
        }
        activeController = null
        mediaSessionManager = null
    }

    private fun refreshFromSystem() {
        recheckActiveSessions()
        publishCurrentMetadataAndQueue(activeController?.metadata)
        publishCurrentPlaybackState(activeController?.playbackState)
    }

    private fun recheckActiveSessions() {
        try {
            val msm = mediaSessionManager ?: return
            val component = ComponentName(this, MediaMonitorListener::class.java)
            val sessions = msm.getActiveSessions(component)
            updateActiveController(selectBestController(sessions))
        } catch (_: Exception) {
        }
    }

    private fun updateActiveController(controller: MediaController?) {
        if (activeController?.sessionToken == controller?.sessionToken && controller != null) {
            publishCurrentMetadataAndQueue(controller.metadata)
            publishCurrentPlaybackState(controller.playbackState)
            return
        }

        try {
            activeController?.unregisterCallback(controllerCallback)
        } catch (_: Exception) {
        }

        activeController = controller
        try {
            activeController?.registerCallback(controllerCallback, mainHandler)
        } catch (e: Exception) {
            Log.w(TAG, "Failed registering MediaController.Callback", e)
        }

        publishCurrentMetadataAndQueue(controller?.metadata)
        publishCurrentPlaybackState(controller?.playbackState)
    }

    private fun publishCurrentMetadataAndQueue(metadataOverride: MediaMetadata? = activeController?.metadata) {
        val (dto, bitmap) = extractMetadata(metadataOverride)
        recordTrackHistory(dto)
        val pkg = activeController?.packageName ?: ""
        val queueDto = extractQueueDto(this, activeController, dto)
        _mediaSnapshot.update {
            it.copy(
                activePackageName = pkg,
                metadata = dto,
                playbackQueue = queueDto,
                artworkBitmap = bitmap
            )
        }
    }

    private fun publishQueueOnly() {
        val currentMeta = _mediaSnapshot.value.metadata
        val queueDto = extractQueueDto(this, activeController, currentMeta)
        _mediaSnapshot.update {
            it.copy(playbackQueue = queueDto)
        }
    }

    private fun publishCurrentPlaybackState(stateOverride: PlaybackState? = activeController?.playbackState) {
        val am = getSystemService(AUDIO_SERVICE) as? AudioManager
        val vol = am?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0
        val maxVol = am?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 15
        val dto = extractPlaybackState(stateOverride, vol, maxVol)
        _mediaSnapshot.update {
            it.copy(playbackState = dto)
        }
    }

    private fun registerVolumeReceiver() {
        if (volumeReceiverRegistered) return
        try {
            ContextCompat.registerReceiver(
                this,
                volumeReceiver,
                IntentFilter(ACTION_VOLUME_CHANGED),
                ContextCompat.RECEIVER_EXPORTED
            )
            volumeReceiverRegistered = true
        } catch (e: Exception) {
            Log.w(TAG, "Failed registering volume receiver", e)
        }
    }

    private fun unregisterVolumeReceiver() {
        if (!volumeReceiverRegistered) return
        volumeReceiverRegistered = false
        try {
            unregisterReceiver(volumeReceiver)
        } catch (_: Exception) {
        }
    }
}
