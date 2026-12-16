package ireader.wattpad

import io.ktor.client.engine.mock.respond
import ireader.core.source.model.ChapterInfo
import ireader.core.source.model.Filter
import ireader.core.source.model.MangaInfo
import ireader.core.source.model.Text
import ireader.test.withSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tachiyomix.extension.Extension

class WattpadTest {
    private val website = "https://www.wattpad.com"
    private val book = MangaInfo(key = "$website/story/31-journey", title = "Journey")

    @Test
    fun searchUsesOffsetsAndKeepsOnlyPublicStories() = withSource(::Extension, { request ->
        assertEquals("/v4/stories", request.url.encodedPath)
        assertEquals("a & b", request.url.parameters["query"])
        assertEquals("20", request.url.parameters["offset"])
        respond("""{"stories":[
            {"id":"31","title":"Journey","url":"${book.key}","user":{"name":"Vi"},"completed":true},
            {"id":"7","title":"Locked","paidModel":"PAID"},
            {"id":"4","title":"Adult","mature":true},
            {"id":"5","title":""}
        ],"nextUrl":"more"}""")
    }) { source ->
        val result = source.getMangaList(listOf(Filter.Title().apply { value = "a & b" }), 2)
        assertTrue(result.hasNextPage)
        assertEquals(book.key, result.mangas.single().key)
        assertEquals("Vi", result.mangas.single().author)
        assertEquals(MangaInfo.COMPLETED, result.mangas.single().status)
    }

    @Test
    fun chaptersKeepTheirOrderAndReadOnlyTheStoryPanel() = withSource(::Extension, { request ->
        when (request.url.encodedPath) {
            "/api/v3/stories/31" -> respond("""{"id":"31","title":"Journey","description":"Travel","parts":[
                {"id":4198000000,"title":"One","url":"$website/4198000000-journey"},
                {"id":20,"title":"Two","paid":true,"url":"$website/20-two"},
                {"id":25,"title":"External","url":"https://example.org/25-external"},
                {"id":45,"title":"Three","url":"$website/45-three"}
            ]}""")
            "/4198000000-journey" -> respond("""<article class="story-part"><div class="part-content">
              <div class="panel-reading"><pre>
                <p data-p-id="1">Start</p><p data-p-id="2"> </p><p data-p-id="3">Then <b>go</b></p>
              </pre></div></div></article><p data-p-id="4">Comment</p>""")
            else -> error("Unexpected URL ${request.url}")
        }
    }) { source ->
        assertEquals("Travel", source.getMangaDetails(book, emptyList()).description)
        val parts = source.getChapterList(book, emptyList())
        assertEquals(listOf("One", "Three"), parts.map { it.name })
        assertEquals(listOf(Text("Start"), Text("Then go")), source.getPageList(parts.first(), emptyList()))
    }

    @Test
    fun emptyResultsAndAccessPromptsAreNotStories() = withSource(::Extension, { request ->
        if (request.url.encodedPath == "/v4/stories") respond("""{"stories":[]}""")
        else respond("<main>Sign in to continue</main>")
    }) { source ->
        val page = source.getMangaList(source.getListings().first(), 1)
        assertFalse(page.hasNextPage)
        assertTrue(page.mangas.isEmpty())
        val part = ChapterInfo(key = "$website/100-chapter", name = "One")
        assertTrue(source.getPageList(part, emptyList()).isEmpty())
    }
}
