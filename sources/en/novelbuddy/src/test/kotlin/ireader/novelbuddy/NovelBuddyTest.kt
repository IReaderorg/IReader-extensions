package ireader.novelbuddy

import io.ktor.client.engine.mock.respond
import ireader.core.source.model.*
import ireader.test.withSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NovelBuddyTest {
    private val path = "/titles/Ab1234-test-book"
    private val book = """{"url":"$path","name":"Book &amp; Co","cover":"//rs.novelbuddy.me/cover.png","status":"completed"}"""

    private fun page(values: String) =
        """<script id="__NEXT_DATA__" type="application/json">{"props":{"pageProps":{$values}}}</script>"""

    @Test
    fun browseAndFilteredSearchReadTheCorrectResultAndPaginationFields() = withSource(
        { deps -> object : NovelBuddy(deps) {} },
        { request ->
            val url = request.url
            assertEquals("novelbuddy.me", url.host)
            assertEquals("2", url.parameters["page"])
            when (url.encodedPath) {
                "/popular", "/latest" -> respond(page(""""items":[$book],"pagination":{"has_next":true}"""))
                "/search" -> {
                    assertEquals("A & B", url.parameters["q"])
                    assertEquals("alphabetical", url.parameters["sort"])
                    assertEquals("completed", url.parameters["status"])
                    respond(page(""""ssrItems":[$book],"ssrPagination":{"has_next":false}"""))
                }
                else -> error("Unexpected URL: $url")
            }
        }
    ) { source ->
        assertEquals(1002L, source.id)
        for (listing in source.getListings()) {
            val result = source.getMangaList(listing, 2)
            assertTrue(result.hasNextPage)
            assertEquals("https://novelbuddy.me$path", result.mangas.single().key)
            assertEquals("https://rs.novelbuddy.me/cover.png", result.mangas.single().cover)
        }
        val filters = source.getFilters()
        filters.filterIsInstance<Filter.Title>().single().value = "A & B"
        filters.filterIsInstance<Filter.Sort>().single().value = Filter.Sort.Selection(3, true)
        filters.filterIsInstance<Filter.Select>().single().value = 2
        val search = source.getMangaList(filters, 2)
        assertFalse(search.hasNextPage)
        assertEquals("Book & Co", search.mangas.single().title)
        assertEquals(MangaInfo.COMPLETED, search.mangas.single().status)
    }

    @Test
    fun readerUsesTheCompleteChapterListAndPreservesTheSourceNumbers() = withSource(
        { deps -> object : NovelBuddy(deps) {} },
        { request ->
            when (val url = request.url.toString()) {
                "https://novelbuddy.me$path" -> respond(
                    page(
                        """"initialManga":{"url":"$path","name":"Book","authors":[{"name":"Writer"},{"name":"Writer"}],
                        "genres":[{"name":"Fantasy"}],"summary":"<p>Summary</p>",
                        "stats":{"chaptersCount":3},"chapters":[{"url":"$path/c3","name":"Last"}]}"""
                    )
                )
                "https://api.novelbuddy.me/titles/Ab1234/chapters" -> respond(
                    """{"success":true,"data":{"chapters":[
                        {"url":"$path/c3","number":4,"name":"Last"},
                        {"url":"$path/c2","number":2,"name":"It&#039;s time"},
                        {"url":"$path/c1","number":1,"name":"First","updated_at":"2025-01-01T00:00:00.000Z"}
                    ]}}"""
                )
                "https://novelbuddy.me$path/c1" -> respond(
                    page(""""initialChapter":{"content":"<div><p>First</p><p>Next &amp; last.</p></div>"}""")
                )
                else -> error("Unexpected URL: $url")
            }
        }
    ) { source ->
        val details = source.getMangaDetails(MangaInfo(path, "Old"), emptyList())
        assertEquals("Writer", details.author)
        assertEquals("Summary", details.description)
        assertEquals(listOf("Fantasy"), details.genres)
        val chapters = source.getChapterList(details, emptyList())
        assertEquals(listOf(1f, 2f, 4f), chapters.map { it.number })
        assertEquals("It's time", chapters[1].name)
        assertEquals(1735689600000L, chapters.first().dateUpload)
        assertEquals(
            listOf(Text("First"), Text("Next & last.")),
            source.getPageList(chapters.first(), emptyList())
        )
    }
}
