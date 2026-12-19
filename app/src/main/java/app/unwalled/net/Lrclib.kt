package app.unwalled.net

import app.unwalled.data.Track
import app.unwalled.util.TextUtil
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/** Synced lyrics from LRCLIB (free, no key). No match returns null — no made-up lyrics, ever. */
object Lrclib {

    data class Line(val atMs: Long, val text: String)
    data class Lyrics(val lines: List<Line>, val plain: String?, val synced: Boolean)

    private val json = Json { ignoreUnknownKeys = true }
    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private const val UA = "Unwalled/0.1 (Android; https://github.com/darshan-technophile/Unwalled-mobile)"

    /** Blocking; call from IO dispatcher. Null means genuinely no match. */
    fun fetch(track: Track): Lyrics? {
        val (artist, title) = TextUtil.splitArtistTitle(track.title, track.artist)
        val queries = buildList {
            if (artist.isNotBlank()) add(artist to title)
            add("" to TextUtil.cleanTitleForLyrics(track.title))
            if (title != track.title) add("" to track.title)
        }.distinct()

        var best: Pair<Long, JsonObject>? = null // duration distance -> record
        for ((a, t) in queries) {
            val records = search(a, t)
            for (rec in records) {
                val synced = rec["syncedLyrics"]?.jsonPrimitive?.contentOrNull
                val plain = rec["plainLyrics"]?.jsonPrimitive?.contentOrNull
                if (synced.isNullOrBlank() && plain.isNullOrBlank()) continue
                val dur = rec["duration"]?.jsonPrimitive?.longOrNull ?: 0
                val distance = when {
                    track.durationSec <= 0 || dur <= 0 -> 30L
                    else -> abs(dur - track.durationSec)
                }
                // prefer synced, then closest duration
                val score = distance + if (synced.isNullOrBlank()) 10_000 else 0
                if (best == null || score < best!!.first) best = score to rec
            }
            if (best != null && best!!.first < 15) break
        }
        val rec = best?.second ?: return null
        val syncedText = rec["syncedLyrics"]?.jsonPrimitive?.contentOrNull
        val plainText = rec["plainLyrics"]?.jsonPrimitive?.contentOrNull
        return if (!syncedText.isNullOrBlank()) {
            val lines = parseLrc(syncedText)
            if (lines.isNotEmpty()) Lyrics(lines, plainText, synced = true)
            else plainText?.let { Lyrics(emptyList(), it, synced = false) }
        } else {
            plainText?.let { Lyrics(emptyList(), it, synced = false) }
        }
    }

    private fun search(artist: String, title: String): List<JsonObject> {
        val enc = { s: String -> URLEncoder.encode(s, "UTF-8") }
        val url = buildString {
            append("https://lrclib.net/api/search?track_name=").append(enc(title))
            if (artist.isNotBlank()) append("&artist_name=").append(enc(artist))
        }
        return try {
            val request = Request.Builder().url(url).header("User-Agent", UA).build()
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return emptyList()
                val arr = json.parseToJsonElement(response.body?.string().orEmpty())
                        as? JsonArray ?: return emptyList()
                arr.mapNotNull { it as? JsonObject }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private val timeTag = Regex("""\[(\d{1,2}):(\d{2})(?:[.:](\d{1,3}))?]""")

    /** Parse LRC synced lyrics. Pure; unit tested. */
    fun parseLrc(text: String): List<Line> {
        val out = mutableListOf<Line>()
        for (raw in text.lineSequence()) {
            val tags = timeTag.findAll(raw).toList()
            if (tags.isEmpty()) continue
            val lyric = raw.replace(timeTag, "").trim()
            for (tag in tags) {
                val min = tag.groupValues[1].toLong()
                val sec = tag.groupValues[2].toLong()
                val fracRaw = tag.groupValues[3]
                val fracMs = when (fracRaw.length) {
                    0 -> 0L
                    1 -> fracRaw.toLong() * 100
                    2 -> fracRaw.toLong() * 10
                    else -> fracRaw.take(3).toLong()
                }
                out += Line(min * 60_000 + sec * 1_000 + fracMs, lyric)
            }
        }
        return out.sortedBy { it.atMs }
    }
}
