package app.unwalled.net

import app.unwalled.data.Track
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Playlist import from the places people actually keep playlists:
 * public Spotify / Apple Music / YouTube links, and JSON/CSV/text files
 * (Exportify, Spotify data export, generic shapes, M3U, plain lines).
 *
 * Link sources are scraped from the public embed/page payloads — no API
 * keys, no accounts. Imported entries are matched to YouTube by search;
 * unmatched tracks are reported, never silently dropped.
 */
object PlaylistImport {

    const val MAX_ENTRIES = 200

    data class Entry(val title: String, val artist: String = "", val durationSec: Long = 0) {
        val label: String get() = if (artist.isBlank()) title else "$artist — $title"
    }

    /** [directTracks] is set for YouTube playlists (ids already known). */
    data class Imported(
        val name: String,
        val entries: List<Entry>,
        val directTracks: List<Track>? = null,
        val truncated: Boolean = false,
    )

    sealed interface Link {
        data class Spotify(val kind: String, val id: String) : Link
        data class Apple(val url: String) : Link
        data class YouTube(val playlistId: String) : Link
    }

    class ImportException(message: String) : IOException(message)

    private val json = Json { ignoreUnknownKeys = true }
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private const val BROWSER_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    // ---------------------------------------------------------------- links

    /** Pure; unit tested. Null = not a link we speak. */
    fun parseLink(text: String): Link? {
        val t = text.trim()
        Regex("""open\.spotify\.com/(?:intl-[a-zA-Z-]+/)?(?:embed/)?(playlist|album)/([A-Za-z0-9]+)""")
            .find(t)?.let { return Link.Spotify(it.groupValues[1], it.groupValues[2]) }
        Regex("""spotify:(playlist|album):([A-Za-z0-9]+)""")
            .find(t)?.let { return Link.Spotify(it.groupValues[1], it.groupValues[2]) }
        if (t.contains("music.apple.com") &&
            Regex("""/(playlist|album)/""").containsMatchIn(t)
        ) {
            return Link.Apple(t.substringBefore('?').substringBefore('#'))
        }
        if (t.contains("youtube.com") || t.contains("youtu.be")) {
            Regex("""[?&]list=([A-Za-z0-9_-]+)""").find(t)
                ?.let { return Link.YouTube(it.groupValues[1]) }
        }
        if (Regex("""^(PL|OLAK5uy_|RDCLAK5uy_)[A-Za-z0-9_-]{10,}$""").matches(t)) {
            return Link.YouTube(t)
        }
        return null
    }

    /** Blocking; IO dispatcher. */
    fun fetchLink(link: Link): Imported = when (link) {
        is Link.Spotify -> {
            val html = fetch("https://open.spotify.com/embed/${link.kind}/${link.id}")
            parseSpotifyEmbed(html)
                ?: throw ImportException(
                    "spotify wouldn't spill the track list. private playlist? " +
                        "(embed page had no track data — make it public and retry)"
                )
        }
        is Link.Apple -> {
            val html = fetch(link.url)
            parseApplePage(html)
                ?: throw ImportException(
                    "apple music kept the track list to itself. " +
                        "(no track data in the page — is the playlist public?)"
                )
        }
        is Link.YouTube -> {
            val (name, tracks) = Innertube.playlist(link.playlistId)
            if (tracks.isEmpty()) {
                throw ImportException(
                    "that youtube playlist came back empty. private? deleted? " +
                        "it won't say. (no tracks in browse response)"
                )
            }
            Imported(
                name = name.ifBlank { "youtube playlist" },
                entries = tracks.map { Entry(it.title, it.artist, it.durationSec) },
                directTracks = tracks.take(MAX_ENTRIES),
                truncated = tracks.size > MAX_ENTRIES,
            )
        }
    }

