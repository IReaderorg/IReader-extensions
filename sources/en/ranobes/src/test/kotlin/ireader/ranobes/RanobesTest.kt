package ireader.ranobes

import io.ktor.client.engine.mock.respond
import ireader.core.source.model.ChapterInfo
import ireader.core.source.model.Command
import ireader.core.source.model.MangaInfo
import ireader.core.source.model.Text
import ireader.test.withSource
import org.junit.Assert.assertEquals
import org.junit.Test

class RanobesTest {
    private val book = MangaInfo("https://ranobes.top/novels/1234-example.html", "Example")

    private fun page(rows: String) = """
        <script type="text/javascript">
          window.__DATA__ = {
            "book_id":1234,"pages_count":2,"count_all":3,"chapters":[$rows]
          };
        </script>
    """

    @Test
    fun defaultCommandFetchesEachPageOnceOnTheSameOrigin() {
        val requests = mutableListOf<String>()
        withSource(
            { deps -> object : Ranobes(deps) {} },
            { request ->
                val url = request.url.toString()
                requests.add(url)
                when (url) {
                    "https://ranobes.top/chapters/1234/page/1/" -> respond(
                        page("""{"id":3,"title":"Third"},{"id":"2","title":"Second"}""")
                    )
                    "https://ranobes.top/chapters/1234/page/2/" -> respond(
                        page("""{"id":"2","title":"Second"},{"id":"1","title":"First"}""")
                    )
                    else -> error("Unexpected request $url")
                }
            }
        ) { source ->
            val chapters = source.getChapterList(book, source.getCommands())
            assertEquals(listOf("First", "Second", "Third"), chapters.map { it.name })
            assertEquals("https://ranobes.top/read-1.html", chapters.first().key)
            assertEquals(2, requests.size)
        }
    }

    @Test
    fun last25IsOptInAndStopsAfterPageOne() = withSource(
        { deps -> object : Ranobes(deps) {} },
        { request ->
            assertEquals("https://ranobes.top/chapters/1234/page/1/", request.url.toString())
            val rows = (30 downTo 1).joinToString(",") { """{"id":"$it","title":"Part $it"}""" }
            respond(page(rows))
        }
    ) { source ->
        val select = source.getCommands().filterIsInstance<Command.Chapter.Select>().single()
        select.value = 1
        val chapters = source.getChapterList(book, listOf(select))
        assertEquals(25, chapters.size)
        assertEquals("Part 6", chapters.first().name)
        assertEquals("Part 30", chapters.last().name)
    }

    @Test
    fun suppliedPagesHandleMissingStatusAndAbsoluteOrRelativeChapterLinks() = withSource(
        { deps -> object : Ranobes(deps) {} },
        { error("Unexpected network request") }
    ) { source ->
        val detail = Command.Detail.Fetch(html = """<h1 class="title">Example</h1>""")
        assertEquals(book.key, source.getMangaDetails(book, listOf(detail)).key)
        val html = """
            <div class="cat_line"><a href="https://ranobes.top/read-2.html" title="Second"></a></div>
            <div class="cat_line"><a href="/read-1.html">First</a></div>
        """
        val chapters = source.getChapterList(book, listOf(Command.Chapter.Fetch(html = html)))
        assertEquals(listOf("https://ranobes.top/read-1.html", "https://ranobes.top/read-2.html"), chapters.map { it.key })
        val reader = Command.Content.Fetch(html = """
            <div id="dle-content"><div class="shortstory"><h1>First</h1><p>One</p></div><p>Ad</p></div>
        """)
        assertEquals(listOf(Text("First"), Text("One")), source.getPageList(chapters.first(), listOf(reader)))
    }

    @Test
    fun oldRelativeChapterKeysLoadAndAProtectionPageIsNotAChapter() = withSource(
        { deps -> object : Ranobes(deps) {} },
        { request ->
            assertEquals("https://ranobes.top/read-4.html", request.url.toString())
            respond("""<div class="shortstory"><p>Body</p></div>""")
        }
    ) { source ->
        val chapter = ChapterInfo("/read-4.html", "Chapter 4")
        assertEquals(listOf(Text("Body")), source.getPageList(chapter, listOf(Command.Content.Fetch())))
        val challenge = Command.Content.Fetch(html = """<title>Just a moment...</title><p>Check your browser</p>""")
        assertEquals(emptyList<Text>(), source.getPageList(chapter, listOf(challenge)))
    }
}
