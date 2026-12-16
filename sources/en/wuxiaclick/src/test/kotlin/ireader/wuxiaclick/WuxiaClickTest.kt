package ireader.wuxiaclick

import io.ktor.client.engine.mock.respond
import ireader.core.source.model.ChapterInfo
import ireader.core.source.model.Command
import ireader.core.source.model.Filter
import ireader.core.source.model.MangaInfo
import ireader.core.source.model.Page
import ireader.core.source.model.Text
import ireader.test.withSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WuxiaClickTest {
    private fun page(props: String) =
        """<script id="__NEXT_DATA__" type="application/json">{"props":{"pageProps":{$props}}}</script>"""

    private val book = MangaInfo("https://wuxia.click/novel/hero", "Hero")

    @Test
    fun browseAndSearchUseThePublicSiteAndRespectPagination() = withSource(
        { deps -> object : WuxiaClick(deps) {} },
        { request ->
            val rows = """[{"title":"Hero","slug":"hero","coverKey":"covers/v1/abc"},{"title":"No link"}]"""
            when (val url = request.url.toString()) {
                "https://wuxia.click/browse?order_by=popular&page=1" ->
                    respond(page(""""listing":{"items":$rows,"page":1,"totalPages":2}"""))
                "https://wuxia.click/search/super%20hero?page=2" ->
                    respond(page(""""result":{"items":$rows,"page":2,"totalPages":2}"""))
                else -> error("Unexpected request $url")
            }
        }
    ) { source ->
        val first = source.getMangaList(source.getListings().first(), 1)
        assertTrue(first.hasNextPage)
        assertEquals(book.key, first.mangas.single().key)
        assertEquals("https://cdn.wuxiaworld.eu/covers/v1/abc-480.webp", first.mangas.single().cover)
        val query = Filter.Title().apply { value = "super hero" }
        val last = source.getMangaList(listOf(query), 2)
        assertFalse(last.hasNextPage)
        assertEquals(book.title, last.mangas.single().title)
    }

    @Test
    fun chapterRangesUseRealPositionNumbersAndOnlyLoadEachPageOnce() {
        var requests = 0
        val first = page("""
            "novel":{"title":"Hero","slug":"hero","author":{"name":"Writer"},"status":"COMPLETED"},
            "toc":{"range":{"page":1},"ranges":[{"page":1},{"page":2},{"page":2}],
                   "items":[{"number":1,"title":"One","createdAt":"2022-06-24T20:45:47.965Z"}]}
        """)
        withSource(
            { deps -> object : WuxiaClick(deps) {} },
            { request ->
                requests++
                assertEquals("https://wuxia.click/novel/hero?page=2", request.url.toString())
                respond(page(""""toc":{"items":[{"number":1,"title":"One"},{"number":101,"title":"Part 99"}]}"""))
            }
        ) { source ->
            val details = source.getMangaDetails(book, listOf(Command.Detail.Fetch(html = first)))
            assertEquals(MangaInfo.COMPLETED, details.status)
            assertEquals("Writer", details.author)
            val chapters = source.getChapterList(book, listOf(Command.Chapter.Fetch(html = first)))
            assertEquals(listOf("One", "Part 99"), chapters.map { it.name })
            assertTrue(chapters.first().dateUpload > 0)
            assertEquals("https://wuxia.click/chapter/hero-101", chapters.last().key)
            assertEquals(1, requests)
        }
    }

    @Test
    fun readerKeepsShortLinesAndExcludesNavigationFromEmptyChapters() = withSource(
        { deps -> object : WuxiaClick(deps) {} },
        { error("Unexpected network request") }
    ) { source ->
        val chapter = ChapterInfo("/chapter/hero-1", "One")
        suspend fun read(paragraphs: String): List<Page> {
            val html = "<p>Report a broken chapter</p>" + page(""""data":{"chapter":{"paragraphs":$paragraphs}}""")
            return source.getPageList(chapter, listOf(Command.Content.Fetch(html = html)))
        }
        assertEquals(listOf(Text("A"), Text("Second")), read("""["A","","Second"]"""))
        assertTrue(read("[]").isEmpty())
    }
}
