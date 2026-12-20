package app.unwalled

import app.unwalled.data.SearchHistoryLogic
import app.unwalled.net.Innertube
import org.junit.Assert.assertEquals
import org.junit.Test

class SearchHistoryTest {

    @Test
    fun addPrependsDedupesAndCaps() {
        var history = emptyList<String>()
        history = SearchHistoryLogic.add(history, "arijit singh")
        history = SearchHistoryLogic.add(history, "anirudh")
        history = SearchHistoryLogic.add(history, "Arijit Singh")
        assertEquals(listOf("Arijit Singh", "anirudh"), history)

        repeat(30) { history = SearchHistoryLogic.add(history, "query $it") }
        assertEquals(SearchHistoryLogic.MAX, history.size)
        assertEquals("query 29", history.first())

        assertEquals(history, SearchHistoryLogic.add(history, "   "))
    }

    @Test
    fun filterMatchesSubstringCaseInsensitive() {
        val history = listOf("Arijit Singh songs", "anirudh hits", "lofi beats")
        assertEquals(history, SearchHistoryLogic.filter(history, ""))
        assertEquals(listOf("Arijit Singh songs"), SearchHistoryLogic.filter(history, "singh"))
        assertEquals(emptyList<String>(), SearchHistoryLogic.filter(history, "zzz"))
    }

    @Test
    fun parseSuggestions() {
        val body = """["arijit si",["arijit singh songs","arijit singh","arijit singh"],[],{}]"""
        assertEquals(
            listOf("arijit singh songs", "arijit singh"),
            Innertube.parseSuggestions(body),
        )
        assertEquals(emptyList<String>(), Innertube.parseSuggestions("not json"))
        assertEquals(emptyList<String>(), Innertube.parseSuggestions("""["q"]"""))
    }
}
