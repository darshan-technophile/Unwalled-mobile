package app.unwalled.net

import app.unwalled.data.Track
import app.unwalled.util.TextUtil
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder

/**
 * Original, minimal Innertube client written for Unwalled.
 *
 * Search uses the WEB_REMIX (YouTube Music web) client with a plain WEB
 * fallback. Stream resolution tries several player clients in order —
 * acceptance changes over time and by IP reputation, so no single client is
 * trusted. Every failure carries the real playability reason so the UI can
 * show what actually happened instead of a spinner forever.
 */
object Innertube {

    private val json = Json { ignoreUnknownKeys = true }
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private const val BASE = "https://www.youtube.com/youtubei/v1"
    // Public web-client key shipped in youtube.com pages; not a secret.
    private const val WEB_KEY = "AIzaSyAO_FJ2SlqU8Q4STEHLGCilw_Y9_11qcW8"

    data class Client(
        val clientName: String,
        val clientVersion: String,
        val userAgent: String,
        val extra: Map<String, Any> = emptyMap(),
        val clientIdHeader: String? = null,
    )

    private val webRemix = Client(
        clientName = "WEB_REMIX",
        clientVersion = "1.20241202.01.00",
        userAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
        clientIdHeader = "67",
    )
    private val web = Client(
        clientName = "WEB",
        clientVersion = "2.20241202.01.00",
        userAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
        clientIdHeader = "1",
    )
    private val visionOs = Client(
        clientName = "VISIONOS",
        clientVersion = "1.02",
        userAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15",
        extra = mapOf(
            "deviceMake" to "Apple",
            "deviceModel" to "RealityDevice14,1",
            "osName" to "visionOS",
            "osVersion" to "2.0",
        ),
        clientIdHeader = "101",
    )
    private val androidVr = Client(
        clientName = "ANDROID_VR",
        clientVersion = "1.62.27",
        userAgent = "com.google.android.apps.youtube.vr.oculus/1.62.27 (Linux; U; Android 12L; en_US; Quest 3; Build/SQ3A.220605.009.A1; Cronet/132.0.6808.3)",
        extra = mapOf(
            "deviceMake" to "Oculus",
            "deviceModel" to "Quest 3",
            "osName" to "Android",
            "osVersion" to "12L",
            "androidSdkVersion" to 32,
        ),
        clientIdHeader = "28",
    )
    private val android = Client(
        clientName = "ANDROID",
        clientVersion = "19.47.53",
        userAgent = "com.google.android.youtube/19.47.53 (Linux; U; Android 14; en_US; Pixel 8; Build/AP2A.240905.003) gzip",
        extra = mapOf(
            "deviceMake" to "Google",
            "deviceModel" to "Pixel 8",
            "osName" to "Android",
            "osVersion" to "14",
            "androidSdkVersion" to 34,
        ),
        clientIdHeader = "3",
    )

    // Note: IOS / ANDROID / TV-embedded player identities were probed on
    // 2026-12-18 and returned HTTP 400 FAILED_PRECONDITION from datacenter
    // IPs, so they are not in the rotation. VISIONOS, ANDROID_VR,
    // ANDROID_MUSIC and WEB_REMIX all answer properly. On a hard
    // datacenter IP they return LOGIN_REQUIRED (bot check) even with
    // visitorData and a BotGuard-minted PO token (probed 2026-12-18
    // evening, JSDOM and real Chromium minting); on a non-walled
    // connection VISIONOS + visitorData + playbackContext returns
    // direct URLs with no PO token. See RESOLVER_SMOKE.md.
    private val androidMusic = Client(
        clientName = "ANDROID_MUSIC",
        clientVersion = "7.27.52",
        userAgent = "com.google.android.apps.youtube.music/7.27.52 (Linux; U; Android 14; en_US; Pixel 8) gzip",
        extra = mapOf(
            "deviceMake" to "Google",
            "deviceModel" to "Pixel 8",
            "osName" to "Android",
            "osVersion" to "14",
            "androidSdkVersion" to 34,
        ),
        clientIdHeader = "21",
    )

