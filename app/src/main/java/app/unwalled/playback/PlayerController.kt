package app.unwalled.playback

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import app.unwalled.data.LibraryStore
import app.unwalled.data.Track
import app.unwalled.net.Innertube
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class PlayerUiState(
    val queue: List<Track> = emptyList(),
    val currentIndex: Int = -1,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val shuffle: Boolean = false,
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
    val sleepTimerEndsAtMs: Long? = null,
    val error: String? = null,
) {
    val current: Track? get() = queue.getOrNull(currentIndex)
}

/**
 * UI-side controller: connects to [PlaybackService] via MediaController and
 * mirrors queue/playback state into a StateFlow for Compose. The service
 * owns the actual player, so closing the UI never stops the music.
 */
class PlayerController(
    private val context: Context,
    private val library: LibraryStore,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var controller: MediaController? = null
    private var ticker: Job? = null
    private var sleepJob: Job? = null
    private var sponsorSegments: List<Innertube.Segment> = emptyList()
    private var autoplaySeedUsedFor: String? = null

    private val _state = MutableStateFlow(PlayerUiState())
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    fun connect() {
        if (controller != null) return
        val token = SessionToken(
            context,
            ComponentName(context, PlaybackService::class.java),
        )
        val future = MediaController.Builder(context, token).buildAsync()
        future.addListener(
            {
                try {
                    val c = future.get()
                    controller = c
                    c.addListener(listener)
                    syncFromController()
                    startTicker()
                } catch (e: Exception) {
                    _state.value = _state.value.copy(error = "player connect failed: ${e.message}")
                }
            },
            ContextCompat.getMainExecutor(context),
        )
    }

    fun release() {
        ticker?.cancel()
        sleepJob?.cancel()
        controller?.removeListener(listener)
        controller?.release()
        controller = null
    }

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            syncFromController()
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val track = _state.value.current
            if (track != null) {
                library.addHistory(track)
                loadSponsorSegments(track)
            }
            syncFromController()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) maybeAutoplay()
            syncFromController()
        }

        override fun onPlayerError(error: PlaybackException) {
            val cause = generateSequence(error as Throwable?) { it.cause }
                .mapNotNull { it.message }.distinct().joinToString(" — ")
            _state.value = _state.value.copy(
                error = cause.ifBlank { error.errorCodeName },
                isBuffering = false,
            )
        }
    }

    private fun startTicker() {
        ticker?.cancel()
        ticker = scope.launch {
            while (true) {
                val c = controller
                if (c != null) {
                    val pos = c.currentPosition.coerceAtLeast(0)
                    _state.value = _state.value.copy(
                        positionMs = pos,
                        durationMs = c.duration.coerceAtLeast(0),
                        isPlaying = c.isPlaying,
                        isBuffering = c.playbackState == Player.STATE_BUFFERING,
                    )
                    skipSponsorSegment(pos)
                }
                delay(500)
            }
        }
    }

    private fun syncFromController() {
        val c = controller ?: return
        // Rebuild queue mirror from media items so notification/auto edits agree.
        val items = (0 until c.mediaItemCount).map { c.getMediaItemAt(it) }
        val known = _state.value.queue.associateBy { it.videoId }
        val queue = items.mapNotNull { item ->
            val id = item.mediaId
            known[id] ?: Track(
                videoId = id,
                title = item.mediaMetadata.title?.toString() ?: id,
                artist = item.mediaMetadata.artist?.toString() ?: "",
                artworkUrl = item.mediaMetadata.artworkUri?.toString(),
            )
        }
        _state.value = _state.value.copy(
            queue = queue,
            currentIndex = c.currentMediaItemIndex,
            isPlaying = c.isPlaying,
            isBuffering = c.playbackState == Player.STATE_BUFFERING,
            shuffle = c.shuffleModeEnabled,
            repeatMode = c.repeatMode,
            durationMs = c.duration.coerceAtLeast(0),
            positionMs = c.currentPosition.coerceAtLeast(0),
        )
    }

    private fun mediaItemFor(track: Track): MediaItem {
        val localUri = library.state.value.downloadFor(track.videoId)?.contentUri
        return MediaItem.Builder()
            .setMediaId(track.videoId)
            .setUri(localUri ?: "unwalled://track/${track.videoId}")
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(track.title)
                    .setArtist(track.artist.ifBlank { null })
                    .setArtworkUri(track.artworkUrl?.let(Uri::parse))
                    .setIsPlayable(true)
                    .build()
            )
            .build()
    }

    // -------------------------------------------------------------- transport

    fun playQueue(tracks: List<Track>, startIndex: Int = 0) {
        val c = controller ?: run { connect(); return }
        if (tracks.isEmpty()) return
        autoplaySeedUsedFor = null
        _state.value = _state.value.copy(queue = tracks, error = null)
        c.setMediaItems(tracks.map(::mediaItemFor), startIndex.coerceIn(0, tracks.lastIndex), 0)
        c.prepare()
        c.play()
        tracks.getOrNull(startIndex)?.let {
            library.addHistory(it)
            loadSponsorSegments(it)
        }
        syncFromController()
    }

    fun playTrack(track: Track) = playQueue(listOf(track), 0)

    fun togglePlayPause() {
        val c = controller ?: return
        if (c.isPlaying) c.pause() else {
            if (c.playbackState == Player.STATE_IDLE) c.prepare()
            c.play()
        }
        syncFromController()
    }

    fun next() {
        controller?.seekToNextMediaItem()
        syncFromController()
    }

    fun previous() {
        val c = controller ?: return
        if (c.currentPosition > 3_000) c.seekTo(0) else c.seekToPreviousMediaItem()
        syncFromController()
    }

    fun seekTo(positionMs: Long) {
        controller?.seekTo(positionMs.coerceAtLeast(0))
        _state.value = _state.value.copy(positionMs = positionMs)
    }

    fun toggleShuffle() {
        val c = controller ?: return
        c.shuffleModeEnabled = !c.shuffleModeEnabled
        syncFromController()
    }

    fun cycleRepeat() {
        val c = controller ?: return
        c.repeatMode = when (c.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
        syncFromController()
    }

    fun playAt(index: Int) {
        val c = controller ?: return
        if (index in 0 until c.mediaItemCount) {
            c.seekTo(index, 0)
            c.play()
            syncFromController()
        }
    }

    fun addToQueue(track: Track) {
        val c = controller ?: return
        if (c.mediaItemCount == 0) {
            playTrack(track)
            return
        }
        _state.value = _state.value.copy(queue = _state.value.queue + track)
        c.addMediaItem(mediaItemFor(track))
        syncFromController()
    }

    fun playNext(track: Track) {
        val c = controller ?: return
        if (c.mediaItemCount == 0) {
            playTrack(track)
            return
        }
        val insertAt = (c.currentMediaItemIndex + 1).coerceAtMost(c.mediaItemCount)
        val q = _state.value.queue.toMutableList()
        q.add(insertAt.coerceAtMost(q.size), track)
        _state.value = _state.value.copy(queue = q)
        c.addMediaItem(insertAt, mediaItemFor(track))
        syncFromController()
    }

    fun removeFromQueue(index: Int) {
        val c = controller ?: return
        if (index in 0 until c.mediaItemCount) {
            c.removeMediaItem(index)
            syncFromController()
        }
    }

    fun clearError() {
        _state.value = _state.value.copy(error = null)
        PlaybackService.clearError()
    }

    fun setSleepTimer(minutes: Int?) {
        sleepJob?.cancel()
        if (minutes == null) {
            _state.value = _state.value.copy(sleepTimerEndsAtMs = null)
            return
        }
        val endsAt = System.currentTimeMillis() + minutes * 60_000L
        _state.value = _state.value.copy(sleepTimerEndsAtMs = endsAt)
        sleepJob = scope.launch {
            delay(minutes * 60_000L)
            controller?.pause()
            _state.value = _state.value.copy(sleepTimerEndsAtMs = null)
            syncFromController()
        }
    }

    // ------------------------------------------------------- sponsorblock etc

    private fun loadSponsorSegments(track: Track) {
        sponsorSegments = emptyList()
        if (!library.state.value.sponsorBlock) return
        scope.launch {
            sponsorSegments = withContext(Dispatchers.IO) {
                Innertube.sponsorSegments(track.videoId)
            }
        }
    }

    private fun skipSponsorSegment(positionMs: Long) {
        if (!library.state.value.sponsorBlock || sponsorSegments.isEmpty()) return
        val posSec = positionMs / 1000.0
        val seg = sponsorSegments.firstOrNull { posSec >= it.startSec && posSec < it.endSec - 0.5 }
            ?: return
        controller?.seekTo((seg.endSec * 1000).toLong())
    }

    private fun maybeAutoplay() {
        if (!library.state.value.autoplay) return
        val c = controller ?: return
        val last = _state.value.queue.lastOrNull() ?: return
        if (autoplaySeedUsedFor == last.videoId) return
        autoplaySeedUsedFor = last.videoId
        scope.launch {
            val related = withContext(Dispatchers.IO) { Innertube.related(last.videoId) }
            val fresh = related.filter { r -> _state.value.queue.none { it.videoId == r.videoId } }
            if (fresh.isEmpty()) return@launch
            _state.value = _state.value.copy(queue = _state.value.queue + fresh)
            fresh.forEach { c.addMediaItem(mediaItemFor(it)) }
            c.seekToNextMediaItem()
            c.play()
            syncFromController()
        }
    }
}
