package app.unwalled.data

import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract
import java.security.MessageDigest

/**
 * Import a folder of local audio/video files as a playlist via the
 * Storage Access Framework. Plain .mp4/.m4a/.mp3 (etc.) with little or
 * no metadata still play: title falls back to the filename, artist to
 * "artist - title" filename splitting. Read permission is persisted so
 * the playlist keeps working after restart.
 */
object LocalFolder {

    private val EXTENSIONS = setOf(
        "mp3", "m4a", "mp4", "webm", "ogg", "opus", "flac", "wav", "aac", "mkv",
    )
    private const val MAX_TRACKS = 500

    data class Result(val folderName: String, val tracks: List<Track>)

    fun scan(context: Context, treeUri: Uri): Result {
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        }
        val rootId = DocumentsContract.getTreeDocumentId(treeUri)
        val folderName = queryName(context, treeUri, rootId) ?: "local folder"
        val files = mutableListOf<Pair<String, Uri>>() // name to uri
        walk(context, treeUri, rootId, files, depth = 0)
        val tracks = files
            .sortedBy { it.first.lowercase() }
            .take(MAX_TRACKS)
            .map { (name, uri) -> trackFor(context, name, uri) }
        return Result(folderName, tracks)
    }

    private fun queryName(context: Context, treeUri: Uri, docId: String): String? {
        val uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
        return context.contentResolver.query(
            uri,
            arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null, null, null,
        )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }

    private fun walk(
        context: Context,
        treeUri: Uri,
        parentId: String,
        out: MutableList<Pair<String, Uri>>,
        depth: Int,
    ) {
        if (depth > 6 || out.size >= MAX_TRACKS) return
        val childrenUri =
            DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentId)
        context.contentResolver.query(
            childrenUri,
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
            ),
            null, null, null,
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val docId = cursor.getString(0) ?: continue
                val name = cursor.getString(1) ?: continue
                val mime = cursor.getString(2) ?: ""
                when {
                    mime == DocumentsContract.Document.MIME_TYPE_DIR ->
                        walk(context, treeUri, docId, out, depth + 1)
                    name.substringAfterLast('.', "").lowercase() in EXTENSIONS ||
                        mime.startsWith("audio/") || mime == "video/mp4" ->
                        out += name to DocumentsContract
                            .buildDocumentUriUsingTree(treeUri, docId)
                }
                if (out.size >= MAX_TRACKS) return
            }
        }
    }

    private fun trackFor(context: Context, filename: String, uri: Uri): Track {
        var title: String? = null
        var artist = ""
        var durationSec = 0L
        runCatching {
            val retriever = MediaMetadataRetriever()
            retriever.setDataSource(context, uri)
            title = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_TITLE,
            )?.takeIf { it.isNotBlank() }
            artist = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_ARTIST,
            )?.takeIf { it.isNotBlank() } ?: ""
            durationSec = (retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_DURATION,
            )?.toLongOrNull() ?: 0L) / 1000
            retriever.release()
        }
        var name = title ?: filename.substringBeforeLast('.')
        if (artist.isBlank() && name.contains(" - ")) {
            artist = name.substringBefore(" - ").trim()
            name = name.substringAfter(" - ").trim()
        }
        val hash = MessageDigest.getInstance("SHA-1")
            .digest(uri.toString().toByteArray())
            .joinToString("") { "%02x".format(it) }
            .take(12)
        return Track(
            videoId = "local-$hash",
            title = name,
            artist = artist,
            durationSec = durationSec,
            localUri = uri.toString(),
        )
    }
}
