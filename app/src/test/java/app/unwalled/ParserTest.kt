package app.unwalled

import app.unwalled.data.Track
import app.unwalled.net.Innertube
import app.unwalled.net.Lrclib
import app.unwalled.util.TextUtil
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ParserTest {

    @Test
    fun parseDuration() {
        assertEquals(225L, TextUtil.parseDuration("3:45"))
        assertEquals(3723L, TextUtil.parseDuration("1:02:03"))
        assertEquals(0L, TextUtil.parseDuration("live"))
        assertEquals(0L, TextUtil.parseDuration(null))
        assertEquals("3:45", TextUtil.formatDuration(225))
        assertEquals("1:02:03", TextUtil.formatDuration(3723))
    }

    @Test
    fun downloadFilenameSanitizes() {
        assertEquals(
            "A Song [dQw4w9WgXcQ].m4a",
            TextUtil.downloadFilename("A Song", "dQw4w9WgXcQ", "m4a"),
        )
        assertEquals(
            "AC DC - T.N.T [abc123XYZ_-].m4a",
            TextUtil.downloadFilename("AC/DC - T.N.T", "abc123XYZ_-", ".m4a"),
        )
        assertTrue(
            TextUtil.downloadFilename("///", "abc123XYZ_-", "webm")
                .endsWith("[abc123XYZ_-].webm")
        )
    }

    @Test
    fun cleanTitleForLyrics() {
        assertEquals(
            "Blinding Lights",
            TextUtil.cleanTitleForLyrics("Blinding Lights (Official Video)"),
        )
        assertEquals(
            "Song Name",
            TextUtil.cleanTitleForLyrics("Song Name [Official Audio] (feat. Someone)"),
        )
        val (artist, title) = TextUtil.splitArtistTitle(
            "The Weeknd - Blinding Lights (Official Video)",
            "The Weeknd",
        )
        assertEquals("The Weeknd", artist)
        assertEquals("Blinding Lights", title)
        val (a2, t2) = TextUtil.splitArtistTitle("Some Song", "Some Artist - Topic")
        assertEquals("Some Artist", a2)
        assertEquals("Some Song", t2)
    }

    @Test
    fun videoIdFromUrl() {
        assertEquals(
            "dQw4w9WgXcQ",
            Track.videoIdFromUrl("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=10s"),
        )
        assertEquals("dQw4w9WgXcQ", Track.videoIdFromUrl("https://youtu.be/dQw4w9WgXcQ"))
        assertEquals(
            "dQw4w9WgXcQ",
            Track.videoIdFromUrl("https://music.youtube.com/watch?v=dQw4w9WgXcQ"),
        )
        assertNull(Track.videoIdFromUrl("just some search words"))
    }

    @Test
    fun parseLrc() {
        val lines = Lrclib.parseLrc(
            """
            [00:01.00]first line
            [00:05.50]second line
            [01:02.345]third
            not a lyric line
            [00:05.50]duplicate timestamp
            """.trimIndent()
        )
        assertEquals(4, lines.size)
        assertEquals(1000L, lines[0].atMs)
        assertEquals("first line", lines[0].text)
        assertEquals(5500L, lines[1].atMs)
        assertEquals(62345L, lines.last().atMs)
    }

    @Test
    fun parseSearchResultsMusicRenderer() {
        val fixture = """
        {"contents":{"sectionListRenderer":{"contents":[
          {"musicShelfRenderer":{"contents":[
            {"musicResponsiveListItemRenderer":{
              "flexColumns":[
                {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Test Song"}]}}},
                {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[
                  {"text":"Song"},{"text":" • "},{"text":"Test Artist"},{"text":" • "},{"text":"3:45"}
                ]}}}
              ],
              "thumbnail":{"musicThumbnailRenderer":{"thumbnail":{"thumbnails":[
                {"url":"https://i.ytimg.com/vi/abc123XYZ_-/default.jpg","width":120},
                {"url":"https://i.ytimg.com/vi/abc123XYZ_-/hqdefault.jpg","width":480}
              ]}}},
              "playlistItemData":{"videoId":"abc123XYZ_-"}
            }}
          ]}}
        ]}}}
        """.trimIndent()
        val tracks = Innertube.parseSearchResults(Json.parseToJsonElement(fixture))
        assertEquals(1, tracks.size)
        assertEquals("abc123XYZ_-", tracks[0].videoId)
        assertEquals("Test Song", tracks[0].title)
        assertEquals("Test Artist", tracks[0].artist)
        assertEquals(225L, tracks[0].durationSec)
        assertTrue(tracks[0].artworkUrl!!.contains("hqdefault"))
    }

    @Test
    fun parseSearchResultsVideoRenderer() {
        val fixture = """
        {"contents":[{"videoRenderer":{
          "videoId":"xyz987ABC_-",
          "title":{"runs":[{"text":"A Video Song"}]},
          "ownerText":{"runs":[{"text":"Some Channel"}]},
          "lengthText":{"simpleText":"4:20"},
          "thumbnail":{"thumbnails":[{"url":"https://i.ytimg.com/vi/xyz987ABC_-/hq.jpg","width":480}]}
        }}]}
        """.trimIndent()
        val tracks = Innertube.parseSearchResults(Json.parseToJsonElement(fixture))
        assertEquals(1, tracks.size)
        assertEquals("A Video Song", tracks[0].title)
        assertEquals("Some Channel", tracks[0].artist)
        assertEquals(260L, tracks[0].durationSec)
    }

    @Test
    fun parsePlayerPrefersItag140() {
        val fixture = """
        {"playabilityStatus":{"status":"OK"},
         "streamingData":{"adaptiveFormats":[
           {"itag":251,"url":"https://example.com/opus","mimeType":"audio/webm; codecs=opus","bitrate":160000},
           {"itag":140,"url":"https://example.com/aac","mimeType":"audio/mp4; codecs=mp4a.40.2","bitrate":128000},
           {"itag":137,"url":"https://example.com/video","mimeType":"video/mp4","bitrate":4000000}
         ]}}
        """.trimIndent()
        val info = Innertube.parsePlayerResponse(
            Json.parseToJsonElement(fixture).jsonObject, "TEST",
        )
        assertEquals("https://example.com/aac", info.url)
        assertEquals("m4a", info.extension)
    }

    @Test
    fun parsePlayerSurfacesBotCheck() {
        val fixture = """
        {"playabilityStatus":{"status":"LOGIN_REQUIRED",
          "reason":"Sign in to confirm you're not a bot"}}
        """.trimIndent()
        try {
            Innertube.parsePlayerResponse(Json.parseToJsonElement(fixture).jsonObject, "TEST")
            fail("expected ResolveException")
        } catch (e: Innertube.ResolveException) {
            assertTrue(e.message!!.contains("LOGIN_REQUIRED"))
            assertTrue(e.message!!.contains("not a bot"))
        }
    }

    @Test
    fun parsePlayerNoDirectUrl() {
        val fixture = """
        {"playabilityStatus":{"status":"OK"},
         "streamingData":{"adaptiveFormats":[
           {"itag":140,"mimeType":"audio/mp4","signatureCipher":"s=abc&sp=sig&url=https://example.com"}
         ]}}
        """.trimIndent()
        try {
            Innertube.parsePlayerResponse(Json.parseToJsonElement(fixture).jsonObject, "TEST")
            fail("expected ResolveException")
        } catch (e: Innertube.ResolveException) {
            assertTrue(e.message!!.contains("signature cipher"))
        }
    }

    @Test
    fun extractVisitorData() {
        val withVd = Json.parseToJsonElement(
            """{"responseContext":{"visitorData":"CgtExampleVisitorData"}}"""
        ).jsonObject
        assertEquals("CgtExampleVisitorData", Innertube.extractVisitorData(withVd))
        val without = Json.parseToJsonElement("""{"responseContext":{}}""").jsonObject
        assertNull(Innertube.extractVisitorData(without))
        val blank = Json.parseToJsonElement(
            """{"responseContext":{"visitorData":"  "}}"""
        ).jsonObject
        assertNull(Innertube.extractVisitorData(blank))
    }

    @Test
    fun extractContinuationBothShapes() {
        // WEB_REMIX: musicShelfRenderer continuations
        val remix = Json.parseToJsonElement(
            """{"contents":{"musicShelfRenderer":{"continuations":[
              {"nextContinuationData":{"continuation":"REMIX_TOKEN"}}]}}}"""
        ).jsonObject
        assertEquals("REMIX_TOKEN", Innertube.extractContinuation(remix))
        // WEB: continuationItemRenderer continuationCommand
        val web = Json.parseToJsonElement(
            """{"contents":[{"continuationItemRenderer":{"continuationEndpoint":
              {"continuationCommand":{"token":"WEB_TOKEN"}}}}]}"""
        ).jsonObject
        assertEquals("WEB_TOKEN", Innertube.extractContinuation(web))
        val none = Json.parseToJsonElement("""{"contents":[]}""").jsonObject
        assertNull(Innertube.extractContinuation(none))
    }
}
