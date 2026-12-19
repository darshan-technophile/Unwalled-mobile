package app.unwalled.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/** One playable item. [videoId] is the YouTube id; downloads keep it in the filename. */
data class Track(
    val videoId: String,
    val title: String,
    val artist: String = "",
    val durationSec: Long = 0,
    val artworkUrl: String? = null,
    /** Local file (folder import / dropped mp3); plays from disk. */
    val localUri: String? = null,
) {
    val watchUrl: String get() = "https://www.youtube.com/watch?v=$videoId"

    fun toJson(): JsonObject = buildJsonObject {
        put("videoId", videoId)
        put("title", title)
        put("artist", artist)
        put("durationSec", durationSec)
        artworkUrl?.let { put("artworkUrl", it) }
        localUri?.let { put("localUri", it) }
    }

    companion object {
        fun fromJson(o: JsonObject): Track? {
            val id = o["videoId"]?.jsonPrimitive?.contentOrNull ?: return null
            if (!isValidVideoId(id)) return null
            return Track(
                videoId = id,
                title = o["title"]?.jsonPrimitive?.contentOrNull ?: id,
                artist = o["artist"]?.jsonPrimitive?.contentOrNull ?: "",
                durationSec = o["durationSec"]?.jsonPrimitive?.longOrNull ?: 0,
                artworkUrl = o["artworkUrl"]?.jsonPrimitive?.contentOrNull,
                localUri = o["localUri"]?.jsonPrimitive?.contentOrNull,
            )
        }

        fun isValidVideoId(id: String): Boolean =
            id.length in 6..20 && id.all { it.isLetterOrDigit() || it == '-' || it == '_' }

        /** Pull a video id out of a pasted youtube link, or null. */
        fun videoIdFromUrl(text: String): String? {
            val t = text.trim()
            val patterns = listOf(
                Regex("""(?:youtube\.com|music\.youtube\.com)/(?:watch\?[^#]*v=|shorts/|live/|embed/)([A-Za-z0-9_-]{6,20})"""),
                Regex("""youtu\.be/([A-Za-z0-9_-]{6,20})"""),
            )
            for (p in patterns) p.find(t)?.let { return it.groupValues[1] }
            return if (isValidVideoId(t) && !t.contains(' ')) t else null
        }
    }
}

data class Playlist(
    val id: String,
    val name: String,
    val tracks: List<Track> = emptyList(),
) {
    fun toJson(): JsonObject = buildJsonObject {
        put("id", id)
        put("name", name)
        put("tracks", buildJsonArray { tracks.forEach { add(it.toJson()) } })
    }

    companion object {
        fun fromJson(o: JsonObject): Playlist? {
            val id = o["id"]?.jsonPrimitive?.contentOrNull ?: return null
            val name = o["name"]?.jsonPrimitive?.contentOrNull ?: return null
            val tracks = (o["tracks"] as? JsonArray)?.mapNotNull {
                (it as? JsonObject)?.let(Track::fromJson)
            } ?: emptyList()
            return Playlist(id, name, tracks)
        }
    }
}

/** A downloaded real file, published in Music/Unwalled via MediaStore. */
data class DownloadRecord(
    val track: Track,
    val contentUri: String,
    val filename: String,
    val sizeBytes: Long,
    val downloadedAtMs: Long,
) {
    fun toJson(): JsonObject = buildJsonObject {
        put("track", track.toJson())
        put("contentUri", contentUri)
        put("filename", filename)
        put("sizeBytes", sizeBytes)
        put("downloadedAtMs", downloadedAtMs)
    }

    companion object {
        fun fromJson(o: JsonObject): DownloadRecord? {
            val track = (o["track"] as? JsonObject)?.let(Track::fromJson) ?: return null
            val uri = o["contentUri"]?.jsonPrimitive?.contentOrNull ?: return null
            return DownloadRecord(
                track = track,
                contentUri = uri,
                filename = o["filename"]?.jsonPrimitive?.contentOrNull ?: "",
                sizeBytes = o["sizeBytes"]?.jsonPrimitive?.longOrNull ?: 0,
                downloadedAtMs = o["downloadedAtMs"]?.jsonPrimitive?.longOrNull ?: 0,
            )
        }
    }
}

internal fun JsonPrimitive?.asLongOr(default: Long): Long = this?.longOrNull ?: default
