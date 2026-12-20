package app.unwalled.data

import android.content.Context
import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

data class LibraryState(
    val favorites: List<Track> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
    val history: List<Track> = emptyList(),
    val downloads: List<DownloadRecord> = emptyList(),
    /** 5-band EQ gains in dB for 60/230/910/3600/14000 Hz. */
    val eqGainsDb: List<Float> = List(5) { 0f },
    val eqEnabled: Boolean = true,
    val sponsorBlock: Boolean = true,
    val autoplay: Boolean = true,
    /** Mini-player (YouTube embed) instead of the resolver engine. */
    val miniPlayerMode: Boolean = false,
    /** Past search queries, most recent first, capped at 20. */
    val searchHistory: List<String> = emptyList(),
    val accent: String = "ultraviolet",
    val darkTheme: Boolean? = null, // null = follow system
) {
    fun isFavorite(videoId: String) = favorites.any { it.videoId == videoId }
    fun downloadFor(videoId: String) = downloads.firstOrNull { it.track.videoId == videoId }
}

/**
 * On-device library persistence: one JSON file in app-private storage,
 * atomic write-temp-then-rename, clean empty state on first run.
 * No account, no cloud — same ideal as the Linux app.
 */
class LibraryStore(context: Context) {

    private val file = File(context.filesDir, "library.json")
    private val json = Json { ignoreUnknownKeys = true }

    private val _state = MutableStateFlow(load())
    val state: StateFlow<LibraryState> = _state.asStateFlow()

    @Synchronized
    private fun update(transform: (LibraryState) -> LibraryState) {
        val next = transform(_state.value)
        _state.value = next
        save(next)
    }

    fun toggleFavorite(track: Track) = update { s ->
        if (s.isFavorite(track.videoId)) {
            s.copy(favorites = s.favorites.filterNot { it.videoId == track.videoId })
        } else {
            s.copy(favorites = listOf(track) + s.favorites)
        }
    }

    fun addHistory(track: Track) = update { s ->
        s.copy(history = (listOf(track) + s.history.filterNot { it.videoId == track.videoId }).take(100))
    }

    fun clearHistory() = update { it.copy(history = emptyList()) }

    fun addSearchQuery(query: String) = update {
        it.copy(searchHistory = SearchHistoryLogic.add(it.searchHistory, query))
    }

    fun removeSearchQuery(query: String) = update {
        it.copy(searchHistory = it.searchHistory.filterNot { q -> q.equals(query, ignoreCase = true) })
    }

    fun clearSearchHistory() = update { it.copy(searchHistory = emptyList()) }

    fun createPlaylist(name: String): Playlist {
        val playlist = Playlist(UUID.randomUUID().toString(), name.trim().ifBlank { "playlist" })
        update { it.copy(playlists = it.playlists + playlist) }
        return playlist
    }

    /** Create a playlist pre-filled (import). Dedupes by videoId, keeps order. */
    fun createPlaylistWithTracks(name: String, tracks: List<Track>): Playlist {
        val deduped = tracks.distinctBy { it.videoId }
        val playlist = Playlist(
            UUID.randomUUID().toString(),
            name.trim().ifBlank { "imported playlist" },
            deduped,
        )
        update { it.copy(playlists = it.playlists + playlist) }
        return playlist
    }

    fun deletePlaylist(id: String) = update { s ->
        s.copy(playlists = s.playlists.filterNot { it.id == id })
    }

    fun addToPlaylist(playlistId: String, track: Track) = update { s ->
        s.copy(playlists = s.playlists.map { p ->
            if (p.id == playlistId && p.tracks.none { it.videoId == track.videoId }) {
                p.copy(tracks = p.tracks + track)
            } else p
        })
    }

    fun removeFromPlaylist(playlistId: String, videoId: String) = update { s ->
        s.copy(playlists = s.playlists.map { p ->
            if (p.id == playlistId) p.copy(tracks = p.tracks.filterNot { it.videoId == videoId }) else p
        })
    }

    fun recordDownload(record: DownloadRecord) = update { s ->
        s.copy(
            downloads = listOf(record) +
                s.downloads.filterNot { it.track.videoId == record.track.videoId }
        )
    }

    fun removeDownload(videoId: String) = update { s ->
        s.copy(downloads = s.downloads.filterNot { it.track.videoId == videoId })
    }

    fun setEq(gainsDb: List<Float>, enabled: Boolean) = update {
        it.copy(eqGainsDb = gainsDb.take(5).padEnd(5, 0f), eqEnabled = enabled)
    }

