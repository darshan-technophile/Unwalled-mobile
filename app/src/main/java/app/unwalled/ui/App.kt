package app.unwalled.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.unwalled.data.LibraryState
import app.unwalled.data.SearchHistoryLogic
import app.unwalled.data.LibraryStore
import app.unwalled.data.Playlist
import app.unwalled.data.Track
import app.unwalled.download.Downloader
import app.unwalled.net.Innertube
import app.unwalled.playback.PlayerController
import app.unwalled.util.TextUtil
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Tab(val label: String) {
    HOME("home"), SEARCH("search"), LIBRARY("library"), DOWNLOADS("downloads")
}

private sealed interface LoadState {
    data object Loading : LoadState
    data class Ready(
        val tracks: List<Track>,
        val continuation: String? = null,
        val loadingMore: Boolean = false,
    ) : LoadState
    data class Failed(val message: String) : LoadState
}

/**
 * Search-tab state hoisted to the root so switching tabs and coming
 * back restores the query, filter, results and scroll position
 * instead of starting fresh.
 */
private class SearchUiState {
    var query by mutableStateOf("")
    var results by mutableStateOf<LoadState?>(null)
    var mode by mutableStateOf(Innertube.SearchMode.ALL)
    var searchedQuery by mutableStateOf("")
    var suggestions by mutableStateOf<List<String>>(emptyList())
    val resultsListState = LazyListState()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UnwalledRoot(
    library: LibraryStore,
    pendingLinkTrack: Track?,
    onPendingLinkConsumed: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val controller = remember { PlayerController(context.applicationContext, library) }
    val downloader = remember { Downloader(context.applicationContext, library) }

    DisposableEffect(controller) {
        controller.connect()
        onDispose { controller.release() }
    }

    val libState by library.state.collectAsState()
    val playerState by controller.state.collectAsState()
    val downloadProgress by downloader.progress.collectAsState()

    var tab by remember { mutableStateOf(Tab.HOME) }
    val searchState = remember { SearchUiState() }
    var trending by remember { mutableStateOf<LoadState>(LoadState.Loading) }
    var bannerError by remember { mutableStateOf<String?>(null) }
    var showFullPlayer by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var playlistPickerFor by remember { mutableStateOf<Track?>(null) }

    fun loadTrending() {
        trending = LoadState.Loading
        scope.launch {
            trending = try {
                // DS-confirmed query from the Linux app; do not change.
                val page = withContext(Dispatchers.IO) {
                    Innertube.searchPage("trending music hits", Innertube.SearchMode.SONGS)
                }
                LoadState.Ready(page.tracks, page.continuation)
            } catch (e: Exception) {
                LoadState.Failed(e.message ?: "trending took a nap")
            }
        }
    }

    fun loadMoreTrending() {
        val current = trending as? LoadState.Ready ?: return
        val token = current.continuation ?: return
        if (current.loadingMore) return
        trending = current.copy(loadingMore = true)
        scope.launch {
            trending = try {
                val page = withContext(Dispatchers.IO) {
                    Innertube.searchPage("", Innertube.SearchMode.SONGS, token)
                }
                val seen = current.tracks.map { it.videoId }.toSet()
                current.copy(
                    tracks = current.tracks + page.tracks.filter { it.videoId !in seen },
                    continuation = page.continuation,
                    loadingMore = false,
                )
            } catch (e: Exception) {
                bannerError = "load more tripped. (${e.message})"
                current.copy(loadingMore = false)
            }
        }
    }

    LaunchedEffect(Unit) { loadTrending() }

    LaunchedEffect(pendingLinkTrack) {
        val track = pendingLinkTrack ?: return@LaunchedEffect
        controller.playTrack(track)
        onPendingLinkConsumed()
    }

    val errorToShow = bannerError ?: playerState.error

    fun download(track: Track) {
        scope.launch {
            try {
                downloader.download(track)
            } catch (e: Exception) {
                bannerError = "download face-planted. (${e.message})"
            }
        }
    }

    Scaffold(
        bottomBar = {
            Column {
                if (!showFullPlayer && playerState.embedMode) {
                    // Video lives in the player sheet where the thumbnail
                    // was. Keep the WebView attached (invisible) while
                    // browsing so embed audio doesn't die with the sheet.
                    androidx.compose.ui.viewinterop.AndroidView(
                        factory = { ctx ->
                            app.unwalled.playback.EmbedPlayer.view(ctx).also { wv ->
                                (wv.parent as? android.view.ViewGroup)?.removeView(wv)
                            }
                        },
                        modifier = Modifier.size(1.dp),
                    )
                }
                if (playerState.current != null) {
                    CompactPlayer(
                        state = playerState,
                        onToggle = { controller.togglePlayPause() },
                        onNext = { controller.next() },
                        onOpen = { showFullPlayer = true },
                    )
                }
                NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceVariant) {
                    NavigationBarItem(
                        selected = tab == Tab.HOME,
                        onClick = { tab = Tab.HOME },
                        icon = { Icon(Icons.Filled.Home, contentDescription = "home") },
                        label = { Text("home") },
                    )
                    NavigationBarItem(
                        selected = tab == Tab.SEARCH,
                        onClick = { tab = Tab.SEARCH },
                        icon = { Icon(Icons.Filled.Search, contentDescription = "search") },
                        label = { Text("search") },
                    )
                    NavigationBarItem(
                        selected = tab == Tab.LIBRARY,
                        onClick = { tab = Tab.LIBRARY },
                        icon = { Icon(Icons.Filled.LibraryMusic, contentDescription = "library") },
                        label = { Text("library") },
                    )
                    NavigationBarItem(
                        selected = tab == Tab.DOWNLOADS,
                        onClick = { tab = Tab.DOWNLOADS },
                        icon = { Icon(Icons.Filled.Download, contentDescription = "downloads") },
                        label = { Text("downloads") },
                    )
                }
            }
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .background(MaterialTheme.colorScheme.background)
        ) {
            // header
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "unwalled",
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Text(
                        "music without paywalls",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = { showSettings = true }) {
                    Icon(Icons.Filled.Settings, contentDescription = "settings")
                }
            }

            if (errorToShow != null) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.errorContainer)
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        errorToShow,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = {
                        bannerError = null
                        controller.clearError()
                    }) {
                        Icon(Icons.Filled.Close, contentDescription = "dismiss error")
                    }
                }
            }

            when (tab) {
                Tab.HOME -> HomeTab(
                    trending = trending,
                    libState = libState,
                    currentVideoId = playerState.current?.videoId,
                    onRetry = { loadTrending() },
                    onLoadMore = { loadMoreTrending() },
                    onPlay = { tracks, index -> controller.playQueue(tracks, index) },
                    onDownload = { download(it) },
                    onToggleFavorite = { library.toggleFavorite(it) },
                    onPlayNext = { controller.playNext(it) },
                    onAddToQueue = { controller.addToQueue(it) },
                    onAddToPlaylist = { playlistPickerFor = it },
                )
                Tab.SEARCH -> SearchTab(
                    state = searchState,
                    library = library,
                    libState = libState,
                    currentVideoId = playerState.current?.videoId,
                    onPlay = { tracks, index -> controller.playQueue(tracks, index) },
                    onPlaySingle = { controller.playTrack(it) },
                    onDownload = { download(it) },
                    onToggleFavorite = { library.toggleFavorite(it) },
                    onPlayNext = { controller.playNext(it) },
                    onAddToQueue = { controller.addToQueue(it) },
                    onAddToPlaylist = { playlistPickerFor = it },
                    onError = { bannerError = it },
                )
                Tab.LIBRARY -> LibraryTab(
                    library = library,
                    libState = libState,
                    currentVideoId = playerState.current?.videoId,
                    onPlay = { tracks, index -> controller.playQueue(tracks, index) },
                    onDownload = { download(it) },
                    onToggleFavorite = { library.toggleFavorite(it) },
                    onPlayNext = { controller.playNext(it) },
                    onAddToQueue = { controller.addToQueue(it) },
                    onAddToPlaylist = { playlistPickerFor = it },
                    onCreatePlaylist = { library.createPlaylist(it) },
                    onDeletePlaylist = { library.deletePlaylist(it) },
                    onRemoveFromPlaylist = { pid, vid -> library.removeFromPlaylist(pid, vid) },
                    onClearHistory = { library.clearHistory() },
                )
                Tab.DOWNLOADS -> DownloadsTab(
                    onAdoptExisting = { scope.launch { downloader.adoptExisting() } },
                    libState = libState,
                    progress = downloadProgress,
                    currentVideoId = playerState.current?.videoId,
                    onPlay = { tracks, index -> controller.playQueue(tracks, index) },
                    onDelete = { record ->
                        scope.launch {
                            try {
                                downloader.delete(record)
                            } catch (e: Exception) {
                                bannerError = "that file refuses to leave. (${e.message})"
                            }
                        }
                    },
                )
            }
        }
    }

    if (showFullPlayer && playerState.current != null) {
        FullPlayerSheet(
            state = playerState,
            libState = libState,
            controller = controller,
            library = library,
            onDownload = { download(it) },
            onDismiss = { showFullPlayer = false },
        )
    }

    if (showSettings) {
        SettingsSheet(
            libState = libState,
            library = library,
            controller = controller,
            onDismiss = { showSettings = false },
        )
    }

    playlistPickerFor?.let { track ->
        PlaylistPickerDialog(
            playlists = libState.playlists,
            onPick = { playlist ->
                library.addToPlaylist(playlist.id, track)
                playlistPickerFor = null
            },
            onCreateAndPick = { name ->
                val created = library.createPlaylist(name)
                library.addToPlaylist(created.id, track)
                playlistPickerFor = null
            },
            onDismiss = { playlistPickerFor = null },
        )
    }
}

