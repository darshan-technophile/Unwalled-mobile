package app.unwalled

import app.unwalled.data.Track
import app.unwalled.net.PlaylistImport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ImportTest {

    // ---------------------------------------------------------- link ids

    @Test
    fun spotifyLinkVariants() {
        val id = "37i9dQZF1DXcBWIGoYBM5M"
        for (url in listOf(
            "https://open.spotify.com/playlist/$id",
            "https://open.spotify.com/playlist/$id?si=abc123",
            "https://open.spotify.com/intl-de/playlist/$id",
            "https://open.spotify.com/embed/playlist/$id",
            "spotify:playlist:$id",
        )) {
            val link = PlaylistImport.parseLink(url)
            assertTrue(url, link is PlaylistImport.Link.Spotify)
            link as PlaylistImport.Link.Spotify
            assertEquals("playlist", link.kind)
            assertEquals(id, link.id)
        }
        val album = PlaylistImport.parseLink("https://open.spotify.com/album/4aawyAB9vmqN3uQ7FjRGTy")
        assertTrue(album is PlaylistImport.Link.Spotify)
        assertEquals("album", (album as PlaylistImport.Link.Spotify).kind)
    }

    @Test
    fun appleAndYouTubeLinks() {
        val apple = PlaylistImport.parseLink(
            "https://music.apple.com/us/playlist/todays-hits/pl.f4d106fed2bd41149aaacabb233eb5eb"
        )
        assertTrue(apple is PlaylistImport.Link.Apple)
        val appleIn = PlaylistImport.parseLink(
            "https://music.apple.com/in/album/some-album/1234567890?i=123"
        )
        assertTrue(appleIn is PlaylistImport.Link.Apple)
        assertEquals(
            "https://music.apple.com/in/album/some-album/1234567890",
            (appleIn as PlaylistImport.Link.Apple).url,
        )

        val yt = PlaylistImport.parseLink(
            "https://www.youtube.com/playlist?list=PLFgquLnL59alCl_2TQvOiD5Vgm1hCaGSI"
        )
        assertTrue(yt is PlaylistImport.Link.YouTube)
        assertEquals(
            "PLFgquLnL59alCl_2TQvOiD5Vgm1hCaGSI",
            (yt as PlaylistImport.Link.YouTube).playlistId,
        )
        val ytm = PlaylistImport.parseLink(
            "https://music.youtube.com/watch?v=dQw4w9WgXcQ&list=OLAK5uy_abcdefghij"
        )
        assertTrue(ytm is PlaylistImport.Link.YouTube)

        assertNull(PlaylistImport.parseLink("https://example.com/playlist/123"))
        assertNull(PlaylistImport.parseLink("not a link at all"))
        assertNull(PlaylistImport.parseLink("https://open.spotify.com/track/abc"))
    }

    // ------------------------------------------------------- spotify embed

    @Test
    fun spotifyEmbedFixture() {
        // Shape captured from the live embed page 2026-12-19.
        val html = """
            <html><script id="__NEXT_DATA__" type="application/json">
            {"props":{"pageProps":{"state":{"data":{"entity":{
              "type":"playlist","name":"Today's Top Hits","title":"Today's Top Hits",
              "trackList":[
                {"uri":"spotify:track:aaa","title":"Stop The Wedding!","subtitle":"Ashe","duration":198840,"entityType":"track"},
                {"uri":"spotify:track:bbb","title":"Housewife","subtitle":"Tate McRae","duration":208810,"entityType":"track"},
                {"uri":"spotify:track:ccc","title":"","subtitle":"Nobody","duration":1000}
              ]}}}}}}
            </script></html>
        """.trimIndent()
        val imported = PlaylistImport.parseSpotifyEmbed(html)!!
        assertEquals("Today's Top Hits", imported.name)
        assertEquals(2, imported.entries.size)
        assertEquals("Stop The Wedding!", imported.entries[0].title)
        assertEquals("Ashe", imported.entries[0].artist)
        assertEquals(198L, imported.entries[0].durationSec)
        assertNull(PlaylistImport.parseSpotifyEmbed("<html>nothing here</html>"))
    }

    // ---------------------------------------------------------- apple page

    @Test
    fun applePageFixture() {
        // Shapes captured from the live page 2026-12-19: JSON-LD has the
        // name + track names/durations but no artists; the
        // serialized-server-data items carry title + artistName + ms.
        val html = """
            <html>
            <script type="application/ld+json">
            {"@type":"MusicPlaylist","name":"Today's Hits","numTracks":2,
             "track":[
               {"@type":"MusicRecording","name":"Housewife","duration":"PT3M28S"},
               {"@type":"MusicRecording","name":"Nicole Kidman","duration":"PT3M1S"}]}
            </script>
            <script id="serialized-server-data" type="application/json">
            {"data":[{"data":{"sections":[{"items":[
              {"id":"track-lockup - pl.x - 1","title":"Housewife","duration":208810,"artistName":"Tate McRae"},
              {"id":"track-lockup - pl.x - 2","title":"Nicole Kidman","duration":181000,"artistName":"ADÉLA"}
            ]}]}}]}
            </script></html>
        """.trimIndent()
        val imported = PlaylistImport.parseApplePage(html)!!
        assertEquals("Today's Hits", imported.name)
        assertEquals(2, imported.entries.size)
        assertEquals("Housewife", imported.entries[0].title)
        assertEquals("Tate McRae", imported.entries[0].artist)
        assertEquals(208L, imported.entries[0].durationSec)
        assertEquals("ADÉLA", imported.entries[1].artist)
    }

    @Test
    fun appleLdJsonFallbackAndIsoDuration() {
        val html = """
            <script type="application/ld+json">
            {"@type":"MusicPlaylist","name":"Chill","track":[
              {"@type":"MusicRecording","name":"Song One","duration":"PT1H2M3S"}]}
            </script>
        """.trimIndent()
        val imported = PlaylistImport.parseApplePage(html)!!
        assertEquals("Chill", imported.name)
        assertEquals(3723L, imported.entries[0].durationSec)
        assertEquals(208L, PlaylistImport.parseIsoDuration("PT3M28S"))
        assertEquals(0L, PlaylistImport.parseIsoDuration("nope"))
        assertNull(PlaylistImport.parseApplePage("<html></html>"))
    }

    // ---------------------------------------------------------------- files

    @Test
    fun exportifyCsv() {
        val csv = """
            Track URI,Track Name,Artist URI(s),Artist Name(s),Album URI,Album Name,Duration (ms),Popularity
            spotify:track:aaa,"Song, With Comma",spotify:artist:x,"Artist One, Artist Two",spotify:album:y,Album,213000,80
            spotify:track:bbb,Second Song,spotify:artist:z,Solo Artist,spotify:album:y,Album,180500,70
        """.trimIndent()
        val imported = PlaylistImport.parseFile(csv, "my_playlist.csv")
        assertEquals("my playlist", imported.name)
        assertEquals(2, imported.entries.size)
        assertEquals("Song, With Comma", imported.entries[0].title)
        assertEquals("Artist One, Artist Two", imported.entries[0].artist)
        assertEquals(213L, imported.entries[0].durationSec)
    }

    @Test
    fun spotifyExportJson() {
        val json = """
            {"playlists":[{"name":"Road Trip","lastModifiedDate":"2026-01-01","items":[
              {"track":{"trackName":"Alpha","artistName":"Band A","albumName":"One"},"episode":null},
              {"track":{"trackName":"Beta","artistName":"Band B","albumName":"Two"}},
              {"track":null}
            ]}]}
        """.trimIndent()
        val imported = PlaylistImport.parseFile(json, "Playlist1.json")
        assertEquals("Road Trip", imported.name)
        assertEquals(2, imported.entries.size)
        assertEquals("Band B", imported.entries[1].artist)
    }

    @Test
    fun genericJsonAndCsv() {
        val json = """[{"title":"One","artist":"A"},{"name":"Two","artists":["B","C"],"durationMs":200000},{"track":"Three"}]"""
        val fromJson = PlaylistImport.parseFile(json, "songs.json")
        assertEquals(3, fromJson.entries.size)
        assertEquals("B, C", fromJson.entries[1].artist)
        assertEquals(200L, fromJson.entries[1].durationSec)

        val csv = "title,artist,duration\nOne,A,3:30\nTwo,B,200\n"
        val fromCsv = PlaylistImport.parseFile(csv, "songs.csv")
        assertEquals(2, fromCsv.entries.size)
        assertEquals(210L, fromCsv.entries[0].durationSec)
        assertEquals(200L, fromCsv.entries[1].durationSec)

        val twoCol = "One,A\nTwo,B\nThree,C\n"
        val fromTwoCol = PlaylistImport.parseFile(twoCol, "list.csv")
        assertEquals(3, fromTwoCol.entries.size)
        assertEquals("A", fromTwoCol.entries[0].artist)
    }

    @Test
    fun m3uAndPlainLines() {
        val m3u = """
            #EXTM3U
            #EXTINF:213,Artist One - Song One
            /music/song-one.mp3
            #EXTINF:180,Artist Two - Song Two
            https://example.com/song-two.mp3
        """.trimIndent()
        val fromM3u = PlaylistImport.parseFile(m3u, "mix.m3u")
        assertEquals(2, fromM3u.entries.size)
        assertEquals("Song One", fromM3u.entries[0].title)
        assertEquals(213L, fromM3u.entries[0].durationSec)

        val lines = "Artist One - Song One\nArtist Two – Song Two\nJust A Title\n"
        val fromLines = PlaylistImport.parseFile(lines, "notes.txt")
        assertEquals(3, fromLines.entries.size)
        assertEquals("Artist Two", fromLines.entries[1].artist)
        assertEquals("Just A Title", fromLines.entries[2].title)
    }

    @Test
    fun emptyAndGarbageFilesFail() {
        try {
            PlaylistImport.parseFile("   ", "empty.csv")
            fail("expected ImportException")
        } catch (_: PlaylistImport.ImportException) {
        }
        try {
            PlaylistImport.parseFile("{not json", "bad.json")
            fail("expected ImportException")
        } catch (_: PlaylistImport.ImportException) {
        }
    }

    @Test
    fun capAt200() {
        val lines = (1..250).joinToString("\n") { "Artist $it - Song $it" }
        val imported = PlaylistImport.parseFile(lines, "big.txt")
        assertEquals(200, imported.entries.size)
        assertTrue(imported.truncated)
    }

    // ------------------------------------------------------------- matching

    @Test
    fun pickBestPrefersDurationMatch() {
        val entry = PlaylistImport.Entry("Song", "Artist", 200)
        val results = listOf(
            Track("aaaaaaaaaaa", "Song (live)", "Artist", 320),
            Track("bbbbbbbbbbb", "Song", "Artist", 205),
            Track("ccccccccccc", "Song", "Artist", 198),
        )
        assertEquals("bbbbbbbbbbb", PlaylistImport.pickBest(entry, results)!!.videoId)
        val noDuration = PlaylistImport.Entry("Song", "Artist", 0)
        assertEquals("aaaaaaaaaaa", PlaylistImport.pickBest(noDuration, results)!!.videoId)
        assertNull(PlaylistImport.pickBest(entry, emptyList()))
    }

    @Test
    fun matchReportsUnmatchedAndDedupes() {
        val entries = listOf(
            PlaylistImport.Entry("One", "A"),
            PlaylistImport.Entry("Ghost", "Nobody"),
            PlaylistImport.Entry("One Again", "A"),
        )
        val result = PlaylistImport.match(entries, search = { q ->
            when {
                q.contains("Ghost") -> emptyList()
                else -> listOf(Track("aaaaaaaaaaa", "One", "A", 200))
            }
        })
        assertEquals(1, result.matched.size)
        assertEquals(1, result.unmatched.size)
        assertEquals("Ghost", result.unmatched[0].title)
    }

    @Test
    fun matchCancellationKeepsPartial() {
        val entries = (1..5).map { PlaylistImport.Entry("Song $it", "A") }
        var calls = 0
        val result = PlaylistImport.match(
            entries,
            search = { q ->
                calls++
                listOf(Track("videoId000$calls", q, "A", 100))
            },
            isCancelled = { calls >= 2 },
        )
        assertTrue(result.cancelled)
        assertEquals(2, result.matched.size)
        assertEquals(3, result.unmatched.size)
    }
}