    fun setSponsorBlock(on: Boolean) = update { it.copy(sponsorBlock = on) }
    fun setAutoplay(on: Boolean) = update { it.copy(autoplay = on) }
    fun setMiniPlayerMode(on: Boolean) = update { it.copy(miniPlayerMode = on) }
    fun setAccent(name: String) = update { it.copy(accent = name) }
    fun setDarkTheme(dark: Boolean?) = update { it.copy(darkTheme = dark) }

    private fun List<Float>.padEnd(size: Int, value: Float): List<Float> =
        if (this.size >= size) this else this + List(size - this.size) { value }

    // ------------------------------------------------------------ persistence

    private fun load(): LibraryState {
        return try {
            if (!file.exists()) return LibraryState()
            val root = json.parseToJsonElement(file.readText()).jsonObject
            fun tracks(key: String): List<Track> =
                (root[key] as? JsonArray)?.mapNotNull {
                    (it as? JsonObject)?.let(Track::fromJson)
                } ?: emptyList()
            LibraryState(
                favorites = tracks("favorites"),
                history = tracks("history"),
                playlists = (root["playlists"] as? JsonArray)?.mapNotNull {
                    (it as? JsonObject)?.let(Playlist::fromJson)
                } ?: emptyList(),
                downloads = (root["downloads"] as? JsonArray)?.mapNotNull {
                    (it as? JsonObject)?.let(DownloadRecord::fromJson)
                } ?: emptyList(),
                eqGainsDb = (root["eqGainsDb"] as? JsonArray)?.mapNotNull {
                    it.jsonPrimitive.floatOrNull
                }?.take(5)?.padEnd(5, 0f) ?: List(5) { 0f },
                eqEnabled = root["eqEnabled"]?.jsonPrimitive?.booleanOrNull ?: true,
                sponsorBlock = root["sponsorBlock"]?.jsonPrimitive?.booleanOrNull ?: true,
                autoplay = root["autoplay"]?.jsonPrimitive?.booleanOrNull ?: true,
                miniPlayerMode = root["miniPlayerMode"]?.jsonPrimitive?.booleanOrNull ?: false,
                searchHistory = (root["searchHistory"] as? JsonArray)?.mapNotNull {
                    it.jsonPrimitive.contentOrNull
                }?.filter { it.isNotBlank() }?.distinctBy { it.lowercase() }?.take(20) ?: emptyList(),
                accent = root["accent"]?.jsonPrimitive?.contentOrNull ?: "ultraviolet",
                darkTheme = root["darkTheme"]?.jsonPrimitive?.booleanOrNull,
            )
        } catch (_: Exception) {
            LibraryState()
        }
    }

    @Synchronized
    private fun save(state: LibraryState) {
        try {
            val root = buildJsonObject {
                put("favorites", buildJsonArray { state.favorites.forEach { add(it.toJson()) } })
                put("history", buildJsonArray { state.history.forEach { add(it.toJson()) } })
                put("playlists", buildJsonArray { state.playlists.forEach { add(it.toJson()) } })
                put("downloads", buildJsonArray { state.downloads.forEach { add(it.toJson()) } })
                put("eqGainsDb", buildJsonArray {
                    state.eqGainsDb.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) }
                })
                put("eqEnabled", state.eqEnabled)
                put("sponsorBlock", state.sponsorBlock)
                put("autoplay", state.autoplay)
                put("miniPlayerMode", state.miniPlayerMode)
                put("searchHistory", buildJsonArray {
                    state.searchHistory.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) }
                })
                put("accent", state.accent)
                state.darkTheme?.let { put("darkTheme", it) }
            }
            val tmp = File(file.parentFile, "library.json.tmp")
            tmp.writeText(root.toString())
            if (!tmp.renameTo(file)) {
                file.writeText(root.toString())
                tmp.delete()
            }
        } catch (_: Exception) {
            // Persistence failure must never crash playback; state stays in memory.
        }
    }
}

/** Pure search-history rules; unit tested. */
object SearchHistoryLogic {
    const val MAX = 20

    fun add(existing: List<String>, query: String): List<String> {
        val q = query.trim()
        if (q.isEmpty()) return existing
        return (listOf(q) + existing.filterNot { it.equals(q, ignoreCase = true) }).take(MAX)
    }

    /** History entries matching the typed text (substring, case-insensitive). */
    fun filter(existing: List<String>, query: String): List<String> {
        val q = query.trim()
        if (q.isEmpty()) return existing
        return existing.filter { it.contains(q, ignoreCase = true) }
    }
}
