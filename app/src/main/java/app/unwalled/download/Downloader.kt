package app.unwalled.download

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import app.unwalled.data.DownloadRecord
import app.unwalled.data.LibraryStore
import app.unwalled.data.Track
import app.unwalled.net.Innertube
import app.unwalled.util.TextUtil
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Downloads are real files: audio is fetched to app-private staging, then
 * published into Music/Unwalled via MediaStore so it survives uninstall and
 * plays in any other player. No storage permission needed on Android 10+
 * for writing our own media; minSdk is 26, so pre-29 falls back to the
 * app-specific external Music dir (still a real, visible file).
 */
class Downloader(
    private val context: Context,
    private val library: LibraryStore,
) {
    data class Progress(val videoId: String, val fraction: Float, val label: String)

    private val _progress = MutableStateFlow<Map<String, Progress>>(emptyMap())
    val progress: StateFlow<Map<String, Progress>> = _progress.asStateFlow()

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    private fun setProgress(p: Progress?) {
        _progress.value = if (p == null) _progress.value
        else _progress.value + (p.videoId to p)
    }

    private fun clearProgress(videoId: String) {
        _progress.value = _progress.value - videoId
    }

    /** Blocking work on IO. Throws with the real error message on failure. */
    suspend fun download(track: Track): DownloadRecord = withContext(Dispatchers.IO) {
        library.state.value.downloadFor(track.videoId)?.let { return@withContext it }
        setProgress(Progress(track.videoId, 0f, "resolving"))
        try {
            val stream = Innertube.resolveStream(track.videoId)
            val filename = TextUtil.downloadFilename(track.title, track.videoId, stream.extension)
            val stagingDir = File(context.filesDir, "downloads-staging").apply { mkdirs() }
            val staging = File(stagingDir, filename)
            try {
                fetchToFile(stream.url, staging) { fraction ->
                    setProgress(Progress(track.videoId, fraction, "downloading"))
                }
                setProgress(Progress(track.videoId, 1f, "publishing"))
                val uri = publishToMusic(staging, filename, stream.mimeType, track)
                val record = DownloadRecord(
                    track = track,
                    contentUri = uri.toString(),
                    filename = filename,
                    sizeBytes = staging.length(),
                    downloadedAtMs = System.currentTimeMillis(),
                )
                library.recordDownload(record)
                record
            } finally {
                staging.delete()
            }
        } finally {
            clearProgress(track.videoId)
        }
    }

    private fun fetchToFile(url: String, dest: File, onFraction: (Float) -> Unit) {
        val request = Request.Builder()
            .url(url)
            .header(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36",
            )
            .build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("download http ${response.code} for ${dest.name}")
            }
            val body = response.body ?: throw IOException("download: empty response body")
            val total = body.contentLength()
            body.byteStream().use { input ->
                dest.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        done += read
                        if (total > 0) onFraction((done.toFloat() / total).coerceIn(0f, 1f))
                    }
                }
            }
            if (dest.length() == 0L) throw IOException("download produced an empty file")
        }
    }

    private fun publishToMusic(
        staging: File,
        filename: String,
        mimeType: String,
        track: Track,
    ): Uri {
        if (Build.VERSION.SDK_INT < 29) {
            // Android 8/9: app-specific external Music dir, no permission needed.
            val dir = File(
                context.getExternalFilesDir(android.os.Environment.DIRECTORY_MUSIC),
                "Unwalled",
            ).apply { mkdirs() }
            val dest = File(dir, filename)
            staging.copyTo(dest, overwrite = true)
            return Uri.fromFile(dest)
        }
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, filename)
            put(MediaStore.Audio.Media.MIME_TYPE, mimeType.ifBlank { "audio/mp4" })
            put(MediaStore.Audio.Media.RELATIVE_PATH, "Music/Unwalled")
            put(MediaStore.Audio.Media.TITLE, track.title)
            if (track.artist.isNotBlank()) put(MediaStore.Audio.Media.ARTIST, track.artist)
            if (track.durationSec > 0) put(MediaStore.Audio.Media.DURATION, track.durationSec * 1000)
            put(MediaStore.Audio.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("mediastore insert failed for $filename")
        try {
            resolver.openOutputStream(uri)?.use { out ->
                staging.inputStream().use { it.copyTo(out) }
            } ?: throw IOException("mediastore: could not open output for $filename")
            val done = ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }
            resolver.update(uri, done, null, null)
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
        return uri
    }

    /**
     * Adopt files already sitting in Music/Unwalled (e.g. after reinstall,
     * copied over from desktop, or plain .mp3s dropped in by hand) into
     * the downloads index. Our own downloads carry the video id in the
     * filename (`Title [videoid].m4a`); files without one get a stable
     * synthetic `local-<mediastore id>` id and play straight from disk.
     * Android 10+ only;
     * querying our own published media needs no permission on most
     * devices, and any failure is silent (index just stays as-is).
     */
    suspend fun adoptExisting() = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < 29) return@withContext
        try {
            val known = library.state.value.downloads.map { it.track.videoId }.toSet()
            val knownUris = library.state.value.downloads.map { it.contentUri }.toSet()
            val projection = arrayOf(
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.DISPLAY_NAME,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.DURATION,
                MediaStore.Audio.Media.SIZE,
            )
            // Audio collection misses plain .mp4s (video collection),
            // and the folder's case on disk may differ — scan both,
            // case-insensitively.
            for (collection in listOf(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            )) context.contentResolver.query(
                collection,
                projection,
                "LOWER(${MediaStore.Audio.Media.RELATIVE_PATH}) LIKE ?",
                arrayOf("music/unwalled%"),
                null,
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
                val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val durCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
                val idPattern = Regex("""\[([A-Za-z0-9_-]{6,20})]\.[^.]+$""")
                while (cursor.moveToNext()) {
                    val filename = cursor.getString(nameCol) ?: continue
                    val mediaId = cursor.getLong(idCol)
                    val videoId = idPattern.find(filename)?.groupValues?.get(1)
                        ?: "local-$mediaId"
                    if (videoId in known) continue
                    val uri = Uri.withAppendedPath(collection, mediaId.toString())
                    if (uri.toString() in knownUris) continue
                    var title = cursor.getString(titleCol)?.takeIf { it.isNotBlank() }
                        ?: filename.substringBefore(" [").substringBeforeLast('.')
                    title = title.replace(Regex("""\s*\[[A-Za-z0-9_-]{6,20}]$"""), "").trim()
                    var artist = cursor.getString(artistCol)
                        ?.takeIf { it.isNotBlank() && it != "<unknown>" } ?: ""
                    if (artist.isBlank() && title.contains(" - ")) {
                        artist = title.substringBefore(" - ").trim()
                        title = title.substringAfter(" - ").trim()
                    }
                    library.recordDownload(
                        DownloadRecord(
                            track = Track(
                                videoId = videoId,
                                title = title,
                                artist = artist,
                                durationSec = (cursor.getLong(durCol) / 1000).coerceAtLeast(0),
                            ),
                            contentUri = uri.toString(),
                            filename = filename,
                            sizeBytes = cursor.getLong(sizeCol),
                            downloadedAtMs = System.currentTimeMillis(),
                        )
                    )
                }
            }
        } catch (_: Exception) {
            // Adoption is best-effort; never block the downloads screen.
        }
    }

    /** Delete the real file and forget the record. */
    suspend fun delete(record: DownloadRecord) = withContext(Dispatchers.IO) {
        val uri = Uri.parse(record.contentUri)
        try {
            if (uri.scheme == "file") {
                uri.path?.let { File(it).delete() }
            } else {
                context.contentResolver.delete(uri, null, null)
            }
        } catch (_: Exception) {
            // File may already be gone (user deleted it in a file manager).
            // The record is still removed; playback will re-resolve online.
        }
        library.removeDownload(record.track.videoId)
    }
}
