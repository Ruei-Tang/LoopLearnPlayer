package com.looplearn.player

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

class PlaybackService : MediaSessionService() {

    companion object {
        const val ACTION_LOAD_BOOKSHELF = "com.looplearn.player.LOAD_BOOKSHELF"
        const val ACTION_SET_SPEED = "com.looplearn.player.SET_SPEED"
        const val ACTION_SHIFT_WINDOW = "com.looplearn.player.SHIFT_WINDOW"
        const val ACTION_JUMP_WINDOW_START = "com.looplearn.player.JUMP_WINDOW_START"
        const val ACTION_SELECT_SLOT = "com.looplearn.player.SELECT_SLOT"

        const val EXTRA_BOOKSHELF_ID = "bookshelf_id"
        const val EXTRA_AUTO_PLAY = "auto_play"
        const val EXTRA_SPEED = "speed"
        const val EXTRA_DELTA = "delta"
        const val EXTRA_START_IDX = "start_idx"
        const val EXTRA_SLOT_OFFSET = "slot_offset"
    }

    private lateinit var db: DatabaseHelper
    private lateinit var player: ExoPlayer
    private var mediaSession: MediaSession? = null

    private var currentBookshelfId: Long = -1L
    private var currentWindowTracks: List<Track> = emptyList()
    private var currentPlayingTrackId: Long = -1L
    private var isReloadingPlaylist: Boolean = false