// --------------------------------------------------------------------- tabs

@Composable
private fun HomeTab(
    trending: LoadState,
    libState: LibraryState,
    currentVideoId: String?,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    onPlay: (List<Track>, Int) -> Unit,
    onDownload: (Track) -> Unit,
    onToggleFavorite: (Track) -> Unit,
    onPlayNext: (Track) -> Unit,
    onAddToQueue: (Track) -> Unit,
    onAddToPlaylist: (Track) -> Unit,
) {
    // Browse-by-category: tap a chip, get a full paginated list.
    val scope = rememberCoroutineScope()
    var browseTitle by remember { mutableStateOf<String?>(null) }
    var browse by remember { mutableStateOf<LoadState?>(null) }
    var browseQuery by remember { mutableStateOf("") }

    fun openCategory(title: String, query: String) {
        browseTitle = title
        browseQuery = query
        browse = LoadState.Loading
        scope.launch {
            browse = try {
                val page = withContext(Dispatchers.IO) {
                    Innertube.searchPage(query, Innertube.SearchMode.SONGS)
                }
                LoadState.Ready(page.tracks, page.continuation)
            } catch (e: Exception) {
                LoadState.Failed(e.message ?: "that category wandered off")
            }
        }
    }

    fun loadMoreBrowse() {
        val current = browse as? LoadState.Ready ?: return
        val token = current.continuation ?: return
        if (current.loadingMore) return
        browse = current.copy(loadingMore = true)
        scope.launch {
            browse = try {
                val page = withContext(Dispatchers.IO) {
                    Innertube.searchPage("", Innertube.SearchMode.SONGS, token)
                }
                val seen = current.tracks.map { it.videoId }.toSet()
                current.copy(
                    tracks = current.tracks + page.tracks.filter { it.videoId !in seen },
                    continuation = page.continuation,
                    loadingMore = false,
                )
            } catch (e: Exception) {
                current.copy(loadingMore = false)
            }
        }
    }

    if (browseTitle != null) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { browseTitle = null; browse = null }) {
                    Icon(Icons.Filled.ArrowBack, contentDescription = "back to trending")
                }
                Text(
                    browseTitle!!,
                    style = MaterialTheme.typography.titleLarge,
                )
            }
            when (val b = browse) {
                null, LoadState.Loading -> Box(
                    Modifier.fillMaxSize(), contentAlignment = Alignment.Center,
                ) { CircularProgressIndicator(color = MaterialTheme.colorScheme.primary) }
                is LoadState.Failed -> Column(
                    Modifier.fillMaxSize().padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text("that category wandered off", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        b.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(16.dp))
                    TextButton(onClick = { openCategory(browseTitle!!, browseQuery) }) {
                        Text("retry")
                    }
                }
                is LoadState.Ready -> TrackList(
                    tracks = b.tracks,
                    libState = libState,
                    currentVideoId = currentVideoId,
                    onPlay = { index -> onPlay(b.tracks, index) },
                    onDownload = onDownload,
                    onToggleFavorite = onToggleFavorite,
                    onPlayNext = onPlayNext,
                    onAddToQueue = onAddToQueue,
                    onAddToPlaylist = onAddToPlaylist,
                    hasMore = b.continuation != null,
                    loadingMore = b.loadingMore,
                    onLoadMore = { loadMoreBrowse() },
                )
            }
        }
        return
    }

    Column(Modifier.fillMaxSize()) {
        CategoryRows(onPick = { title, query -> openCategory(title, query) })
        Text(
            "trending",
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
        )
        when (trending) {
            LoadState.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            }
            is LoadState.Failed -> Column(
                Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("trending is playing hide and seek", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                Text(
                    trending.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(16.dp))
                TextButton(onClick = onRetry) {
                    Icon(Icons.Filled.Refresh, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("retry")
                }
                if (libState.downloads.isNotEmpty()) {
                    Text(
                        "your downloads still play offline from the downloads tab",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            is LoadState.Ready -> TrackList(
                tracks = trending.tracks,
                libState = libState,
                currentVideoId = currentVideoId,
                onPlay = { index -> onPlay(trending.tracks, index) },
                onDownload = onDownload,
                onToggleFavorite = onToggleFavorite,
                onPlayNext = onPlayNext,
                onAddToQueue = onAddToQueue,
                onAddToPlaylist = onAddToPlaylist,
                hasMore = trending.continuation != null,
                loadingMore = trending.loadingMore,
                onLoadMore = onLoadMore,
            )
        }
    }
}

private val BROWSE_GENRES = listOf(
    "pop", "bollywood", "rock", "hip hop", "lofi", "jazz", "classical",
    "edm", "indie", "metal", "r&b", "country", "devotional", "ghazal",
)
private val BROWSE_LANGUAGES = listOf(
    "hindi", "english", "tamil", "telugu", "punjabi", "malayalam",
    "kannada", "bengali", "marathi", "korean", "spanish", "japanese",
)
private val BROWSE_ARTISTS = listOf(
    "arijit singh", "shreya ghoshal", "a.r. rahman", "anirudh ravichander",
    "diljit dosanjh", "sidhu moose wala", "taylor swift", "the weeknd",
    "billie eilish", "ed sheeran", "eminem", "bts",
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CategoryRows(onPick: (String, String) -> Unit) {
    Column(Modifier.padding(top = 4.dp)) {
        CategoryRow("style", BROWSE_GENRES) { onPick(it, "$it music hits") }
        CategoryRow("language", BROWSE_LANGUAGES) { onPick("$it songs", "$it songs hits") }
        CategoryRow("artists", BROWSE_ARTISTS) { onPick(it, it) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CategoryRow(label: String, items: List<String>, onPick: (String) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 20.dp, end = 10.dp).width(64.dp),
        )
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(end = 16.dp),
        ) {
            items(items) { item ->
                FilterChip(
                    selected = false,
                    onClick = { onPick(item) },
                    label = { Text(item) },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchTab(
    state: SearchUiState,
    library: LibraryStore,
    libState: LibraryState,
    currentVideoId: String?,
    onPlay: (List<Track>, Int) -> Unit,
    onPlaySingle: (Track) -> Unit,
    onDownload: (Track) -> Unit,
    onToggleFavorite: (Track) -> Unit,
    onPlayNext: (Track) -> Unit,
    onAddToQueue: (Track) -> Unit,
    onAddToPlaylist: (Track) -> Unit,
    onError: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }

    fun runSearch(
        newMode: Innertube.SearchMode = state.mode,
        queryOverride: String? = null,
    ) {
        val q = (queryOverride ?: state.query).trim()
        if (q.isEmpty()) return
        state.query = q
        focusManager.clearFocus()
        Track.videoIdFromUrl(q)?.let { id ->
            if (q.contains("youtube") || q.contains("youtu.be")) {
                onPlaySingle(Track(id, "youtube link"))
                return
            }
        }
        library.addSearchQuery(q)
        state.searchedQuery = q
        state.results = LoadState.Loading
        scope.launch {
            state.results = try {
                val page = withContext(Dispatchers.IO) { Innertube.searchPage(q, newMode) }
                LoadState.Ready(page.tracks, page.continuation)
            } catch (e: Exception) {
                LoadState.Failed(e.message ?: "search tripped over its own feet")
            }
        }
    }

    fun loadMore() {
        val current = state.results as? LoadState.Ready ?: return
        val token = current.continuation ?: return
        if (current.loadingMore) return
        state.results = current.copy(loadingMore = true)
        scope.launch {
            state.results = try {
                val page = withContext(Dispatchers.IO) {
                    Innertube.searchPage("", state.mode, token)
                }
                val seen = current.tracks.map { it.videoId }.toSet()
                current.copy(
                    tracks = current.tracks + page.tracks.filter { it.videoId !in seen },
                    continuation = page.continuation,
                    loadingMore = false,
                )
            } catch (e: Exception) {
                onError("load more tripped. (${e.message})")
                current.copy(loadingMore = false)
            }
        }
    }

    // Autocomplete: debounce, stale requests die with the effect.
    // Offline/failure just leaves history standing there looking useful.
    LaunchedEffect(state.query, focused) {
        val q = state.query.trim()
        if (!focused || q.isEmpty()) {
            state.suggestions = emptyList()
            return@LaunchedEffect
        }
        delay(250)
        state.suggestions = withContext(Dispatchers.IO) { Innertube.suggest(q) }
    }

    val historyMatches = SearchHistoryLogic.filter(libState.searchHistory, state.query)
    val suggestionMatches = state.suggestions.filterNot { sug ->
        sug.equals(state.query.trim(), ignoreCase = true) ||
            historyMatches.any { it.equals(sug, ignoreCase = true) }
    }
    // History + suggestions take over while the field is focused;
    // results wait underneath, untouched, for when focus leaves.
    val showPanel = focused

    Column(Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = state.query,
            onValueChange = { state.query = it },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .onFocusChanged { focused = it.isFocused },
            placeholder = { Text("search youtube, or paste a link") },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            trailingIcon = {
                if (state.query.isNotEmpty()) {
                    IconButton(onClick = { state.query = "" }) {
                        Icon(Icons.Filled.Close, contentDescription = "clear")
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(999.dp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { runSearch() }),
        )
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for ((m, label) in listOf(
                Innertube.SearchMode.ALL to "all videos",
                Innertube.SearchMode.SONGS to "songs",
                Innertube.SearchMode.VIDEOS to "music videos",
            )) {
                FilterChip(
                    selected = state.mode == m,
                    onClick = {
                        state.mode = m
                        if (state.searchedQuery.isNotEmpty()) runSearch(m)
                    },
                    label = { Text(label) },
                )
            }
        }
        if (showPanel) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                if (historyMatches.isNotEmpty()) {
                    item(key = "history-header") {
                        Row(
                            Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "recent searches",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = { library.clearSearchHistory() }) {
                                Text("clear all")
                            }
                        }
                    }
                    items(historyMatches, key = { "history-$it" }) { entry ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable { runSearch(queryOverride = entry) }
                                .padding(start = 20.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Filled.History,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(Modifier.width(14.dp))
                            Text(
                                entry,
                                style = MaterialTheme.typography.bodyLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(onClick = { library.removeSearchQuery(entry) }) {
                                Icon(
                                    Icons.Filled.Close,
                                    contentDescription = "remove $entry from history",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
                if (suggestionMatches.isNotEmpty()) {
                    item(key = "suggestions-header") {
                        Text(
                            "suggestions",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 20.dp, top = 14.dp, bottom = 4.dp),
                        )
                    }
                    items(suggestionMatches, key = { "suggestion-$it" }) { entry ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable { runSearch(queryOverride = entry) }
                                .padding(horizontal = 20.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Filled.Search,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(Modifier.width(14.dp))
                            Text(
                                entry,
                                style = MaterialTheme.typography.bodyLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (historyMatches.isEmpty() && suggestionMatches.isEmpty()) {
                    item(key = "panel-empty") {
                        Box(
                            Modifier.fillMaxWidth().padding(32.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                "search anything on youtube.\nno account, no ads.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            return@Column
        }
        when (val r = state.results) {
            null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    "search anything on youtube.\nno account, no ads.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            LoadState.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            }
            is LoadState.Failed -> Column(
                Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("search tripped over its own feet", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                Text(
                    r.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(16.dp))
                TextButton(onClick = { runSearch() }) { Text("retry") }
            }
            is LoadState.Ready -> {
                if (r.tracks.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("no results", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    TrackList(
                        tracks = r.tracks,
                        libState = libState,
                        currentVideoId = currentVideoId,
                        onPlay = { index -> onPlay(r.tracks, index) },
                        onDownload = onDownload,
                        onToggleFavorite = onToggleFavorite,
                        onPlayNext = onPlayNext,
                        onAddToQueue = onAddToQueue,
                        onAddToPlaylist = onAddToPlaylist,
                        hasMore = r.continuation != null,
                        loadingMore = r.loadingMore,
                        onLoadMore = { loadMore() },
                        listState = state.resultsListState,
                    )
                }
            }
        }
    }
}

@Composable
private fun LibraryTab(
    library: LibraryStore,
    libState: LibraryState,
    currentVideoId: String?,
    onPlay: (List<Track>, Int) -> Unit,
    onDownload: (Track) -> Unit,
    onToggleFavorite: (Track) -> Unit,
    onPlayNext: (Track) -> Unit,
    onAddToQueue: (Track) -> Unit,
    onAddToPlaylist: (Track) -> Unit,
    onCreatePlaylist: (String) -> Unit,
    onDeletePlaylist: (String) -> Unit,
    onRemoveFromPlaylist: (String, String) -> Unit,
    onClearHistory: () -> Unit,
) {
    var showCreate by remember { mutableStateOf(false) }
    var showImport by remember { mutableStateOf(false) }
    var folderStatus by remember { mutableStateOf<String?>(null) }
    val folderScope = androidx.compose.runtime.rememberCoroutineScope()
    val folderContext = androidx.compose.ui.platform.LocalContext.current
    val folderLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            folderStatus = "scanning folder…"
            folderScope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        app.unwalled.data.LocalFolder.scan(folderContext, treeUri)
                    }
                }
                folderStatus = result.fold(
                    onSuccess = { r ->
                        if (r.tracks.isEmpty()) {
                            "no audio files in that folder. it tried its best."
                        } else {
                            library.createPlaylistWithTracks(r.folderName, r.tracks)
                            "imported ${r.tracks.size} songs from ${r.folderName}"
                        }
                    },
                    onFailure = { "folder import face-planted. (${it.message})" },
                )
            }
        }
    }
    var openPlaylistId by remember { mutableStateOf<String?>(null) }
    val openPlaylist = libState.playlists.firstOrNull { it.id == openPlaylistId }

    if (openPlaylist != null) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = { openPlaylistId = null }) { Text("← library") }
                Text(
                    openPlaylist.name,
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (openPlaylist.tracks.isNotEmpty()) {
                    IconButton(onClick = { onPlay(openPlaylist.tracks, 0) }) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = "play playlist")
                    }
                }
                IconButton(onClick = {
                    onDeletePlaylist(openPlaylist.id)
                    openPlaylistId = null
                }) {
                    Icon(Icons.Filled.Delete, contentDescription = "delete playlist")
                }
            }
            if (openPlaylist.tracks.isEmpty()) {
                EmptyNote("this playlist is empty.\nadd songs from any track's menu.")
            } else {
                TrackList(
                    tracks = openPlaylist.tracks,
                    libState = libState,
                    currentVideoId = currentVideoId,
                    onPlay = { index -> onPlay(openPlaylist.tracks, index) },
                    onDownload = onDownload,
                    onToggleFavorite = onToggleFavorite,
                    onPlayNext = onPlayNext,
                    onAddToQueue = onAddToQueue,
                    onAddToPlaylist = onAddToPlaylist,
                    onRemove = { track -> onRemoveFromPlaylist(openPlaylist.id, track.videoId) },
                )
            }
        }
        return
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        item {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "playlists",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                )
                TextButton(onClick = { showImport = true }) {
                    Icon(Icons.Filled.Download, contentDescription = null)
                    Text("import")
                }
                TextButton(onClick = { folderLauncher.launch(null) }) {
                    Icon(Icons.Filled.LibraryMusic, contentDescription = null)
                    Text("folder")
                }
                TextButton(onClick = { showCreate = true }) {
                    Icon(Icons.Filled.Add, contentDescription = null)
                    Text("new")
                }
            }
        }
        if (folderStatus != null) {
            item {
                Text(
                    folderStatus!!,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                )
            }
        }
        if (libState.playlists.isEmpty()) {
            item { EmptyNote("no playlists yet.") }
        } else {
            items(libState.playlists, key = { it.id }) { playlist ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { openPlaylistId = playlist.id }
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Filled.QueueMusic,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(playlist.name, style = MaterialTheme.typography.titleMedium)
                        Text(
                            "${playlist.tracks.size} songs",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            }
        }

        item {
            Text(
                "favorites",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
            )
        }
        if (libState.favorites.isEmpty()) {
            item { EmptyNote("nothing favorited yet.\ntap the heart on any song.") }
        } else {
            itemsIndexed(libState.favorites, key = { _, t -> "fav-${t.videoId}" }) { index, track ->
                TrackRow(
                    track = track,
                    libState = libState,
                    isCurrent = track.videoId == currentVideoId,
                    onPlay = { onPlay(libState.favorites, index) },
                    onDownload = { onDownload(track) },
                    onToggleFavorite = { onToggleFavorite(track) },
                    onPlayNext = { onPlayNext(track) },
                    onAddToQueue = { onAddToQueue(track) },
                    onAddToPlaylist = { onAddToPlaylist(track) },
                )
            }
        }

        item {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "history",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f),
                )
                if (libState.history.isNotEmpty()) {
                    TextButton(onClick = onClearHistory) { Text("clear") }
                }
            }
        }
        if (libState.history.isEmpty()) {
            item { EmptyNote("songs you play will show up here.") }
        } else {
            itemsIndexed(libState.history, key = { _, t -> "hist-${t.videoId}" }) { index, track ->
                TrackRow(
                    track = track,
                    libState = libState,
                    isCurrent = track.videoId == currentVideoId,
                    onPlay = { onPlay(libState.history, index) },
                    onDownload = { onDownload(track) },
                    onToggleFavorite = { onToggleFavorite(track) },
                    onPlayNext = { onPlayNext(track) },
                    onAddToQueue = { onAddToQueue(track) },
                    onAddToPlaylist = { onAddToPlaylist(track) },
                )
            }
        }
    }

    if (showImport) {
        ImportPlaylistSheet(
            library = library,
            onDismiss = { showImport = false },
        )
    }

    if (showCreate) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showCreate = false },
            title = { Text("new playlist") },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    placeholder = { Text("playlist name") },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (name.isNotBlank()) onCreatePlaylist(name)
                    showCreate = false
                }) { Text("create") }
            },
            dismissButton = {
                TextButton(onClick = { showCreate = false }) { Text("cancel") }
            },
        )
    }
}

@Composable
private fun DownloadsTab(
    onAdoptExisting: () -> Unit,
    libState: LibraryState,
    progress: Map<String, Downloader.Progress>,
    currentVideoId: String?,
    onPlay: (List<Track>, Int) -> Unit,
    onDelete: (app.unwalled.data.DownloadRecord) -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var mediaPermission by remember {
        mutableStateOf(
            androidx.core.content.ContextCompat.checkSelfPermission(
                context, android.Manifest.permission.READ_MEDIA_AUDIO
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED ||
                android.os.Build.VERSION.SDK_INT < 33
        )
    }
    // Audio permission alone hides plain .mp4s (video collection).
    val permissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        mediaPermission = grants.values.any { it }
        if (mediaPermission) onAdoptExisting()
    }
    LaunchedEffect(Unit) { onAdoptExisting() }
    Column(Modifier.fillMaxSize()) {
        Text(
            "downloads",
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
        )
        Text(
            "real files in music/unwalled — yours to keep, play anywhere.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 20.dp),
        )
        Spacer(Modifier.height(8.dp))

        if (progress.isNotEmpty()) {
            Column(Modifier.padding(horizontal = 20.dp)) {
                progress.values.forEach { p ->
                    Text(
                        "${p.label}… ${(p.fraction * 100).toInt()}%",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    LinearProgressIndicator(
                        progress = { p.fraction },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 6.dp),
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }

        if (!mediaPermission) {
            TextButton(
                onClick = {
                    permissionLauncher.launch(
                        arrayOf(
                            android.Manifest.permission.READ_MEDIA_AUDIO,
                            android.Manifest.permission.READ_MEDIA_VIDEO,
                        )
                    )
                },
                modifier = Modifier.padding(horizontal = 12.dp),
            ) { Text("already have files in music/unwalled? show them") }
        } else {
            TextButton(
                onClick = onAdoptExisting,
                modifier = Modifier.padding(horizontal = 12.dp),
            ) { Text("rescan music/unwalled folder") }
        }
        if (libState.downloads.isEmpty()) {
            EmptyNote("no downloads yet.\ndownloaded songs play offline, even with no signal.")
        } else {
            val tracks = libState.downloads.map { it.track }
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                itemsIndexed(libState.downloads, key = { _, r -> r.track.videoId }) { index, record ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onPlay(tracks, index) }
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Artwork(record.track.artworkUrl, 52.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                record.track.title,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = if (record.track.videoId == currentVideoId) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                            )
                            Text(
                                listOf(
                                    record.track.artist,
                                    TextUtil.formatDuration(record.track.durationSec),
                                    TextUtil.formatBytes(record.sizeBytes),
                                ).filter { it.isNotBlank() }.joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                record.filename,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        IconButton(onClick = { onDelete(record) }) {
                            Icon(Icons.Filled.Delete, contentDescription = "delete download")
                        }
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ shared

@Composable
fun EmptyNote(text: String) {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
fun Artwork(url: String?, size: androidx.compose.ui.unit.Dp) {
    Box(
        Modifier
            .size(size)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        if (url != null) {
            AsyncImage(
                model = url,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Icon(
                Icons.Filled.LibraryMusic,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        }
    }
}

@Composable
private fun TrackList(
    tracks: List<Track>,
    libState: LibraryState,
    currentVideoId: String?,
    onPlay: (Int) -> Unit,
    onDownload: (Track) -> Unit,
    onToggleFavorite: (Track) -> Unit,
    onPlayNext: (Track) -> Unit,
    onAddToQueue: (Track) -> Unit,
    onAddToPlaylist: (Track) -> Unit,
    onRemove: ((Track) -> Unit)? = null,
    hasMore: Boolean = false,
    loadingMore: Boolean = false,
    onLoadMore: (() -> Unit)? = null,
    listState: LazyListState? = null,
) {
    val fallbackState = rememberLazyListState()
    LazyColumn(
        Modifier.fillMaxSize(),
        state = listState ?: fallbackState,
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        itemsIndexed(tracks, key = { _, t -> t.videoId }) { index, track ->
            TrackRow(
                track = track,
                libState = libState,
                isCurrent = track.videoId == currentVideoId,
                onPlay = { onPlay(index) },
                onDownload = { onDownload(track) },
                onToggleFavorite = { onToggleFavorite(track) },
                onPlayNext = { onPlayNext(track) },
                onAddToQueue = { onAddToQueue(track) },
                onAddToPlaylist = { onAddToPlaylist(track) },
                onRemove = onRemove?.let { { it(track) } },
            )
        }
        if (hasMore && onLoadMore != null) {
            item(key = "load-more") {
                Box(
                    Modifier.fillMaxWidth().padding(vertical = 16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (loadingMore) {
                        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                    } else {
                        TextButton(onClick = onLoadMore) { Text("load more") }
                    }
                }
            }
        }
    }
}

@Composable
fun TrackRow(
    track: Track,
    libState: LibraryState,
    isCurrent: Boolean,
    onPlay: () -> Unit,
    onDownload: () -> Unit,
    onToggleFavorite: () -> Unit,
    onPlayNext: () -> Unit,
    onAddToQueue: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onRemove: (() -> Unit)? = null,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val downloaded = libState.downloadFor(track.videoId) != null
    val favorite = libState.isFavorite(track.videoId)

    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onPlay() }
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(track.artworkUrl, 52.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                track.title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = if (isCurrent) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurface,
            )
            Text(
                listOf(
                    track.artist,
                    if (track.durationSec > 0) TextUtil.formatDuration(track.durationSec) else "",
                    if (downloaded) "downloaded" else "",
                ).filter { it.isNotBlank() }.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = onToggleFavorite) {
            Icon(
                if (favorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                contentDescription = if (favorite) "unfavorite" else "favorite",
                tint = if (favorite) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Box {
            IconButton(onClick = { menuOpen = true }) {
                Icon(Icons.Filled.MoreVert, contentDescription = "more options")
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(
                    text = { Text("play next") },
                    onClick = { menuOpen = false; onPlayNext() },
                )
                DropdownMenuItem(
                    text = { Text("add to queue") },
                    onClick = { menuOpen = false; onAddToQueue() },
                )
                DropdownMenuItem(
                    text = { Text("add to playlist") },
                    leadingIcon = { Icon(Icons.Filled.PlaylistAdd, contentDescription = null) },
                    onClick = { menuOpen = false; onAddToPlaylist() },
                )
                DropdownMenuItem(
                    text = { Text(if (downloaded) "downloaded ✓" else "download") },
                    leadingIcon = { Icon(Icons.Filled.Download, contentDescription = null) },
                    enabled = !downloaded,
                    onClick = { menuOpen = false; onDownload() },
                )
                if (onRemove != null) {
                    DropdownMenuItem(
                        text = { Text("remove from playlist") },
                        onClick = { menuOpen = false; onRemove() },
                    )
                }
            }
        }
    }
}

@Composable
private fun PlaylistPickerDialog(
    playlists: List<Playlist>,
    onPick: (Playlist) -> Unit,
    onCreateAndPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var newName by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("add to playlist") },
        text = {
            Column {
                if (playlists.isEmpty()) {
                    Text(
                        "no playlists yet — create one below.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(12.dp))
                }
                playlists.forEach { playlist ->
                    TextButton(
                        onClick = { onPick(playlist) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            "${playlist.name}  (${playlist.tracks.size})",
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    placeholder = { Text("new playlist name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { if (newName.isNotBlank()) onCreateAndPick(newName) },
                enabled = newName.isNotBlank(),
            ) { Text("create + add") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("cancel") }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsSheet(
    libState: LibraryState,
    library: LibraryStore,
    controller: app.unwalled.playback.PlayerController,
    onDismiss: () -> Unit,
) {
    androidx.compose.material3.ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = androidx.compose.material3.rememberModalBottomSheetState(
            skipPartiallyExpanded = true,
        ),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.92f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 8.dp)
                .padding(bottom = 32.dp)
        ) {
            Text("settings", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(16.dp))

            SettingRow(
                title = "sponsorblock",
                subtitle = "skip sponsor / intro / outro segments",
                checked = libState.sponsorBlock,
                onChecked = { library.setSponsorBlock(it) },
            )
            SettingRow(
                title = "mini player mode",
                subtitle = "play the youtube video embed instead of the " +
                    "resolver — no downloads/eq, but no 403 wall either. " +
                    "also kicks in automatically when the resolver gets walled",
                checked = libState.miniPlayerMode,
                onChecked = { controller.setMiniPlayerMode(it) },
            )
            SettingRow(
                title = "autoplay",
                subtitle = "keep playing related songs when the queue ends",
                checked = libState.autoplay,
                onChecked = { library.setAutoplay(it) },
            )
            SettingRow(
                title = "dark theme",
                subtitle = when (libState.darkTheme) {
                    null -> "following system — tap to force dark"
                    true -> "forced dark — tap for light"
                    false -> "forced light — tap to follow system"
                },
                checked = libState.darkTheme == true,
                onChecked = {
                    library.setDarkTheme(
                        when (libState.darkTheme) {
                            null -> true
                            true -> false
                            false -> null
                        }
                    )
                },
            )

            Spacer(Modifier.height(12.dp))
            Text("accent colour", style = MaterialTheme.typography.titleMedium)
            Text(
                "ultraviolet is home, the rest are guests",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ACCENTS.forEach { (name, color) ->
                    val selected = libState.accent == name
                    Box(
                        Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(color)
                            .clickable { library.setAccent(name) }
                            .padding(3.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (selected) {
                            Icon(
                                Icons.Filled.Check,
                                contentDescription = "$name selected",
                                tint = androidx.compose.ui.graphics.Color.White,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(20.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            Spacer(Modifier.height(16.dp))
            Text(
                "unwalled — music without paywalls.\nno ads, no account. downloads are real files in music/unwalled.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            CreditLine()
        }
    }
}

@Composable
private fun SettingRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onChecked: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = onChecked)
    }
}

@Composable
private fun CreditLine() {
    val uriHandler = LocalUriHandler.current
    val accent = MaterialTheme.colorScheme.primary
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val linkStyle = SpanStyle(color = accent, textDecoration = TextDecoration.Underline)
    Column(Modifier.fillMaxWidth()) {
        Text(
            "made by darshan",
            style = MaterialTheme.typography.bodySmall,
            color = muted,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            buildAnnotatedString { withStyle(linkStyle) { append("@darsh.ml") } },
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .clickable {
                    runCatching { uriHandler.openUri("https://www.instagram.com/darsh.ml/") }
                }
                .padding(vertical = 14.dp),
        )
        Text(
            " · ",
            style = MaterialTheme.typography.bodySmall,
            color = muted,
        )
        Text(
            buildAnnotatedString {
                withStyle(linkStyle) { append("github.com/darshan-technophile") }
            },
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .clickable {
                    runCatching {
                        uriHandler.openUri("https://github.com/darshan-technophile")
                    }
                }
                .padding(vertical = 14.dp),
        )
        }
        Text(
            buildAnnotatedString {
                withStyle(linkStyle) { append("★ leave a star on github") }
            },
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .clickable {
                    runCatching {
                        uriHandler.openUri(
                            "https://github.com/darshan-technophile/Unwalled-mobile"
                        )
                    }
                }
                .padding(vertical = 14.dp),
        )
    }
}
