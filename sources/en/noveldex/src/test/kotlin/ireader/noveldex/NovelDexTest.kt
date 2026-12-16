package ireader.noveldex

import io.ktor.client.engine.mock.respond
import ireader.core.source.model.Filter
import ireader.core.source.model.Text
import ireader.test.withSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tachiyomix.extension.Extension

class NovelDexTest {
    @Test
    fun catalogueSearchDetailsAndFreeChapters() {
        val series = """{"slug":"one","title":"A Tale","author":"A. Writer","status":"ONGOING","type":"WEB_NOVEL"}"""
        var requests = 0
        withSource(::Extension, { request ->
            requests++
            val url = request.url
            assertEquals("noveldex.io", url.host)
            when (url.encodedPath) {
                "/api/ai/series" -> respond("""{"data":[$series],"pagination":{"has_more":true}}""")
                "/api/ai/search" -> {
                    assertEquals("Tale & Co", url.parameters["q"])
                    respond("""{"results":[$series]}""")
                }
                "/api/ai/series/one" -> respond(series)
                "/api/ai/series/one/chapters" -> {
                    if (url.parameters["page"] == "1") {
                        respond("""{"chapters":[{"number":1,"is_free":true},{"number":2,"is_free":false}],"pagination":{"has_more":true}}""")
                    } else {
                        assertEquals("2", url.parameters["page"])
                        respond("""{"chapters":[{"number":3,"is_free":true}],"pagination":{"has_more":false}}""")
                    }
                }
                "/series/novel/one/chapter/1" -> {
                    assertEquals("1", request.headers["RSC"])
                    respond("0:{\"content\":\"\$a\"}\na:T42,<p>First paragraph with two lines.<br>Line two.</p><p>Last paragraph.</p>")
                }
                else -> error("Unexpected request to $url")
            }
        }) { source ->
            val books = source.getMangaList(source.getListings().first(), 1)
            assertTrue(books.hasNextPage)
            val book = books.mangas.single()
            val title = Filter.Title().apply { value = "Tale & Co" }
            assertEquals(book.key, source.getMangaList(listOf(title), 1).mangas.single().key)
            assertEquals("A. Writer", source.getMangaDetails(book, emptyList()).author)
            val chapters = source.getChapterList(book, emptyList())
            assertEquals(listOf(1f, 3f), chapters.map { it.number })
            assertEquals(
                listOf(Text("First paragraph with two lines.\nLine two."), Text("Last paragraph.")),
                source.getPageList(chapters.first(), emptyList())
            )
            assertTrue(source.getPageList(chapters.first().copy(scanlator = "paid"), emptyList()).isEmpty())
            assertEquals(6, requests)
        }
    }
}
