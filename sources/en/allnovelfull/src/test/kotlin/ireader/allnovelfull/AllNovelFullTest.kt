package ireader.allnovelfull

import io.ktor.client.engine.mock.respond
import ireader.core.source.model.Command
import ireader.core.source.model.Filter
import ireader.core.source.model.MangaInfo
import ireader.core.source.model.Text
import ireader.test.withSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tachiyomix.extension.Extension

class AllNovelFullTest {
    private fun row(n: Int) = """<li><a href="/tale/chapter-$n.html">Chapter $n</a></li>"""
    private fun list(vararg chapters: Int) =
        """<div class="m-newest2"><ul class="ul-list5">${chapters.joinToString("") { row(it) }}</ul></div>"""

    @Test
    fun catalogAndSearchUseTheRequestedPage() = withSource(::Extension, { request ->
        val url = request.url
        assertEquals("novgo.net", url.host)
        if (url.encodedPath == "/search") {
            assertEquals("A & B", url.parameters["keyword"])
            assertEquals("2", url.parameters["page"])
        } else assertEquals("/most-popular", url.encodedPath)
        respond("""
            <div class="ul-list1"><div class="li-row">
            <div class="pic"><img src="/cover.jpg"></div>
            <div class="txt"><h3><a href="/tale.html">A Tale</a></h3></div></div></div>
            <a href="/most-popular?page=2">Next</a>
        """.trimIndent())
    }) { source ->
        val result = source.getMangaList(source.getListings().first(), 1)
        assertTrue(result.hasNextPage)
        assertEquals("https://novgo.net/cover.jpg", result.mangas.single().cover)
        val search = source.getMangaList(listOf(Filter.Title().apply { value = "A & B" }), 2)
        assertFalse(search.hasNextPage)
        assertEquals("https://novgo.net/tale.html", search.mangas.single().key)
    }

    @Test
    fun oldBookmarksAndOverlappingPagesKeepTheirOrder() = withSource(::Extension, { request ->
        assertEquals("novgo.net", request.url.host)
        when (request.url.encodedPath) {
            "/tale.html" -> {
                assertEquals("2", request.url.parameters["page"])
                respond(list(2, 3) + """<a data-page-action="next" href="/other.html?page=3">Wrong book</a>""")
            }
            "/tale/chapter-3.html" -> respond("""<div id="chapter-content"><p>Third chapter.</p></div><p>Menu</p>""")
            else -> error("Unexpected request")
        }
    }) { source ->
        val original = MangaInfo(key = "https://allnovelfull.com/tale.html", title = "Old title")
        val detail = Command.Detail.Fetch(html = """<div class="m-desc"><h1 class="tit">A Tale</h1></div>""")
        val book = source.getMangaDetails(original, listOf(detail))
        assertEquals("A Tale", book.title)
        assertEquals(original.key, book.key)
        val first = list(1, 2) + """<a data-page-action="next" href="/tale.html?page=2">Next</a>"""
        val rows = source.getChapterList(book, listOf(Command.Chapter.Fetch(html = first)))
        assertEquals(listOf("Chapter 1", "Chapter 2", "Chapter 3"), rows.map { it.name })
        assertEquals(listOf(Text("Third chapter.")), source.getPageList(rows.last(), emptyList()))
    }
}
