package ireader.rewayatclub

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RewayatClubTest {
    @Test
    fun `absolute API posters and nested weekly cards keep their actual host`() {
        val result = parseRewayatNovels(
            Json.parseToJsonElement(
                """
                {"next":"http://api.rewayat.club/api/novels/?page=2","results":[
                  {"arabic":"عنوان","slug":"one","poster_url":"https://media.rewayat.club/a%20b.jpg"},
                  {"novel":{"arabic":"ثان","slug":"two","poster":"/media/two.jpg"}},
                  {"novel":{"arabic":"ثان","slug":"two","poster":"/media/two.jpg"}}
                ]}
                """.trimIndent()
            ).jsonObject
        )
        assertEquals(
            listOf("https://media.rewayat.club/a%20b.jpg", "https://api.rewayat.club/media/two.jpg"),
            result.mangas.map { it.cover }
        )
        assertEquals("https://rewayat.club/novel/two", result.mangas.last().key)
        assertTrue(result.hasNextPage)
    }

    @Test
    fun `reader parses nested chapter fragments and removes empty break rows`() {
        val content = Json.parseToJsonElement(
            """[["<p>One &amp; two","<p><br/>"],["<p><em>Three</em>"],"<p>Four"]"""
        ).jsonArray
        assertEquals(listOf("One & two", "Three", "Four"), rewayatParagraphs(content))
    }

    @Test
    fun `plain chapter parts stay separate`() {
        val content = Json.parseToJsonElement("""[["One","Two"],["Three"]]""").jsonArray
        assertEquals(listOf("One", "Two", "Three"), rewayatParagraphs(content))
    }
}
