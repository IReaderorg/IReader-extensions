package ireader.webnovelcom

import io.ktor.client.engine.mock.respond
import ireader.core.source.model.ChapterInfo
import ireader.core.source.model.Command
import ireader.core.source.model.MangaInfo
import ireader.core.source.model.Text
import ireader.test.withSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WebnovelTest {
    @Test
    fun suppliedCatalogueAndReaderHtmlAreNeverReplacedByGuestRequests() = withSource(
        { deps -> object : Webnovel(deps) {} },
        { error("Unexpected network request") }
    ) { source ->
        assertTrue(source.getCommands().any { it is Command.Content.Fetch })
        val book = MangaInfo("https://www.webnovel.com/book/novel_123", "Novel")
        val catalog = """
            <div class="volume-item"><ul>
              <li><a title="Chapter 2" href="https://www.webnovel.com/book/novel_123/second_2"></a></li>
            </ul></div>
        """
        val chapter = source.getChapterList(book, listOf(Command.Chapter.Fetch(html = catalog))).single()
        assertEquals("https://www.webnovel.com/book/novel_123/second_2", chapter.key)
        val reader = """
            <div class="cha-tit">Chapter 2</div>
            <div class="cha-content"><div class="cha-words">
              <p>First<span class="para-comment">9</span></p><p>Second</p>
            </div></div>
        """
        val pages = source.getPageList(chapter, listOf(Command.Content.Fetch(html = reader)))
        assertEquals(listOf(Text("Chapter 2"), Text("First"), Text("Second")), pages)
    }

    @Test
    fun emptyFetchFallsBackToRemoteAndAnEmptyReaderStaysEmpty() = withSource(
        { deps -> object : Webnovel(deps) {} },
        { request ->
            assertEquals("https://www.webnovel.com/book/part", request.url.toString())
            respond("""<div class="cha-tit">Only a title</div>""")
        }
    ) { source ->
        val chapter = ChapterInfo("/book/part", "First")
        assertTrue(source.getPageList(chapter, listOf(Command.Content.Fetch())).isEmpty())
    }
}