    // Probed 2026-12-19 from a non-walled connection: VISIONOS,
    // ANDROID_VR (both versions) and IOS return direct audio URLs with
    // ranged GET 206. IOS_MUSIC / ANDROID_CREATOR / ANDROID_MUSIC
    // returned LOGIN_REQUIRED ("Please sign in"), TVHTML5/MWEB
    // UNPLAYABLE, embedded players 403/ERROR — so IOS joins the
    // rotation and the dead ends stay out. ANDROID_MUSIC/WEB_REMIX
    // remain as last resorts; acceptance varies by network.
    private val ios = Client(
        clientName = "IOS",
        clientVersion = "20.11.6",
        userAgent = "com.google.ios.youtube/20.11.6 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X; en_US)",
        extra = mapOf(
            "deviceMake" to "Apple",
            "deviceModel" to "iPhone16,2",
            "osName" to "iOS",
            "osVersion" to "18.3.2.22D82",
        ),
        clientIdHeader = "5",
    )
    private val androidVrNew = androidVr.copy(
        clientVersion = "1.65.10",
        userAgent = "com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; en_US; Quest 3; Build/SQ3A.220605.009.A1; Cronet/132.0.6808.3)",
    )

    private val playerClients =
        listOf(visionOs, androidVrNew, ios, androidVr, webRemix, androidMusic)

    class ResolveException(message: String) : IOException(message)

    data class StreamInfo(
        val url: String,
        val mimeType: String,
        val extension: String,
        val bitrate: Int,
        val clientName: String,
    )

    // ------------------------------------------------------------------ http

    /**
     * Session visitorData captured from any Innertube responseContext.
     * Player requests must carry it: probed 2026-12-18, VISIONOS without
     * visitorData returned LOGIN_REQUIRED even with a minted PO token,
     * while visitorData + playbackContext returned direct stream URLs
     * with no PO token at all on a non-walled connection. On a hard
     * datacenter IP neither helps (PO token included) — see
     * RESOLVER_SMOKE.md.
     */
    @Volatile
    private var visitorData: String? = null

    /** Pure extraction; unit tested. */
    fun extractVisitorData(root: JsonObject): String? =
        ((root["responseContext"] as? JsonObject)
            ?.get("visitorData") as? JsonPrimitive)?.contentOrNull
            ?.takeIf { it.isNotBlank() }