    private val progressHandler = Handler(Looper.getMainLooper())
    private val progressSaver = object : Runnable {
        override fun run() {
            if (::player.isInitialized && player.isPlaying) {
                saveCurrentProgressNow()
                progressHandler.postDelayed(this, 3000L)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        db = DatabaseHelper.getInstance(this)

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
            .build()

        player = ExoPlayer.Builder(this)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()

        player.repeatMode = Player.REPEAT_MODE_ALL
        player.addListener(playerListener)

        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val sessionActivityPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        mediaSession = MediaSession.Builder(this, player)
            .setSessionActivity(sessionActivityPendingIntent)
            .setCallback(sessionCallback)
            .build()

        val lastBookshelfId = db.getActiveBookshelfId()
        if (lastBookshelfId > 0L) {
            loadBookshelfIntoPlayer(lastBookshelfId, autoPlay = false)
        }
    }

    private val sessionCallback = object : MediaSession.Callback {
        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo
        ): MediaSession.ConnectionResult {
            val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
                .add(SessionCommand(ACTION_LOAD_BOOKSHELF, Bundle.EMPTY))
                .add(SessionCommand(ACTION_SET_SPEED, Bundle.EMPTY))
                .add(SessionCommand(ACTION_SHIFT_WINDOW, Bundle.EMPTY))
                .add(SessionCommand(ACTION_JUMP_WINDOW_START, Bundle.EMPTY))
                .add(SessionCommand(ACTION_SELECT_SLOT, Bundle.EMPTY))
                .build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(commands)
                .build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle
        ): ListenableFuture<SessionResult> {
            when (customCommand.customAction) {
                ACTION_LOAD_BOOKSHELF -> {
                    val bsId = args.getLong(EXTRA_BOOKSHELF_ID, -1L)
                    val autoPlay = args.getBoolean(EXTRA_AUTO_PLAY, false)
                    if (bsId > 0L) {
                        saveCurrentProgressNow()
                        db.setActiveBookshelfId(bsId)
                        loadBookshelfIntoPlayer(bsId, autoPlay)
                    }
                }
                ACTION_SET_SPEED -> {
                    val speed = args.getFloat(EXTRA_SPEED, 1.0f).coerceIn(0.75f, 1.5f)
                    player.playbackParameters = PlaybackParameters(speed)
                    if (currentBookshelfId > 0L) {
                        db.updateBookshelfSpeed(currentBookshelfId, speed)
                    }
                    PlaybackStateBus.notifyChanged()
                }
                ACTION_SHIFT_WINDOW -> {
                    val delta = args.getInt(EXTRA_DELTA, 0)
                    if (currentBookshelfId > 0L && delta != 0) {
                        saveCurrentProgressNow()
                        val wasPlaying = player.playWhenReady
                        db.shiftWindowManually(currentBookshelfId, delta)
                        loadBookshelfIntoPlayer(currentBookshelfId, autoPlay = wasPlaying)
                        PlaybackStateBus.notifyChanged(if (delta > 0) "已手動推進視窗 1 格" else "已手動退回視窗 1 格")
                    }
                }
                ACTION_JUMP_WINDOW_START -> {
                    val startIdx = args.getInt(EXTRA_START_IDX, 0)
                    if (currentBookshelfId > 0L) {
                        saveCurrentProgressNow()
                        val wasPlaying = player.playWhenReady
                        db.setWindowStartIndex(currentBookshelfId, startIdx)
                        loadBookshelfIntoPlayer(currentBookshelfId, autoPlay = wasPlaying)
                        PlaybackStateBus.notifyChanged("已將視窗起點移至第 ${startIdx + 1} 單元")
                    }
                }
                ACTION_SELECT_SLOT -> {
                    val slot = args.getInt(EXTRA_SLOT_OFFSET, 0)
                    if (slot in currentWindowTracks.indices) {
                        saveCurrentProgressNow()
                        val targetTrack = db.getTrack(currentWindowTracks[slot].id)
                        val resumePos = targetTrack?.resumePositionMs ?: 0L
                        isReloadingPlaylist = true
                        player.seekTo(slot, resumePos)
                        player.playWhenReady = true
                        currentPlayingTrackId = currentWindowTracks[slot].id
                        db.updateBookshelfCurrentSlot(currentBookshelfId, slot)
                        isReloadingPlaylist = false
                        PlaybackStateBus.notifyChanged()
                    }
                }
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }
    }

    private fun buildMediaItems(bookshelf: Bookshelf, tracks: List<Track>): List<MediaItem> {
        return tracks.map { track ->
            val cleanTitle = track.displayName.substringBeforeLast(".")
            val subtitle = "${bookshelf.name}｜本輪 ${track.stagePlayCount}/${bookshelf.cyclesPerShift}｜累計 ${track.totalPlayCount}次"
            val metadata = MediaMetadata.Builder()
                .setTitle(cleanTitle)
                .setArtist(subtitle)
                .setAlbumTitle(bookshelf.name)
                .build()
            MediaItem.Builder()
                .setMediaId(track.id.toString())
                .setUri(Uri.parse(track.fileUri))
                .setMediaMetadata(metadata)
                .build()
        }
    }

    private fun loadBookshelfIntoPlayer(bookshelfId: Long, autoPlay: Boolean) {
        val bookshelf = db.getBookshelf(bookshelfId) ?: return
        val windowTracks = db.getActiveWindowTracks(bookshelf)

        currentBookshelfId = bookshelf.id
        currentWindowTracks = windowTracks

        isReloadingPlaylist = true
        try {
            player.playbackParameters = PlaybackParameters(bookshelf.playbackSpeed.coerceIn(0.75f, 1.5f))
            if (windowTracks.isEmpty()) {
                player.clearMediaItems()
                currentPlayingTrackId = -1L
                return
            }

            val startSlot = bookshelf.currentSlotOffset.coerceIn(0, windowTracks.lastIndex)
            val startTrack = windowTracks[startSlot]
            val resumePos = startTrack.resumePositionMs.coerceAtLeast(0L)

            val mediaItems = buildMediaItems(bookshelf, windowTracks)
            player.setMediaItems(mediaItems, startSlot, resumePos)
            player.prepare()
            player.playWhenReady = autoPlay
            currentPlayingTrackId = startTrack.id
        } finally {
            isReloadingPlaylist = false
        }
        PlaybackStateBus.notifyChanged()
    }

    private fun refreshOtherMediaMetadataInPlace() {
        val bookshelf = db.getBookshelf(currentBookshelfId) ?: return
        val updatedTracks = db.getActiveWindowTracks(bookshelf)
        if (updatedTracks.size != currentWindowTracks.size) return
        currentWindowTracks = updatedTracks

        val activeIdx = player.currentMediaItemIndex
        isReloadingPlaylist = true
        try {
            val newItems = buildMediaItems(bookshelf, updatedTracks)
            for (i in newItems.indices) {
                if (i != activeIdx && i < player.mediaItemCount) {
                    player.replaceMediaItem(i, newItems[i])
                }
            }
        } finally {
            isReloadingPlaylist = false
        }
    }

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            progressHandler.removeCallbacks(progressSaver)
            if (isPlaying) {
                progressHandler.postDelayed(progressSaver, 3000L)
            } else {
                saveCurrentProgressNow()
            }
            PlaybackStateBus.notifyChanged()
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int
        ) {
            if (isReloadingPlaylist) return
            if (reason == Player.DISCONTINUITY_REASON_SEEK &&
                oldPosition.mediaItemIndex != newPosition.mediaItemIndex
            ) {
                val oldTrack = currentWindowTracks.getOrNull(oldPosition.mediaItemIndex)
                if (oldTrack != null) {
                    db.updateTrackPosition(oldTrack.id, oldPosition.positionMs, oldTrack.durationMs)
                }
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (isReloadingPlaylist) return
            if (currentBookshelfId <= 0L || currentWindowTracks.isEmpty()) return

            val finishedTrackId = currentPlayingTrackId
            val newIndex = player.currentMediaItemIndex
            val newTrack = currentWindowTracks.getOrNull(newIndex)

            val isNaturalComplete =
                reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO ||
                reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT

            if (isNaturalComplete && finishedTrackId > 0L) {
                val advanceResult = db.recordCompletePlayAndEvaluateWindow(currentBookshelfId, finishedTrackId)
                if (advanceResult.advanced) {
                    loadBookshelfIntoPlayer(currentBookshelfId, autoPlay = true)
                    PlaybackStateBus.notifyChanged(
                        "本輪達標！視窗已自動推進至第 ${advanceResult.newStageNumber} 階段"
                    )
                    return
                } else {
                    refreshOtherMediaMetadataInPlace()
                    currentPlayingTrackId = newTrack?.id ?: -1L
                    if (newIndex in currentWindowTracks.indices) {
                        db.updateBookshelfCurrentSlot(currentBookshelfId, newIndex)
                        val freshNext = db.getTrack(currentWindowTracks[newIndex].id)
                        if (freshNext != null && freshNext.resumePositionMs > 1500L) {
                            player.seekTo(freshNext.resumePositionMs)
                        }
                    }
                    PlaybackStateBus.notifyChanged()
                }
            } else {
                currentPlayingTrackId = newTrack?.id ?: -1L
                if (newIndex in currentWindowTracks.indices) {
                    db.updateBookshelfCurrentSlot(currentBookshelfId, newIndex)
                    val freshTarget = db.getTrack(currentWindowTracks[newIndex].id)
                    if (freshTarget != null && freshTarget.resumePositionMs > 1500L) {
                        player.seekTo(freshTarget.resumePositionMs)
                    }
                }
                PlaybackStateBus.notifyChanged()
            }
        }
    }

    private fun saveCurrentProgressNow() {
        if (!::player.isInitialized || currentBookshelfId <= 0L) return
        val idx = player.currentMediaItemIndex
        val track = currentWindowTracks.getOrNull(idx) ?: return
        val pos = player.currentPosition.coerceAtLeast(0L)
        val dur = player.duration.takeIf { it > 0L && it != C.TIME_UNSET } ?: track.durationMs
        db.updateTrackPosition(track.id, pos, dur)
        db.updateBookshelfCurrentSlot(currentBookshelfId, idx)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        return mediaSession
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        saveCurrentProgressNow()
        val p = mediaSession?.player
        if (p == null || !p.playWhenReady || p.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        progressHandler.removeCallbacks(progressSaver)
        saveCurrentProgressNow()
        mediaSession?.run {
            player.removeListener(playerListener)
            player.release()
            release()
            mediaSession = null
        }
        super.onDestroy()
    }
}
