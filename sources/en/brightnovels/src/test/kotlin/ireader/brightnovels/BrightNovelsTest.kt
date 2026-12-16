package ireader.brightnovels

import io.ktor.client.engine.mock.respond
import ireader.core.source.model.Filter
import ireader.core.source.model.MangaInfo
import ireader.core.source.model.Text
import ireader.test.withSource
import org.junit.Assert.*
import org.junit.Test
import tachiyomix.extension.Extension

class BrightNovelsTest {
    private fun document(props: String) =
        """<div id="app" data-page="${"""{"props":$props}""".replace("\"", "&quot;")}"></div>"""

    @Test
    fun readFreeChaptersFromTheFullListInReadingOrder() {
        val book = """{"slug":"a-tale","title":"A Tale","cover":{"url":"/storage/cover.png"},"story_state":"ongoing"}"""
        withSource(::Extension, { request ->
            when (request.url.encodedPath) {
                "/series" -> {
                    assertEquals("A & B", request.url.parameters["search"])
                    assertEquals("2", request.url.parameters["page"])
                    respond(document("""{"seriesList":{"data":[
                        {"slug":"preview","title":"Preview","chapters_count":0},$book
                    ],"next_page_url":null}}"""))
                }
                "/series/a-tale" -> respond(document("""{"series":$book}"""))
                "/series/a-tale/chapters/free" -> respond("""{"chapters":[
                    {"slug":"3","number":3,"is_premium":true},
                    {"slug":"2","name":"Chapter 2","number":2},
                    {"slug":"1","name":"Prologue","number":1}
                ]}""")
                "/series/a-tale/1" -> respond(document("""{"isUnlocked":true,"chapter":{"content":"<p>One</p><p>Two</p>"}}"""))
                else -> error("Unexpected URL ${request.url}")
            }
        }) { source ->
            val books = source.getMangaList(listOf(Filter.Title().apply { value = "A & B" }), 2)
            assertFalse(books.hasNextPage)
            val detail = source.getMangaDetails(books.mangas.single(), emptyList())
            assertEquals(MangaInfo.ONGOING, detail.status)
            assertEquals("https://brightnovels.com/storage/cover.png", detail.cover)
            val chapters = source.getChapterList(detail, emptyList())
            assertEquals(listOf("Prologue", "Chapter 2"), chapters.map { it.name })
            assertEquals(listOf(Text("One"), Text("Two")), source.getPageList(chapters.first(), emptyList()))
        }
    }
}
