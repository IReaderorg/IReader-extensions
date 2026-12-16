package ireader.royalroad

import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import ireader.core.source.model.ChapterInfo
import ireader.core.source.model.Command
import ireader.core.source.model.Filter
import ireader.core.source.model.ImageUrl
import ireader.core.source.model.Text
import ireader.test.withSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tachiyomix.extension.Extension

class RoyalRoadTest {
    private val chapter = ChapterInfo(key = "https://www.royalroad.com/fiction/42/title/chapter/7/name", name = "Seven")

    @Test
    fun searchEncodesTheTitleWithoutBreakingPagination() = withSource(::Extension, { request ->
        assertEquals("/fictions/search", request.url.encodedPath)
        assertEquals("2", request.url.parameters["page"])
        assertEquals("Maps & Dragons", request.url.parameters["title"])
        respond("""
            <div class="fiction-list-item">
                <h2 class="fiction-title"><a href="/fiction/42/title">Maps &amp; Dragons</a></h2>
            </div>
        """)
    }) { source ->
        val title = Filter.Title().apply { value = "Maps & Dragons" }
        val match = source.getMangaList(listOf(title), 2).mangas.single()
        assertEquals("https://www.royalroad.com/fiction/42/title", match.key)
    }

    @Test
    fun inlineAndStandaloneIllustrationsStayInReadingOrder() = withSource(::Extension, { request ->
        assertEquals(chapter.key, request.url.toString())
        respond("""
            <img src="https://example.org/avatar.png">
            <div class="chapter-content">
                <p>First <em>line</em>.<img src="/art/one.png">After.</p>
                <figure><img data-src="//cdn.example.org/two.png" src="data:image/gif;base64,AA"></figure>
                <p><strong>Last</strong> line.</p>
            </div>
        """)
    }) { source ->
        assertEquals(
            listOf(
                Text("First line."), ImageUrl("https://www.royalroad.com/art/one.png"),
                Text("After."), ImageUrl("https://cdn.example.org/two.png"), Text("Last line.")
            ),
            source.getPageList(chapter, emptyList())
        )
    }

    @Test
    fun rejectedRequestIsNotAnEmptyChapter() = withSource(::Extension, {
        respond("Browser verification", HttpStatusCode.Forbidden)
    }) { source ->
        val failure = runCatching { source.getPageList(chapter, emptyList()) }.exceptionOrNull()
        assertTrue(failure?.message.orEmpty().contains("403"))
    }

    @Test
    fun capturedPageUsesTheChapterUrlAndSkipsUnrelatedImages() = withSource(::Extension, {
        error("A captured page should not need another request")
    }) { source ->
        val content = Command.Content.Fetch(html = """
            <div class="chapter-content">
                <script>ignore()</script>
                <p><img src="data:image/gif;base64,AA"><img src="map.jpg"></p>
                <p>Next<br>Line</p>
            </div>
            <aside><img src="/ads/banner.jpg"></aside>
        """)
        assertEquals(
            listOf(ImageUrl("https://www.royalroad.com/fiction/42/title/chapter/7/map.jpg"), Text("Next"), Text("Line")),
            source.getPageList(chapter, listOf(content))
        )
        val missing = Command.Content.Fetch(html = "<p>Verification page</p>")
        assertTrue(source.getPageList(chapter, listOf(missing)).isEmpty())
    }
}
