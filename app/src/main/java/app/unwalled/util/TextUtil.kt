package app.unwalled.util

/** Pure text helpers — unit tested, no Android dependencies. */
object TextUtil {

    /** "3:45" / "1:02:03" -> seconds. Returns 0 when unparseable. */
    fun parseDuration(text: String?): Long {
        if (text.isNullOrBlank()) return 0
        val parts = text.trim().split(":")
        if (parts.size !in 2..3) return 0
        return try {
            parts.fold(0L) { acc, p -> acc * 60 + p.trim().toLong() }
        } catch (_: NumberFormatException) {
            0
        }
    }

    fun formatDuration(totalSec: Long): String {
        if (totalSec <= 0) return "--:--"
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        val s = totalSec % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }

    fun formatBytes(bytes: Long): String = when {
        bytes <= 0 -> "0 b"
        bytes < 1024 -> "$bytes b"
        bytes < 1024 * 1024 -> "%.0f kb".format(bytes / 1024.0)
        else -> "%.1f mb".format(bytes / (1024.0 * 1024.0))
    }

    /**
     * Filesystem-safe filename stem. Keeps it human-readable like the Linux
     * app: `Title [videoid].m4a`. Strips path separators and control chars.
     */
    fun downloadFilename(title: String, videoId: String, extension: String): String {
        val clean = title
            .replace(Regex("""[/\\:*?"<>|\u0000-\u001F]"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .trim('.')
            .take(120)
            .ifBlank { "track" }
        val ext = extension.trim().trimStart('.').lowercase().ifBlank { "m4a" }
        return "$clean [$videoId].$ext"
    }

    private val clutter = listOf(
        Regex("""(?i)\(\s*official\s*(music\s*)?(video|audio|lyric video|visualizer)\s*\)"""),
        Regex("""(?i)\[\s*official\s*(music\s*)?(video|audio|lyric video|visualizer)\s*]"""),
        Regex("""(?i)\(\s*(lyrics?|audio|hd|4k|remaster(ed)?( \d{4})?)\s*\)"""),
        Regex("""(?i)\[\s*(lyrics?|audio|hd|4k)\s*]"""),
        Regex("""(?i)\s*[-–|]\s*(official video|official audio|lyrics?)\s*$"""),
    )

    /** Strip official-video clutter so LRCLIB can match the real song title. */
    fun cleanTitleForLyrics(rawTitle: String): String {
        var t = rawTitle
        for (re in clutter) t = t.replace(re, " ")
        // drop featuring credits in brackets, keep the song name
        t = t.replace(Regex("""(?i)\(\s*(feat\.?|ft\.?|featuring)\b[^)]*\)"""), " ")
        t = t.replace(Regex("""\s+"""), " ").trim().trim('-', '–', '|').trim()
        return t.ifBlank { rawTitle.trim() }
    }

    /** "Artist - Song" -> ("Artist", "Song"); channel "X - Topic" -> "X". */
    fun splitArtistTitle(title: String, channel: String): Pair<String, String> {
        val cleanChannel = channel.removeSuffix(" - Topic").trim()
        val cleaned = cleanTitleForLyrics(title)
        val idx = cleaned.indexOf(" - ")
        return if (idx > 0 && cleanChannel.isBlank()) {
            cleaned.substring(0, idx).trim() to cleaned.substring(idx + 3).trim()
        } else if (idx > 0 && cleaned.substring(0, idx).trim().equals(cleanChannel, ignoreCase = true)) {
            cleanChannel to cleaned.substring(idx + 3).trim()
        } else {
            cleanChannel to cleaned
        }
    }
}