    private fun fetch(url: String): String {
        val request = Request.Builder().url(url)
            .header("User-Agent", BROWSER_UA)
            .header("Accept-Language", "en-US,en;q=0.9")
            .build()
        http.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw ImportException(
                    "the link said ${response.code} and slammed the door. " +
                        "(http ${response.code} fetching playlist page)"
                )
            }
            return body
        }
    }

    /** Spotify embed page: __NEXT_DATA__ JSON with entity.trackList. Pure. */
    fun parseSpotifyEmbed(html: String): Imported? {
        val raw = Regex("""<script id="__NEXT_DATA__"[^>]*>(.*?)</script>""", RegexOption.DOT_MATCHES_ALL)
            .find(html)?.groupValues?.get(1) ?: return null
        val root = try {
            json.parseToJsonElement(raw).jsonObject
        } catch (_: Exception) {
            return null
        }
        val entity = findObjectWithKey(root, "trackList") ?: return null
        val trackList = entity["trackList"] as? JsonArray ?: return null
        val entries = trackList.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val title = o["title"]?.jsonPrimitive?.contentOrNull?.trim()
                ?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            Entry(
                title = title,
                artist = o["subtitle"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty(),
                durationSec = (o["duration"]?.jsonPrimitive?.longOrNull ?: 0) / 1000,
            )
        }
        if (entries.isEmpty()) return null
        val name = entity["name"]?.jsonPrimitive?.contentOrNull
            ?: entity["title"]?.jsonPrimitive?.contentOrNull
            ?: "spotify playlist"
        return cap(name, entries)
    }

    /**
     * Apple Music page: serialized-server-data holds track-lockup items
     * with title + artistName + duration(ms); JSON-LD gives the playlist
     * name (its track list has no artists, so it's only a fallback).
     * Pure; unit tested.
     */
    fun parseApplePage(html: String): Imported? {
        var name: String? = null
        Regex("""<script[^>]*type="application/ld\+json"[^>]*>(.*?)</script>""", RegexOption.DOT_MATCHES_ALL)
            .find(html)?.groupValues?.get(1)?.let { raw ->
                try {
                    name = json.parseToJsonElement(raw).jsonObject["name"]
                        ?.jsonPrimitive?.contentOrNull
                } catch (_: Exception) {
                }
            }

        val ssd = Regex("""<script[^>]*id="serialized-server-data"[^>]*>(.*?)</script>""", RegexOption.DOT_MATCHES_ALL)
            .find(html)?.groupValues?.get(1)
        if (ssd != null) {
            try {
                val root = json.parseToJsonElement(unescapeHtml(ssd))
                val entries = mutableListOf<Entry>()
                fun walk(el: JsonElement) {
                    when (el) {
                        is JsonObject -> {
                            val artist = el["artistName"]?.jsonPrimitive?.contentOrNull
                            val title = el["title"]?.jsonPrimitive?.contentOrNull
                            if (!artist.isNullOrBlank() && !title.isNullOrBlank() &&
                                el.containsKey("duration")
                            ) {
                                entries += Entry(
                                    title = title.trim(),
                                    artist = artist.trim(),
                                    durationSec = (el["duration"]?.jsonPrimitive?.longOrNull ?: 0) / 1000,
                                )
                            }
                            el.values.forEach(::walk)
                        }
                        is JsonArray -> el.forEach(::walk)
                        else -> Unit
                    }
                }
                walk(root)
                if (entries.isNotEmpty()) return cap(name ?: "apple music playlist", entries)
            } catch (_: Exception) {
                // fall through to JSON-LD
            }
        }

        // Fallback: JSON-LD track names + ISO durations, no artists.
        val ld = Regex("""<script[^>]*type="application/ld\+json"[^>]*>(.*?)</script>""", RegexOption.DOT_MATCHES_ALL)
            .find(html)?.groupValues?.get(1) ?: return null
        val root = try {
            json.parseToJsonElement(ld).jsonObject
        } catch (_: Exception) {
            return null
        }
        val tracks = root["track"] as? JsonArray ?: return null
        val entries = tracks.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val title = o["name"]?.jsonPrimitive?.contentOrNull?.trim()
                ?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            Entry(title, "", parseIsoDuration(o["duration"]?.jsonPrimitive?.contentOrNull))
        }
        if (entries.isEmpty()) return null
        return cap(name ?: "apple music playlist", entries)
    }

    /** PT3M28S -> 208. Pure. */
    fun parseIsoDuration(text: String?): Long {
        if (text.isNullOrBlank()) return 0
        val m = Regex("""PT(?:(\d+)H)?(?:(\d+)M)?(?:(\d+)S)?""").matchEntire(text.trim())
            ?: return 0
        val (h, min, s) = m.destructured
        return (h.toLongOrNull() ?: 0) * 3600 + (min.toLongOrNull() ?: 0) * 60 +
            (s.toLongOrNull() ?: 0)
    }

    private fun findObjectWithKey(el: JsonElement, key: String): JsonObject? {
        return when (el) {
            is JsonObject -> {
                if (el[key] is JsonArray) el
                else el.values.firstNotNullOfOrNull { findObjectWithKey(it, key) }
            }
            is JsonArray -> el.firstNotNullOfOrNull { findObjectWithKey(it, key) }
            else -> null
        }
    }

    private fun unescapeHtml(s: String): String = s
        .replace("&quot;", "\"")
        .replace("&#34;", "\"")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&#39;", "'")

    private fun cap(name: String, entries: List<Entry>): Imported = Imported(
        name = name.trim().ifBlank { "imported playlist" },
        entries = entries.take(MAX_ENTRIES),
        truncated = entries.size > MAX_ENTRIES,
    )

    // ---------------------------------------------------------------- files

    /**
     * Parse an uploaded file by content, not extension. [fileName] only
     * seeds the playlist name. Pure; unit tested.
     */
    fun parseFile(content: String, fileName: String): Imported {
        val text = content.removePrefix("\uFEFF").trim()
        if (text.isEmpty()) {
            throw ImportException("that file is empty. bold choice, but no tracks in it.")
        }
        val fallbackName = fileName.substringBeforeLast('.')
            .replace('_', ' ').replace('-', ' ').trim()
            .ifBlank { "imported playlist" }
        val parsed = when {
            text.startsWith("{") || text.startsWith("[") -> parseJsonFile(text, fallbackName)
            text.contains("#EXTINF") || text.startsWith("#EXTM3U") ->
                cap(fallbackName, parseM3u(text))
            else -> parseDelimitedOrLines(text, fallbackName)
        }
        if (parsed.entries.isEmpty()) {
            throw ImportException(
                "couldn't find any tracks in that file. " +
                    "(supported: exportify csv, spotify export json, " +
                    "json/csv with title+artist, m3u, or 'artist - title' lines)"
            )
        }
        return parsed
    }

    private fun parseJsonFile(text: String, fallbackName: String): Imported {
        val root = try {
            json.parseToJsonElement(text)
        } catch (e: Exception) {
            throw ImportException("that json is doing parkour. (${e.message?.take(120)})")
        }
        // Spotify data export: {playlists:[{name, items:[{track:{trackName,artistName}}]}]}
        if (root is JsonObject) {
            val playlists = root["playlists"] as? JsonArray
            val first = playlists?.firstOrNull() as? JsonObject
            if (first != null) {
                val items = first["items"] as? JsonArray ?: JsonArray(emptyList())
                val entries = items.mapNotNull { el ->
                    val item = el as? JsonObject ?: return@mapNotNull null
                    val track = (item["track"] as? JsonObject) ?: item
                    entryFromObject(track)
                }
                val name = first["name"]?.jsonPrimitive?.contentOrNull ?: fallbackName
                return cap(name, entries)
            }
            // Generic object wrapping a list: {tracks:[...]} / {items:[...]} / {songs:[...]}
            for (key in listOf("tracks", "items", "songs", "playlist")) {
                val arr = root[key] as? JsonArray ?: continue
                val name = root["name"]?.jsonPrimitive?.contentOrNull
                    ?: root["title"]?.jsonPrimitive?.contentOrNull ?: fallbackName
                return cap(name, arr.mapNotNull { (it as? JsonObject)?.let(::entryFromObject) })
            }
            // Single track object.
            entryFromObject(root)?.let { return cap(fallbackName, listOf(it)) }
            return cap(fallbackName, emptyList())
        }
        if (root is JsonArray) {
            val entries = root.mapNotNull { el ->
                when (el) {
                    is JsonObject -> entryFromObject(el)
                    else -> el.jsonPrimitive.contentOrNull?.let { parseArtistTitleLine(it) }
                }
            }
            return cap(fallbackName, entries)
        }
        return cap(fallbackName, emptyList())
    }

    private fun entryFromObject(o: JsonObject): Entry? {
        fun str(vararg keys: String): String? {
            for (k in keys) {
                val v = o[k] ?: continue
                when (v) {
                    is JsonArray -> {
                        val joined = v.mapNotNull { item ->
                            when (item) {
                                is JsonObject -> item["name"]?.jsonPrimitive?.contentOrNull
                                else -> item.jsonPrimitive.contentOrNull
                            }
                        }.joinToString(", ")
                        if (joined.isNotBlank()) return joined
                    }
                    is JsonObject -> v["name"]?.jsonPrimitive?.contentOrNull?.let { return it }
                    else -> v.jsonPrimitive.contentOrNull?.takeIf { it.isNotBlank() }?.let { return it }
                }
            }
            return null
        }
        val title = str("trackName", "title", "name", "track", "song")?.trim()
            ?.takeIf { it.isNotBlank() } ?: return null
        val artist = str("artistName", "artist", "artists", "artistNames", "by")?.trim().orEmpty()
        val duration = durationFromObject(o)
        return Entry(title, artist, duration)
    }

    private fun durationFromObject(o: JsonObject): Long {
        for (k in listOf("durationMs", "duration_ms", "durationInMillis")) {
            o[k]?.jsonPrimitive?.longOrNull?.let { return it / 1000 }
        }
        for (k in listOf("durationSec", "duration_seconds", "duration")) {
            val prim = o[k]?.jsonPrimitive ?: continue
            prim.longOrNull?.let { return if (it > 3600) it / 1000 else it }
            prim.contentOrNull?.let { return parseIsoDuration(it).takeIf { d -> d > 0 }
                ?: app.unwalled.util.TextUtil.parseDuration(it) }
        }
        return 0
    }

    private fun parseM3u(text: String): List<Entry> {
        val entries = mutableListOf<Entry>()
        for (line in text.lineSequence()) {
            val t = line.trim()
            if (t.startsWith("#EXTINF")) {
                val afterColon = t.substringAfter(':', "")
                val dur = afterColon.substringBefore(',').trim().toLongOrNull() ?: 0
                val label = afterColon.substringAfter(',', "").trim()
                parseArtistTitleLine(label)?.let {
                    entries += it.copy(durationSec = if (dur > 0) dur else it.durationSec)
                }
            }
        }
        if (entries.isEmpty()) {
            // M3U without EXTINF: bare paths/urls carry no metadata worth guessing.
            return parsePlainLines(text)
        }
        return entries
    }

    private fun parseDelimitedOrLines(text: String, fallbackName: String): Imported {
        val lines = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        if (lines.isEmpty()) return cap(fallbackName, emptyList())
        val delimiter = when {
            lines.first().contains('\t') -> '\t'
            lines.first().contains(';') && !lines.first().contains(',') -> ';'
            else -> ','
        }
        val rows = lines.map { splitCsvLine(it, delimiter) }
        val header = rows.first().map { it.trim().lowercase() }
        val titleIdx = header.indexOfFirst {
            it in setOf("track name", "title", "name", "song", "track", "trackname")
        }
        val artistIdx = header.indexOfFirst {
            it in setOf("artist name(s)", "artist name", "artist", "artists", "artistname")
        }
        if (titleIdx >= 0) {
            val durationIdx = header.indexOfFirst {
                it.contains("duration")
            }
            val entries = rows.drop(1).mapNotNull { row ->
                val title = row.getOrNull(titleIdx)?.trim()?.takeIf { it.isNotBlank() }
                    ?: return@mapNotNull null
                val artist = if (artistIdx >= 0) {
                    row.getOrNull(artistIdx)?.trim().orEmpty()
                } else ""
                val duration = if (durationIdx >= 0) {
                    parseDurationCell(row.getOrNull(durationIdx), header[durationIdx])
                } else 0
                Entry(title, artist, duration)
            }
            return cap(fallbackName, entries)
        }
        // No recognisable header. Two+ columns with commas = title,artist
        // (only if most rows have 2+ cells and it doesn't look like prose).
        val multiCol = rows.count { it.size >= 2 }
        if (delimiter == ',' && multiCol >= maxOf(1, rows.size * 2 / 3) && rows.size > 1) {
            val entries = rows.mapNotNull { row ->
                val title = row.getOrNull(0)?.trim()?.takeIf { it.isNotBlank() }
                    ?: return@mapNotNull null
                Entry(title, row.getOrNull(1)?.trim().orEmpty())
            }
            if (entries.isNotEmpty()) return cap(fallbackName, entries)
        }
        return cap(fallbackName, parsePlainLines(text))
    }

    private fun parseDurationCell(cell: String?, header: String): Long {
        val v = cell?.trim()?.takeIf { it.isNotBlank() } ?: return 0
        v.toLongOrNull()?.let { n ->
            return if (header.contains("ms") || n > 3600) n / 1000 else n
        }
        return app.unwalled.util.TextUtil.parseDuration(v)
    }

    /** RFC4180-ish single-line split with quoted cells. Pure. */
    fun splitCsvLine(line: String, delimiter: Char = ','): List<String> {
        val out = mutableListOf<String>()
        val sb = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                inQuotes && c == '"' && i + 1 < line.length && line[i + 1] == '"' -> {
                    sb.append('"'); i++
                }
                c == '"' -> inQuotes = !inQuotes
                c == delimiter && !inQuotes -> {
                    out += sb.toString(); sb.clear()
                }
                else -> sb.append(c)
            }
            i++
        }
        out += sb.toString()
        return out
    }

    private fun parsePlainLines(text: String): List<Entry> =
        text.lineSequence().mapNotNull { parseArtistTitleLine(it.trim()) }.toList()

    /** "Artist - Title" (also en/em dash). Bare title lines pass through. */
    fun parseArtistTitleLine(line: String): Entry? {
        val t = line.trim().trimStart('-', '•', '*', ' ')
        if (t.isBlank() || t.startsWith("#") || t.startsWith("http://") ||
            t.startsWith("https://")
        ) return null
        for (sep in listOf(" - ", " – ", " — ")) {
            val idx = t.indexOf(sep)
            if (idx > 0) {
                val artist = t.substring(0, idx).trim()
                val title = t.substring(idx + sep.length).trim()
                if (title.isNotBlank()) return Entry(title, artist)
            }
        }
        return Entry(t, "")
    }

    // ------------------------------------------------------------- matching

    data class MatchResult(
        val matched: List<Track>,
        val unmatched: List<Entry>,
        val cancelled: Boolean = false,
        val searchFailures: Int = 0,
    )

    /** Prefer a result whose duration is within ~10s; else first. Pure. */
    fun pickBest(entry: Entry, results: List<Track>): Track? {
        if (results.isEmpty()) return null
        if (entry.durationSec > 0) {
            results.firstOrNull {
                it.durationSec > 0 &&
                    kotlin.math.abs(it.durationSec - entry.durationSec) <= 10
            }?.let { return it }
        }
        return results.first()
    }

    /**
     * Sequential matching with progress + cancellation. [search] is
     * injectable for tests. Blocking; call from IO dispatcher.
     */
    fun match(
        entries: List<Entry>,
        search: (String) -> List<Track> = { Innertube.search(it, limit = 10) },
        isCancelled: () -> Boolean = { false },
        onProgress: (done: Int, total: Int, current: Entry) -> Unit = { _, _, _ -> },
    ): MatchResult {
        val matched = mutableListOf<Track>()
        val seen = mutableSetOf<String>()
        val unmatched = mutableListOf<Entry>()
        var failures = 0
        var cancelled = false
        for ((index, entry) in entries.withIndex()) {
            if (isCancelled()) {
                cancelled = true
                unmatched += entries.drop(index)
                break
            }
            onProgress(index, entries.size, entry)
            val query = listOf(entry.artist, entry.title)
                .filter { it.isNotBlank() }.joinToString(" ")
            val results = try {
                search(query)
            } catch (_: Exception) {
                failures++
                emptyList()
            }
            val best = pickBest(entry, results)
            if (best == null) {
                unmatched += entry
            } else if (seen.add(best.videoId)) {
                matched += best
            }
            // duplicate videoId: already in the playlist, not "unmatched"
        }
        onProgress(entries.size, entries.size, entries.lastOrNull() ?: Entry(""))
        return MatchResult(matched, unmatched, cancelled, failures)
    }
}
