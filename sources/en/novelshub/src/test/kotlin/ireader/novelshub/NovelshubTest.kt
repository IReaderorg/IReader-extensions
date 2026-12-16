package ireader.novelshub

import io.ktor.client.engine.mock.respond
import ireader.core.source.model.MangaInfo
import ireader.core.source.model.Text
import ireader.test.withSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tachiyomix.extension.Extension

class NovelshubTest {
    @Test
    fun savedBooksAndChaptersUseTheNewSite() = withSource(::Extension, { request ->
        assertEquals("noveldex.io", request.url.host)
        when (request.url.encodedPath) {
            "/api/ai/series/moon" -> respond("""{"slug":"moon","title":"Moon","author":"Ray"}""")
            "/api/ai/series/moon/chapters" -> respond(
                """{"chapters":[{"number":1,"is_free":true},{"number":2,"is_free":false}]}"""
            )
            "/series/novel/moon/chapter/1" ->
                respond("0:{\"content\":\"\$a\"}\na:T44,<p>Moonlight filtered through the branches above the quiet path.</p>")
            else -> error("Unexpected request to ${request.url}")
        }
    }) { source ->
        assertEquals("Novelshub", source.name)
        val original = MangaInfo(key = "https://novelshub.org/series/novel/moon", title = "Moon")
        val details = source.getMangaDetails(original, emptyList())
        assertEquals(original.key, details.key)
        assertEquals("Ray", details.author)
        val chapter = source.getChapterList(details, emptyList()).single()
        assertEquals("https://noveldex.io/series/novel/moon/chapter/1", chapter.key)
        val saved = chapter.copy(key = "${original.key}/chapter/1")
        assertEquals(
            listOf(Text("Moonlight filtered through the branches above the quiet path.")),
            source.getPageList(saved, emptyList())
        )
        val unrelated = saved.copy(key = "https://novelshub.org.example/series/novel/moon/chapter/1")
        assertTrue(source.getPageList(unrelated, emptyList()).isEmpty())
    }
}
