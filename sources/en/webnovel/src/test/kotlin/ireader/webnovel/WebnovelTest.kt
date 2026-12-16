package ireader.webnovel

import io.ktor.client.engine.mock.respond
import ireader.core.source.model.ChapterInfo
import ireader.core.source.model.Command
import ireader.core.source.model.MangaInfo
import ireader.core.source.model.Text
import ireader.test.withSource
import org.junit.Assert.assertEquals
import org.junit.Test

class WebnovelTest {
    @Test
    fun suppliedChapterTextSurvivesBothReaderLayouts() = withSource(
        { deps -> object : Webnovel(deps) {} },
        { error("A supplied reader page must not trigger a guest request") }
    ) { source ->
        val chapter = ChapterInfo("/book/part", "Part")
        for (container in listOf("cha-content", "cha-words")) {
            val html = """
                <h2 class="cha-tit">Part</h2>
                <div class="$container"><p>First<span class="para-comment">5</span></p><p>Second</p></div>
            """
            val pages = source.getPageList(chapter, listOf(Command.Content.Fetch(html = html)))
            assertEquals(listOf(Text("Part"), Text("First"), Text("Second")), pages)
        }
    }

    @Test
    fun anAbsoluteBookLinkHasOneOriginAndOneCatalogSuffix() = withSource(
        { deps -> object : Webnovel(deps) {} },
        { request ->
            assertEquals("https://www.webnovel.com/book/novel_123/catalog", request.url.toString())
            respond("""<div class="volume-item">Volume 1<ul><li><a href="/book/part" title="First"></a></li></ul></div>""")
        }
    ) { source ->
        val book = MangaInfo("https://www.webnovel.com/book/novel_123/", "Novel")
        assertEquals("/book/part", source.getChapterList(book, emptyList()).single().key)
    }
}
