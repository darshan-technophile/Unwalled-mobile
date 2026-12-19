package app.unwalled.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import app.unwalled.data.LibraryState
import app.unwalled.data.LibraryStore
import app.unwalled.data.Track
import app.unwalled.net.Lrclib
import app.unwalled.playback.PlaybackService
import app.unwalled.playback.PlayerController
import app.unwalled.playback.PlayerUiState
import app.unwalled.util.TextUtil
import androidx.compose.ui.viewinterop.AndroidView
import app.unwalled.playback.EmbedPlayer
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun CompactPlayer(
    state: PlayerUiState,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onOpen: () -> Unit,
) {
    val track = state.current ?: return
    Column(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant)
    ) {
        if (state.durationMs > 0) {
            LinearProgressIndicator(
                progress = {
                    (state.positionMs.toFloat() / state.durationMs).coerceIn(0f, 1f)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.outline,
            )
        }
        Row(
            Modifier
                .fillMaxWidth()
                .clickable { onOpen() }
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Artwork(track.artworkUrl, 44.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    track.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    track.artist.ifBlank { "unwalled" },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (state.isBuffering) {
                CircularProgressIndicator(
                    modifier = Modifier.size(22.dp),
                    color = MaterialTheme.colorScheme.primary,
                    strokeWidth = 2.dp,
                )
                Spacer(Modifier.width(8.dp))
            }
            IconButton(onClick = onToggle) {
                Icon(
                    if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    contentDescription = if (state.isPlaying) "pause" else "play",
                    modifier = Modifier.size(32.dp),
                )
            }
            IconButton(onClick = onNext) {
                Icon(Icons.Filled.SkipNext, contentDescription = "next")
            }
        }
    }
}

private enum class PlayerPanel { NONE, LYRICS, EQ, QUEUE }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FullPlayerSheet(
    state: PlayerUiState,
    libState: LibraryState,
    controller: PlayerController,
    library: LibraryStore,
    onDownload: (Track) -> Unit,
    onDismiss: () -> Unit,
) {
    val track = state.current ?: return
    var panel by remember { mutableStateOf(PlayerPanel.NONE) }
    var seekPreview by remember { mutableStateOf<Float?>(null) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.background,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 36.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "now playing",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Filled.Close, contentDescription = "close player")
                }
            }

            if (state.embedMode) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                        .clip(RoundedCornerShape(16.dp))
                        .background(androidx.compose.ui.graphics.Color.Black),
                ) {
                    AndroidView(
                        factory = { ctx ->
                            EmbedPlayer.view(ctx).also { wv ->
                                (wv.parent as? android.view.ViewGroup)?.removeView(wv)
                            }
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "mini player mode — downloads + eq are taking a nap",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else Box(
                Modifier
                    .fillMaxWidth(0.82f)
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(20.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                if (track.artworkUrl != null) {
                    AsyncImage(
                        model = track.artworkUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Text(
                        "♪",
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }

            Spacer(Modifier.height(20.dp))
            Text(
                track.title,
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (track.artist.isNotBlank()) {
                Text(
                    track.artist,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (libState.downloadFor(track.videoId) != null) {
                Text(
                    "playing from your downloaded file",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            Spacer(Modifier.height(16.dp))
            val duration = state.durationMs.coerceAtLeast(1)
            val shownPosition = seekPreview?.toLong() ?: state.positionMs
            Slider(
                value = shownPosition.toFloat().coerceIn(0f, duration.toFloat()),
                onValueChange = { seekPreview = it },
                onValueChangeFinished = {
                    seekPreview?.let { controller.seekTo(it.toLong()) }
                    seekPreview = null
                },
                valueRange = 0f..duration.toFloat(),
                colors = SliderDefaults.colors(
                    thumbColor = MaterialTheme.colorScheme.primary,
                    activeTrackColor = MaterialTheme.colorScheme.primary,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(Modifier.fillMaxWidth()) {
                Text(
                    TextUtil.formatDuration(shownPosition / 1000),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    TextUtil.formatDuration(state.durationMs / 1000),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Spacer(Modifier.height(8.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { controller.toggleShuffle() }) {
                    Icon(
                        Icons.Filled.Shuffle,
                        contentDescription = "shuffle",
                        tint = if (state.shuffle) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = { controller.previous() }) {
                    Icon(
                        Icons.Filled.SkipPrevious,
                        contentDescription = "previous",
                        modifier = Modifier.size(36.dp),
                    )
                }
                Box(
                    Modifier
                        .size(72.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(MaterialTheme.colorScheme.primary)
                        .clickable { controller.togglePlayPause() },
                    contentAlignment = Alignment.Center,
                ) {
                    if (state.isBuffering) {
                        CircularProgressIndicator(
                            color = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(28.dp),
                        )
                    } else {
                        Icon(
                            if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = if (state.isPlaying) "pause" else "play",
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(38.dp),
                        )
                    }
                }
                IconButton(onClick = { controller.next() }) {
                    Icon(
                        Icons.Filled.SkipNext,
                        contentDescription = "next",
                        modifier = Modifier.size(36.dp),
                    )
                }
                IconButton(onClick = { controller.cycleRepeat() }) {
                    Icon(
                        if (state.repeatMode == Player.REPEAT_MODE_ONE) {
                            Icons.Filled.RepeatOne
                        } else {
                            Icons.Filled.Repeat
                        },
                        contentDescription = "repeat",
                        tint = if (state.repeatMode != Player.REPEAT_MODE_OFF) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                val favorite = libState.isFavorite(track.videoId)
                PanelButton(
                    icon = if (favorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                    label = "favorite",
                    active = favorite,
                ) { library.toggleFavorite(track) }
                PanelButton(
                    icon = Icons.Filled.Download,
                    label = if (libState.downloadFor(track.videoId) != null) "saved" else "download",
                    active = libState.downloadFor(track.videoId) != null,
                    enabled = !state.embedMode,
                ) { onDownload(track) }
                PanelButton(
                    icon = Icons.Filled.Lyrics,
                    label = "lyrics",
                    active = panel == PlayerPanel.LYRICS,
                ) { panel = if (panel == PlayerPanel.LYRICS) PlayerPanel.NONE else PlayerPanel.LYRICS }
                PanelButton(
                    icon = Icons.Filled.Equalizer,
                    label = "eq",
                    active = panel == PlayerPanel.EQ,
                    enabled = !state.embedMode,
                ) {
                    if (panel == PlayerPanel.EQ) panel = PlayerPanel.NONE
                    else panel = PlayerPanel.EQ
                }
                PanelButton(
                    icon = Icons.Filled.PictureInPictureAlt,
                    label = "mini",
                    active = state.embedMode,
                ) { controller.setMiniPlayerMode(!state.embedMode) }
                PanelButton(
                    icon = Icons.Filled.QueueMusic,
                    label = "queue",
                    active = panel == PlayerPanel.QUEUE,
                ) { panel = if (panel == PlayerPanel.QUEUE) PlayerPanel.NONE else PlayerPanel.QUEUE }
            }

            Spacer(Modifier.height(8.dp))
            SleepTimerRow(state = state, controller = controller)

            when (panel) {
                PlayerPanel.NONE -> Unit
                PlayerPanel.LYRICS -> LyricsPanel(
                    track = track,
                    positionMs = state.positionMs,
                    onSeek = { controller.seekTo(it) },
                )
                PlayerPanel.EQ -> if (!state.embedMode) {
                    EqPanel(libState = libState, library = library)
                }
                PlayerPanel.QUEUE -> QueuePanel(state = state, controller = controller)
            }
        }
    }
}

@Composable
private fun PanelButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    active: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val tint = when {
        !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
        active -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = enabled) { onClick() }
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Icon(icon, contentDescription = label, tint = tint)
        Text(label, style = MaterialTheme.typography.bodySmall, color = tint)
    }
}

@Composable
private fun SleepTimerRow(state: PlayerUiState, controller: PlayerController) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(
            Icons.Filled.Timer,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(6.dp))
        val endsAt = state.sleepTimerEndsAtMs
        if (endsAt != null) {
            val minsLeft = ((endsAt - System.currentTimeMillis()) / 60_000).coerceAtLeast(0)
            Text(
                "sleep in ${minsLeft}m",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
            TextButton(onClick = { controller.setSleepTimer(null) }) { Text("cancel") }
        } else {
            listOf(15, 30, 60).forEach { mins ->
                TextButton(onClick = { controller.setSleepTimer(mins) }) {
                    Text("${mins}m")
                }
            }
        }
    }
}

@Composable
private fun LyricsPanel(track: Track, positionMs: Long, onSeek: (Long) -> Unit) {
    var lyrics by remember(track.videoId) { mutableStateOf<Lrclib.Lyrics?>(null) }
    var loaded by remember(track.videoId) { mutableStateOf(false) }

    LaunchedEffect(track.videoId) {
        lyrics = withContext(Dispatchers.IO) {
            try {
                Lrclib.fetch(track)
            } catch (_: Exception) {
                null
            }
        }
        loaded = true
    }

    Spacer(Modifier.height(16.dp))
    when {
        !loaded -> CircularProgressIndicator(
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(24.dp),
        )
        lyrics == null -> Text(
            "no lyrics for this one. hum along, you know the words.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        lyrics!!.synced -> {
            val lines = lyrics!!.lines
            val activeIndex = lines.indexOfLast { it.atMs <= positionMs }
            val listState = rememberLazyListState()
            LaunchedEffect(activeIndex) {
                if (activeIndex >= 0) {
                    listState.animateScrollToItem(
                        (activeIndex - 2).coerceAtLeast(0)
                    )
                }
            }
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 340.dp),
            ) {
                itemsIndexed(lines) { index, line ->
                    Text(
                        line.text.ifBlank { "♪" },
                        style = if (index == activeIndex) {
                            MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.Bold
                            )
                        } else {
                            MaterialTheme.typography.bodyMedium
                        },
                        color = if (index == activeIndex) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSeek(line.atMs) }
                            .padding(vertical = 6.dp),
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
        else -> Text(
            lyrics!!.plain.orEmpty(),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 340.dp)
                .verticalScroll(rememberScrollState()),
        )
    }
}

@Composable
private fun EqPanel(libState: LibraryState, library: LibraryStore) {
    var gains by remember(libState.eqGainsDb) { mutableStateOf(libState.eqGainsDb) }
    var enabled by remember(libState.eqEnabled) { mutableStateOf(libState.eqEnabled) }
    val eqStatus by PlaybackService.eqStatus.collectAsState()

    fun apply(newGains: List<Float>, newEnabled: Boolean) {
        gains = newGains
        enabled = newEnabled
        library.setEq(newGains, newEnabled)
        PlaybackService.requestEq(newGains, newEnabled)
    }

    Spacer(Modifier.height(16.dp))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("5-band equalizer", style = MaterialTheme.typography.titleMedium)
            Text(
                eqStatus,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = enabled,
            onCheckedChange = { apply(gains, it) },
        )
    }

    val labels = listOf("60", "230", "910", "3.6k", "14k")
    gains.forEachIndexed { index, gain ->
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "${labels[index]} hz",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.width(64.dp),
            )
            Slider(
                value = gain,
                onValueChange = { v ->
                    val next = gains.toMutableList().also { it[index] = v }
                    gains = next
                    PlaybackService.requestEq(next, enabled)
                },
                onValueChangeFinished = { apply(gains, enabled) },
                valueRange = -12f..12f,
                enabled = enabled,
                modifier = Modifier.weight(1f),
                colors = SliderDefaults.colors(
                    thumbColor = MaterialTheme.colorScheme.primary,
                    activeTrackColor = MaterialTheme.colorScheme.primary,
                ),
            )
            Text(
                "%+.0f db".format(gain),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.width(52.dp),
            )
        }
    }
    TextButton(onClick = { apply(List(5) { 0f }, enabled) }) {
        Text("reset flat")
    }
}

@Composable
private fun QueuePanel(state: PlayerUiState, controller: PlayerController) {
    Spacer(Modifier.height(16.dp))
    Text(
        "queue · ${state.queue.size} songs",
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.fillMaxWidth(),
    )
    Spacer(Modifier.height(8.dp))
    LazyColumn(
        Modifier
            .fillMaxWidth()
            .heightIn(max = 340.dp)
    ) {
        itemsIndexed(state.queue, key = { index, t -> "$index-${t.videoId}" }) { index, track ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { controller.playAt(index) }
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Artwork(track.artworkUrl, 40.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        track.title,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = if (index == state.currentIndex) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        fontWeight = if (index == state.currentIndex) {
                            FontWeight.Bold
                        } else {
                            FontWeight.Normal
                        },
                    )
                    Text(
                        track.artist,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (index != state.currentIndex) {
                    IconButton(onClick = { controller.removeFromQueue(index) }) {
                        Icon(
                            Icons.Filled.Delete,
                            contentDescription = "remove from queue",
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }
    }
}


/**
 * Floating mini video above the compact player. Hide pops it away
 * (audio keeps going in the WebView); the little chip brings it back.
 */
@Composable
fun MiniEmbedPlayer(
    state: PlayerUiState,
    controller: PlayerController,
    modifier: Modifier = Modifier,
) {
    if (!state.embedMode || state.current == null) return
    if (!state.embedVisible) {
        Box(modifier, contentAlignment = Alignment.BottomEnd) {
            TextButton(
                onClick = { controller.setEmbedVisible(true) },
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer),
            ) {
                Icon(
                    Icons.Filled.PictureInPictureAlt,
                    contentDescription = "show mini player",
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    "video",
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
        return
    }
    Box(modifier, contentAlignment = Alignment.BottomEnd) {
        Box(
            Modifier
                .width(224.dp)
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(14.dp))
                .background(androidx.compose.ui.graphics.Color.Black),
        ) {
            AndroidView(
                factory = { ctx ->
                    EmbedPlayer.view(ctx).also { wv ->
                        (wv.parent as? android.view.ViewGroup)?.removeView(wv)
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
            IconButton(
                onClick = { controller.setEmbedVisible(false) },
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(32.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.55f)),
            ) {
                Icon(
                    Icons.Filled.Close,
                    contentDescription = "hide mini player",
                    tint = androidx.compose.ui.graphics.Color.White,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}