    private fun post(client: Client, endpoint: String, body: JsonObject): JsonObject {
        val url = "$BASE/$endpoint?key=$WEB_KEY&prettyPrint=false"
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", client.userAgent)
            .header("Content-Type", "application/json")
            .header("X-YouTube-Client-Name", client.clientIdHeader ?: "1")
            .header("X-YouTube-Client-Version", client.clientVersion)
            .header("Origin", "https://www.youtube.com")
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        http.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw ResolveException("youtube $endpoint http ${response.code}: ${text.take(200)}")
            }
            val root = json.parseToJsonElement(text).jsonObject
            extractVisitorData(root)?.let { visitorData = it }
            return root
        }
    }

    private fun context(client: Client): JsonObject = buildJsonObject {
        putJsonObject("client") {
            put("clientName", client.clientName)
            put("clientVersion", client.clientVersion)
            put("hl", "en")
            put("gl", "IN")
            visitorData?.let { put("visitorData", it) }
            for ((k, v) in client.extra) {
                when (v) {
                    is Int -> put(k, v)
                    else -> put(k, v.toString())
                }
            }
        }
        putJsonObject("user") { put("lockedSafetyMode", false) }
    }

    // ---------------------------------------------------------------- search

    /**
     * Search flavours. ALL is regular YouTube search (WEB client): every
     * video, not just music. SONGS / VIDEOS are YouTube Music's own
     * filters (WEB_REMIX + params). Probed 2026-12-19: a plain WEB_REMIX
     * search returns ~13 mixed results with no continuation, which felt
     * like a handful; filtered searches return 20 a page and paginate,
     * WEB returns ~20 videos a page and paginates.
     */
    enum class SearchMode { ALL, SONGS, VIDEOS }

    data class SearchPage(val tracks: List<Track>, val continuation: String?)

    // YouTube Music search filter params (songs / videos), as shipped in
    // music.youtube.com search URLs.
    private const val PARAMS_SONGS = "EgWKAQIIAWoMEA4QChADEAQQCRAFEAo="
    private const val PARAMS_VIDEOS = "EgWKAQIQAWoMEA4QChADEAQQCRAFEAo="

    /**
     * One page of search results. Pass the previous page's continuation
     * token to get the next page (query is ignored then; the token
     * carries it). Blocking; call from IO dispatcher.
     */
    fun searchPage(
        query: String,
        mode: SearchMode,
        continuation: String? = null,
    ): SearchPage {
        val client = if (mode == SearchMode.ALL) web else webRemix
        val body = buildJsonObject {
            put("context", context(client))
            if (continuation != null) {
                put("continuation", continuation)
            } else {
                put("query", query)
                when (mode) {
                    SearchMode.SONGS -> put("params", PARAMS_SONGS)
                    SearchMode.VIDEOS -> put("params", PARAMS_VIDEOS)
                    SearchMode.ALL -> Unit
                }
            }
        }
        val root = post(client, "search", body)
        return SearchPage(parseSearchResults(root), extractContinuation(root))
    }

    /**
     * Next-page token, wherever this client hides it: WEB_REMIX puts it
     * in musicShelfRenderer continuations (nextContinuationData), WEB in
     * a continuationItemRenderer's continuationCommand. Pure; unit tested.
     */
    fun extractContinuation(root: JsonElement): String? {
        var found: String? = null
        fun walk(el: JsonElement) {
            if (found != null) return
            when (el) {
                is JsonObject -> {
                    ((el["nextContinuationData"] as? JsonObject)
                        ?.get("continuation") as? JsonPrimitive)?.contentOrNull
                        ?.takeIf { it.isNotBlank() }?.let { found = it; return }
                    (el["continuationItemRenderer"] as? JsonObject)?.let { item ->
                        fun hunt(e: JsonElement) {
                            if (found != null) return
                            when (e) {
                                is JsonObject -> {
                                    ((e["continuationCommand"] as? JsonObject)
                                        ?.get("token") as? JsonPrimitive)?.contentOrNull
                                        ?.takeIf { it.isNotBlank() }?.let { found = it; return }
                                    e.values.forEach(::hunt)
                                }
                                is JsonArray -> e.forEach(::hunt)
                                else -> Unit
                            }
                        }
                        hunt(item)
                        if (found != null) return
                    }
                    el.values.forEach(::walk)
                }
                is JsonArray -> el.forEach(::walk)
                else -> Unit
            }
        }
        walk(root)
        return found
    }

    /** Blocking; call from IO dispatcher. Songs-first, for matching. */
    fun search(query: String, limit: Int = 30): List<Track> {
        val errors = mutableListOf<String>()
        for (mode in listOf(SearchMode.SONGS, SearchMode.ALL)) {
            try {
                val tracks = searchPage(query, mode).tracks.take(limit)
                if (tracks.isNotEmpty()) return tracks
                errors += "$mode: no results parsed"
            } catch (e: Exception) {
                errors += "$mode: ${e.message}"
            }
        }
        throw ResolveException("search face-planted. (${errors.joinToString("; ")})")
    }

    /**
     * Autocomplete suggestions for a partial query (YouTube suggest
     * endpoint, ds=yt). Best-effort: empty on any failure so the UI can
     * fall back to local history. Blocking; call from IO dispatcher.
     */
    fun suggest(query: String): List<String> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        return try {
            val url = "https://suggestqueries.google.com/complete/search" +
                "?client=firefox&ds=yt&q=" + URLEncoder.encode(q, "UTF-8")
            val req = Request.Builder().url(url)
                .header("User-Agent", web.userAgent).build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                parseSuggestions(resp.body?.string().orEmpty())
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** Parse ["query", ["suggestion", ...], ...]. Pure; unit tested. */
    fun parseSuggestions(body: String): List<String> = try {
        val arr = json.parseToJsonElement(body) as? JsonArray ?: return emptyList()
        (arr.getOrNull(1) as? JsonArray)?.mapNotNull {
            (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { s -> s.isNotEmpty() }
        }?.distinctBy { it.lowercase() }?.take(10) ?: emptyList()
    } catch (_: Exception) {
        emptyList()
    }

    /** Related tracks for autoplay/radio. Best-effort: empty on failure. */
    fun related(videoId: String, limit: Int = 15): List<Track> {
        return try {
            val body = buildJsonObject {
                put("context", context(webRemix))
                put("videoId", videoId)
                put("playlistId", "RDAMVM$videoId")
                put("isAudioOnly", true)
            }
            val root = post(webRemix, "next", body)
            parseSearchResults(root).filter { it.videoId != videoId }.take(limit)
        } catch (_: Exception) {
            emptyList()
        }
    }

    /**
     * Public YouTube / YouTube Music playlist via browse VL{id}.
     * Returns (playlist title, tracks). Blocking; IO dispatcher.
     * Probed 2026-12-19: WEB_REMIX on www.youtube.com returns the full
     * track list as musicResponsiveListItemRenderer items.
     */
    fun playlist(playlistId: String): Pair<String, List<Track>> {
        val browseId = if (playlistId.startsWith("VL")) playlistId else "VL$playlistId"
        val errors = mutableListOf<String>()
        for (client in listOf(webRemix, web)) {
            try {
                val body = buildJsonObject {
                    put("context", context(client))
                    put("browseId", browseId)
                }
                val root = post(client, "browse", body)
                val tracks = parseSearchResults(root)
                if (tracks.isNotEmpty()) return playlistTitle(root) to tracks
                errors += "${client.clientName}: no tracks parsed"
            } catch (e: Exception) {
                errors += "${client.clientName}: ${e.message}"
            }
        }
        throw ResolveException("that playlist is playing hard to get. (${errors.joinToString("; ")})")
    }

    /** Playlist title from a browse header renderer, best-effort. Pure-ish. */
    fun playlistTitle(root: JsonElement): String {
        var found: String? = null
        fun walk(el: JsonElement, depth: Int) {
            if (found != null || depth > 10) return
            when (el) {
                is JsonObject -> {
                    for ((key, value) in el) {
                        if (key.contains("Header") && value is JsonObject) {
                            runsText(value["title"])?.takeIf { it.isNotBlank() }
                                ?.let { found = it; return }
                        }
                        walk(value, depth + 1)
                        if (found != null) return
                    }
                }
                is JsonArray -> el.forEach { walk(it, depth + 1) }
                else -> Unit
            }
        }
        walk(root, 0)
        return found?.trim().orEmpty()
    }

    /** Walk the response tree collecting every renderer that carries a video. */
    fun parseSearchResults(root: JsonElement): List<Track> {
        val out = LinkedHashMap<String, Track>()
        fun walk(el: JsonElement) {
            when (el) {
                is JsonObject -> {
                    for ((key, value) in el) {
                        if (key in RENDERER_KEYS && value is JsonObject) {
                            parseRenderer(value)?.let { t ->
                                if (t.videoId !in out) out[t.videoId] = t
                            }
                        }
                        walk(value)
                    }
                }
                is JsonArray -> el.forEach(::walk)
                else -> Unit
            }
        }
        walk(root)
        return out.values.toList()
    }

    private val RENDERER_KEYS = setOf(
        "musicResponsiveListItemRenderer",
        "videoRenderer",
        "compactVideoRenderer",
        "playlistPanelVideoRenderer",
        "musicTwoRowItemRenderer",
    )

    private fun parseRenderer(r: JsonObject): Track? {
        val videoId = findVideoId(r) ?: return null
        if (!Track.isValidVideoId(videoId)) return null

        val title = runsText(r["title"]) ?: runsText(flexColumn(r, 0)) ?: return null
        if (title.isBlank()) return null

        // artist / channel + duration live in different places per renderer
        var artist = runsText(r["ownerText"]) ?: runsText(r["shortBylineText"])
            ?: runsText(r["longBylineText"]) ?: ""
        var duration = TextUtil.parseDuration(runsText(r["lengthText"]))

        if (artist.isBlank() || duration == 0L) {
            val second = flexRuns(flexColumn(r, 1))
            for (run in second) {
                val d = TextUtil.parseDuration(run)
                if (d > 0 && duration == 0L) duration = d
                else if (artist.isBlank() && run.isNotBlank() && run != "•" &&
                    !run.contains("views", ignoreCase = true) &&
                    !run.equals("song", true) && !run.equals("video", true)
                ) artist = run
            }
        }
        artist = artist.removeSuffix(" - Topic").trim()

        val thumb = largestThumbnail(r)
        return Track(videoId, title.trim(), artist, duration, thumb)
    }

    private fun findVideoId(r: JsonObject): String? {
        (r["videoId"] as? JsonPrimitive)?.contentOrNull?.let { return it }
        ((r["playlistItemData"] as? JsonObject)?.get("videoId") as? JsonPrimitive)
            ?.contentOrNull?.let { return it }
        // navigationEndpoint.watchEndpoint.videoId anywhere shallow
        fun search(el: JsonElement, depth: Int): String? {
            if (depth > 6) return null
            return when (el) {
                is JsonObject -> {
                    ((el["watchEndpoint"] as? JsonObject)?.get("videoId") as? JsonPrimitive)
                        ?.contentOrNull?.let { return it }
                    el.values.firstNotNullOfOrNull { search(it, depth + 1) }
                }
                is JsonArray -> el.firstNotNullOfOrNull { search(it, depth + 1) }
                else -> null
            }
        }
        return search(r, 0)
    }

    private fun flexColumn(r: JsonObject, index: Int): JsonObject? {
        val cols = r["flexColumns"] as? JsonArray ?: return null
        val col = cols.getOrNull(index) as? JsonObject ?: return null
        val renderer = col["musicResponsiveListItemFlexColumnRenderer"] as? JsonObject ?: return null
        return renderer["text"] as? JsonObject
    }

    private fun flexRuns(textObj: JsonObject?): List<String> {
        val runs = textObj?.get("runs") as? JsonArray ?: return emptyList()
        return runs.mapNotNull {
            ((it as? JsonObject)?.get("text") as? JsonPrimitive)?.contentOrNull?.trim()
        }.filter { it.isNotEmpty() }
    }

    private fun runsText(el: JsonElement?): String? {
        val obj = el as? JsonObject ?: return null
        (obj["simpleText"] as? JsonPrimitive)?.contentOrNull?.let { return it }
        val runs = obj["runs"] as? JsonArray ?: return null
        val joined = runs.mapNotNull {
            ((it as? JsonObject)?.get("text") as? JsonPrimitive)?.contentOrNull
        }.joinToString("")
        return joined.ifBlank { null }
    }

    private fun largestThumbnail(r: JsonObject): String? {
        var best: Pair<Int, String>? = null
        fun walk(el: JsonElement, depth: Int) {
            if (depth > 8) return
            when (el) {
                is JsonObject -> {
                    val url = (el["url"] as? JsonPrimitive)?.contentOrNull
                    val w = (el["width"] as? JsonPrimitive)?.intOrNull ?: 0
                    if (url != null && (url.contains("ytimg") || url.contains("googleusercontent"))) {
                        if (best == null || w > best!!.first) best = w to url
                    }
                    el.values.forEach { walk(it, depth + 1) }
                }
                is JsonArray -> el.forEach { walk(it, depth + 1) }
                else -> Unit
            }
        }
        walk(r, 0)
        return best?.second
    }

    // ---------------------------------------------------------------- player

    private data class CachedStream(val info: StreamInfo, val atMs: Long)
    private val streamCache = mutableMapOf<String, CachedStream>()
    private const val CACHE_TTL_MS = 60 * 60 * 1000L

    /** Blocking; call from IO dispatcher (or ExoPlayer loader thread). */
    @Synchronized
    fun resolveStream(videoId: String): StreamInfo {
        streamCache[videoId]?.let {
            if (System.currentTimeMillis() - it.atMs < CACHE_TTL_MS) return it.info
        }
        if (visitorData == null) {
            // Player requests need visitorData (see field doc). Normally
            // search/trending already captured it; if the user plays from
            // favorites/downloads first, prime it with one search call.
            try {
                search("trending music hits", limit = 1)
            } catch (_: Exception) {
                // best-effort; player rotation below reports the real error
            }
        }
        val errors = mutableListOf<String>()
        for (attempt in 0..1) {
            for (client in playerClients) {
                try {
                    val info = resolveWith(client, videoId)
                    streamCache[videoId] = CachedStream(info, System.currentTimeMillis())
                    return info
                } catch (e: Exception) {
                    errors += "${client.clientName}: ${e.message}"
                }
            }
            // Whole rotation walled: the session visitorData may be
            // stale/flagged. Drop it, prime a fresh one, retry once.
            if (attempt == 0 && errors.any { "LOGIN_REQUIRED" in it }) {
                visitorData = null
                try {
                    search("trending music hits", limit = 1)
                } catch (_: Exception) {
                }
                if (visitorData == null) break
            } else break
        }
        throw ResolveException(
            "youtube said no. rude. (" + errors.joinToString("; ") + ")"
        )
    }

    /** Drop a cached stream (e.g. its URL 403'd mid-play) so the next
     *  resolve mints a fresh one through the full client rotation. */
    @Synchronized
    fun invalidate(videoId: String) {
        streamCache.remove(videoId)
    }

    private fun resolveWith(client: Client, videoId: String): StreamInfo {
        val body = buildJsonObject {
            put("context", context(client))
            put("videoId", videoId)
            put("playbackContext", buildJsonObject {
                putJsonObject("contentPlaybackContext") {
                    put("html5Preference", "HTML5_PREF_WANTS")
                }
            })
            put("racyCheckOk", true)
            put("contentCheckOk", true)
        }
        val root = post(client, "player", body)
        return parsePlayerResponse(root, client.clientName)
    }

    /** Pure parse of a player response; unit tested. */
    fun parsePlayerResponse(root: JsonObject, clientName: String): StreamInfo {
        val status = (root["playabilityStatus"] as? JsonObject)
        val state = status?.get("status")?.jsonPrimitive?.contentOrNull
        if (state != null && state != "OK") {
            val reason = status["reason"]?.jsonPrimitive?.contentOrNull
                ?: (status["errorScreen"] as? JsonObject)?.toString()?.take(160)
                ?: state
            throw ResolveException("$state: $reason")
        }
        val streaming = root["streamingData"] as? JsonObject
            ?: throw ResolveException("no streamingData (bot check or PO token required)")
        val adaptive = (streaming["adaptiveFormats"] as? JsonArray).orEmpty()
        val progressive = (streaming["formats"] as? JsonArray).orEmpty()

        data class Fmt(val itag: Int, val url: String, val mime: String, val bitrate: Int)
        fun formats(arr: JsonArray): List<Fmt> = arr.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val url = o["url"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            Fmt(
                itag = o["itag"]?.jsonPrimitive?.intOrNull ?: -1,
                url = url,
                mime = o["mimeType"]?.jsonPrimitive?.contentOrNull ?: "",
                bitrate = o["bitrate"]?.jsonPrimitive?.intOrNull
                    ?: o["averageBitrate"]?.jsonPrimitive?.intOrNull ?: 0,
            )
        }

        val audio = formats(adaptive).filter { it.mime.startsWith("audio/") }
        val chosen = audio.firstOrNull { it.itag == 140 }
            ?: audio.filter { it.mime.contains("mp4") }.maxByOrNull { it.bitrate }
            ?: audio.maxByOrNull { it.bitrate }
            ?: formats(progressive).maxByOrNull { it.bitrate }
            ?: throw ResolveException("no direct audio url (signature cipher / PO token required)")

        val ext = when {
            chosen.mime.contains("mp4") -> "m4a"
            chosen.mime.contains("webm") -> "webm"
            else -> "m4a"
        }
        return StreamInfo(chosen.url, chosen.mime.substringBefore(';'), ext, chosen.bitrate, clientName)
    }

    private fun JsonArray?.orEmpty(): JsonArray = this ?: JsonArray(emptyList())

    // ------------------------------------------------------------ sponsorblock

    data class Segment(val startSec: Double, val endSec: Double, val category: String)

    /** Best-effort; empty list on any failure. Blocking, IO dispatcher. */
    fun sponsorSegments(videoId: String): List<Segment> {
        return try {
            val url = "https://sponsor.ajay.app/api/skipSegments?videoID=$videoId" +
                "&categories=%5B%22music_offtopic%22%2C%22sponsor%22%2C%22intro%22%2C%22outro%22%5D"
            val request = Request.Builder().url(url)
                .header("User-Agent", "Unwalled/0.1 Android")
                .build()
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return emptyList()
                val arr = json.parseToJsonElement(response.body?.string().orEmpty()) as? JsonArray
                    ?: return emptyList()
                arr.mapNotNull { el ->
                    val o = el as? JsonObject ?: return@mapNotNull null
                    val seg = o["segment"] as? JsonArray ?: return@mapNotNull null
                    val start = seg.getOrNull(0)?.jsonPrimitive?.contentOrNull?.toDoubleOrNull()
                    val end = seg.getOrNull(1)?.jsonPrimitive?.contentOrNull?.toDoubleOrNull()
                    if (start == null || end == null || end <= start) null
                    else Segment(start, end, o["category"]?.jsonPrimitive?.contentOrNull ?: "")
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }
}
