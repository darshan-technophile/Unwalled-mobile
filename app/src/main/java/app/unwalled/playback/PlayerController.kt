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
    /** Mini-player (YouTube embed) is driving playback, not ExoPlayer. */
    val embedMode: Boolean = false,
    /** Floating mini video popped up (vs hidden, audio only). */
    val embedVisible: Boolean = true,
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
    private val httpErrorsSeen = mutableSetOf<String>()

    private val _state = MutableStateFlow(PlayerUiState())
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    init {
        EmbedPlayer.listener = object : EmbedPlayer.Listener {
            override fun onEmbedState(state: Int) {
                if (!_state.value.embedMode) return
                when (state) {
                    0 -> onEmbedEnded()
                    1 -> {
                        EmbedPlayer.playing = true
                        _state.value = _state.value.copy(isPlaying = true, isBuffering = false)
                    }
                    2 -> {
                        EmbedPlayer.playing = false
                        _state.value = _state.value.copy(isPlaying = false, isBuffering = false)
                    }
                    3 -> _state.value = _state.value.copy(isBuffering = true)
                }
            }

            override fun onEmbedTime(positionMs: Long, durationMs: Long) {
                if (!_state.value.embedMode) return
                _state.value = _state.value.copy(
                    positionMs = positionMs,
                    durationMs = if (durationMs > 0) durationMs else _state.value.durationMs,
                )
                skipSponsorSegment(positionMs)
            }

            override fun onEmbedError(code: Int) {
                if (!_state.value.embedMode) return
                _state.value = _state.value.copy(
                    error = "even the mini player got told no. (embed error $code)",
                    isPlaying = false,
                    isBuffering = false,
                )
            }
        }
    }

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
            val track = _state.value.current
            val isLocal = track != null &&
                library.state.value.downloadFor(track.videoId) != null
            // First mid-play HTTP error: PlaybackService re-resolves and
            // resumes by itself; only fall back if it happens again.
            if (error.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS &&
                track != null && track.videoId !in httpErrorsSeen
            ) {
                httpErrorsSeen += track.videoId
                return
            }
            if (track != null && !isLocal && !_state.value.embedMode &&
                !track.videoId.startsWith("local-")
            ) {
                // Resolver rotation walled (403 / sign-in): mini player
                // to the rescue — the embed has no resolver to wall.
                switchToEmbed(
                    track,
                    "resolver got walled, mini player to the rescue.",
                )
                return
            }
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
                if (c != null && !_state.value.embedMode) {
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
        if (_state.value.embedMode) return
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
        val localUri = track.localUri
            ?: library.state.value.downloadFor(track.videoId)?.contentUri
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
        if (tracks.isEmpty()) return
        val start = tracks[startIndex.coerceIn(0, tracks.lastIndex)]
        val useEmbed = library.state.value.miniPlayerMode &&
            library.state.value.downloadFor(start.videoId) == null &&
            !start.videoId.startsWith("local-")
        if (useEmbed) {
            autoplaySeedUsedFor = null
            controller?.pause()
            _state.value = _state.value.copy(
                queue = tracks,
                currentIndex = startIndex.coerceIn(0, tracks.lastIndex),
                error = null,
                embedMode = true,
                positionMs = 0,
                durationMs = start.durationSec * 1000L,
                isBuffering = true,
            )
            EmbedPlayer.active = true
            EmbedPlayer.view(context)
            EmbedPlayer.load(start.videoId)
            library.addHistory(start)
            loadSponsorSegments(start)
            return
        }
        if (_state.value.embedMode) {
            EmbedPlayer.stop()
            _state.value = _state.value.copy(embedMode = false)
        }
        val c = controller ?: run { connect(); return }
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
        if (_state.value.embedMode) {
            if (_state.value.isPlaying) EmbedPlayer.pause() else EmbedPlayer.play()
            return
        }
        val c = controller ?: return
        if (c.isPlaying) c.pause() else {
            if (c.playbackState == Player.STATE_IDLE) c.prepare()
            c.play()
        }
        syncFromController()
    }

    fun next() {
        if (_state.value.embedMode) {
            embedAdvance(1)
            return
        }
        controller?.seekToNextMediaItem()
        syncFromController()
    }

    fun previous() {
        if (_state.value.embedMode) {
            if (_state.value.positionMs > 3_000) EmbedPlayer.seekTo(0)
            else embedAdvance(-1)
            return
        }
        val c = controller ?: return
        if (c.currentPosition > 3_000) c.seekTo(0) else c.seekToPreviousMediaItem()
        syncFromController()
    }

    fun seekTo(positionMs: Long) {
        if (_state.value.embedMode) {
            EmbedPlayer.seekTo(positionMs.coerceAtLeast(0))
            _state.value = _state.value.copy(positionMs = positionMs)
            return
        }
        controller?.seekTo(positionMs.coerceAtLeast(0))
        _state.value = _state.value.copy(positionMs = positionMs)
    }

    fun toggleShuffle() {
        if (_state.value.embedMode) {
            _state.value = _state.value.copy(shuffle = !_state.value.shuffle)
            return
        }
        val c = controller ?: return
        c.shuffleModeEnabled = !c.shuffleModeEnabled
        syncFromController()
    }

    fun cycleRepeat() {
        if (_state.value.embedMode) {
            _state.value = _state.value.copy(
                repeatMode = when (_state.value.repeatMode) {
                    Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                    Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                    else -> Player.REPEAT_MODE_OFF
                }
            )
            return
        }
        val c = controller ?: return
        c.repeatMode = when (c.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
        syncFromController()
    }

    fun playAt(index: Int) {
        if (_state.value.embedMode) {
            val track = _state.value.queue.getOrNull(index) ?: return
            _state.value = _state.value.copy(
                currentIndex = index, positionMs = 0, isBuffering = true,
            )
            EmbedPlayer.load(track.videoId)
            library.addHistory(track)
            loadSponsorSegments(track)
            return
        }
        val c = controller ?: return
        if (index in 0 until c.mediaItemCount) {
            c.seekTo(index, 0)
            c.play()
            syncFromController()
        }
    }

    fun addToQueue(track: Track) {
        if (_state.value.embedMode) {
            if (_state.value.queue.isEmpty()) playTrack(track)
            else _state.value = _state.value.copy(queue = _state.value.queue + track)
            return
        }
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
        if (_state.value.embedMode) {
            if (_state.value.queue.isEmpty()) {
                playTrack(track)
                return
            }
            val insertAt = (_state.value.currentIndex + 1)
                .coerceAtMost(_state.value.queue.size)
            val q = _state.value.queue.toMutableList()
            q.add(insertAt, track)
            _state.value = _state.value.copy(queue = q)
            return
        }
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
        if (_state.value.embedMode) {
            val q = _state.value.queue.toMutableList()
            if (index in q.indices && index != _state.value.currentIndex) {
                q.removeAt(index)
                _state.value = _state.value.copy(
                    queue = q,
                    currentIndex = if (index < _state.value.currentIndex) {
                        _state.value.currentIndex - 1
                    } else {
                        _state.value.currentIndex
                    },
                )
            }
            return
        }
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
            if (_state.value.embedMode) EmbedPlayer.pause() else controller?.pause()
            _state.value = _state.value.copy(sleepTimerEndsAtMs = null)
            syncFromController()
        }
    }

    // ------------------------------------------------------------ mini player

    /** Voluntary toggle (settings / player sheet). Applies to the
     *  current track immediately when one is loaded. */
    fun setMiniPlayerMode(on: Boolean) {
        library.setMiniPlayerMode(on)
        val track = _state.value.current ?: return
        if (on && !_state.value.embedMode &&
            library.state.value.downloadFor(track.videoId) == null &&
            !track.videoId.startsWith("local-")
        ) {
            switchToEmbed(track, null)
        } else if (!on && _state.value.embedMode) {
            val queue = _state.value.queue
            val index = _state.value.currentIndex
            val pos = _state.value.positionMs
            EmbedPlayer.stop()
            _state.value = _state.value.copy(embedMode = false)
            if (queue.isNotEmpty()) {
                playQueue(queue, index)
                if (pos > 0) seekTo(pos)
            }
        }
    }

    fun setEmbedVisible(visible: Boolean) {
        _state.value = _state.value.copy(embedVisible = visible)
    }

    private fun switchToEmbed(track: Track, banner: String?) {
        controller?.pause()
        _state.value = _state.value.copy(
            embedMode = true,
            embedVisible = true,
            error = banner,
            isBuffering = true,
            positionMs = 0,
            durationMs = track.durationSec * 1000L,
        )
        EmbedPlayer.active = true
        EmbedPlayer.view(context)
        EmbedPlayer.load(track.videoId)
        loadSponsorSegments(track)
    }

    private fun embedAdvance(step: Int) {
        val s = _state.value
        if (s.queue.isEmpty()) return
        val nextIndex = when {
            s.shuffle && step > 0 && s.queue.size > 1 ->
                (s.queue.indices - s.currentIndex).random()
            s.currentIndex + step in s.queue.indices -> s.currentIndex + step
            s.repeatMode == Player.REPEAT_MODE_ALL ->
                if (step > 0) 0 else s.queue.lastIndex
            else -> return
        }
        playAt(nextIndex)
    }

    private fun onEmbedEnded() {
        val s = _state.value
        when {
            s.repeatMode == Player.REPEAT_MODE_ONE -> {
                EmbedPlayer.seekTo(0)
                EmbedPlayer.play()
            }
            s.currentIndex < s.queue.lastIndex ||
                s.repeatMode == Player.REPEAT_MODE_ALL || s.shuffle ->
                embedAdvance(1)
            else -> {
                _state.value = s.copy(isPlaying = false)
                maybeAutoplayEmbed()
            }
        }
    }

    private fun maybeAutoplayEmbed() {
        if (!library.state.value.autoplay) return
        val last = _state.value.queue.lastOrNull() ?: return
        if (autoplaySeedUsedFor == last.videoId) return
        autoplaySeedUsedFor = last.videoId
        scope.launch {
            val related = withContext(Dispatchers.IO) { Innertube.related(last.videoId) }
            val fresh = related.filter { r -> _state.value.queue.none { it.videoId == r.videoId } }
            if (fresh.isEmpty()) return@launch
            _state.value = _state.value.copy(queue = _state.value.queue + fresh)
            embedAdvance(1)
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
        seekTo((seg.endSec * 1000).toLong())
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
