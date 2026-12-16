package ireader.lunox

import com.fleeksoft.ksoup.Ksoup
import ireader.core.source.model.MangaInfo
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LunoxTest {
    private val key = "https://lunoxscans.com/series/novels/series-one"

    @Test
    fun `title search encodes reserved characters and uses the selected sort`() {
        val url = lunoxCatalogueUrl(2, "  A&B #4  ", 1)
        assertTrue(url.contains("page=2&"))
        assertTrue(url.contains("orderBy=total_views"))
        assertTrue(url.contains("query_string=A%26B%20%234"))
        assertTrue(url.contains("adult=false"))
    }

    @Test
    fun `catalogue keeps novel links stable and matches ids by exact slug`() {
        val response = Json.parseToJsonElement(
            """
            {"meta":{"current_page":1,"last_page":2},"data":[
              {"series_type":"Comic","title":"Another series","series_slug":"another","id":9},
              {"series_type":"Novel","id":10,"title":"Series One","series_slug":"series-one",
               "status":"Completed","description":"<p>Synopsis</p>","thumbnail":"https://example.com/a.jpg"}
            ]}
            """.trimIndent()
        ).jsonObject
        val page = lunoxCatalogue(response, 1)
        assertTrue(page.hasNextPage)
        assertEquals(key, page.mangas.single().key)
        assertEquals(MangaInfo.COMPLETED, page.mangas.single().status)
        assertEquals("Synopsis", page.mangas.single().description)
        assertEquals(10, lunoxSeriesId(response, "series-one"))
        assertNull(lunoxSeriesId(response, "series"))
    }

    @Test
    fun `details use the Book metadata and preserve the catalogue cover`() {
        val doc = Ksoup.parse(
            """
            <script type="application/ld+json">{"@type":"BreadcrumbList"}</script>
            <script type="application/ld+json">
            {"@type":"Book","name":"Series One","author":{"name":"Author"},"genre":["Fantasy"]}
            </script>
            <span>Ongoing</span>
            """.trimIndent()
        )
        val book = lunoxDetails(doc, MangaInfo(key = key, title = "Previous", cover = "cover"))
        assertEquals("Series One", book.title)
        assertEquals("Author", book.author)
        assertEquals("cover", book.cover)
        assertEquals(listOf("Fantasy"), book.genres)
        assertEquals(MangaInfo.ONGOING, book.status)
    }

    @Test
    fun `a paid page does not hide later free chapters`() = runBlocking {
        val pages = listOf(
            """{"meta":{"current_page":1,"last_page":2},"data":[
              {"chapter_name":"Chapter 1","chapter_slug":"chapter-1","price":50}
            ]}""",
            """{"meta":{"current_page":2,"last_page":2},"data":[
              {"chapter_name":"Chapter 2","chapter_slug":"chapter-2","price":0,"created_at":"2026-01-01T00:00:00Z"},
              {"chapter_name":"Chapter 3","chapter_slug":"chapter-3","price":0,"public":false},
              {"chapter_name":"Chapter 4","chapter_slug":"chapter-4"}
            ]}"""
        )
        val chapters = lunoxChapters(key) { page -> Json.parseToJsonElement(pages[page - 1]).jsonObject }
        assertEquals("$key/chapter-2", chapters.single().key)
        assertEquals(2f, chapters.single().number, 0f)
        assertTrue(chapters.single().dateUpload > 0L)
    }

    @Test
    fun `only reader paragraphs are returned with no comments or purchase text`() {
        val doc = Ksoup.parse(
            """<div data-reader-text="true"><p>First <em>line</em></p><p></p><p>Second</p></div>
               <div><p>User comment</p></div>"""
        )
        assertEquals(listOf("First line", "Second"), lunoxContent(doc))
        assertFalse(lunoxContent(Ksoup.parse("<p>Purchase this chapter</p>")).isNotEmpty())
    }
}
