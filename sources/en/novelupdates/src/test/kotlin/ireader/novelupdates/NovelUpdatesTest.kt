package ireader.novelupdates

import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpMethod
import ireader.core.source.model.Command
import ireader.core.source.model.MangaInfo
import ireader.test.withSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NovelUpdatesTest {
    private val manga = MangaInfo("/series/book/", "Book")

    @Test
    fun webViewReleaseTableUsesOnlyAvailableLinksAndDeduplicates() = withSource(
        { deps -> object : NovelUpdates(deps) {} },
        { error("Supplied HTML must not be replaced by a new request") }
    ) { source ->
        val html = """
            <table id="myTable"><tbody>
              <tr><td><a href="/group/example/">Group</a></td><td><a class="chp-release" href="//www.novelupdates.com/extnu/2/">c2</a></td></tr>
              <tr><td><a href="https://www.novelupdates.com/extnu/2/">c2</a></td></tr>
              <tr><td><a class="chp-release" href="https://translator.example/1">c1</a></td></tr>
              <tr><td><a href="/group/other/">Other</a><span>c0</span></td></tr>
            </tbody></table>
        """
        val chapters = source.getChapterList(manga, listOf(Command.Chapter.Fetch(html = html)))
        assertEquals(listOf("https://translator.example/1", "https://www.novelupdates.com/extnu/2/"), chapters.map { it.key })
        assertEquals(listOf("c1", "c2"), chapters.map { it.name })
        assertEquals("Group", chapters.last().scanlator)
    }

    @Test
    fun releaseMenuDoesNotRequireTheChapterToBeTheSecondChild() = withSource(
        { deps -> object : NovelUpdates(deps) {} },
        { request ->
            when (request.method) {
                HttpMethod.Get -> respond("""<input id="mypostid" value="123">""")
                HttpMethod.Post -> {
                    assertEquals("https://www.novelupdates.com/wp-admin/admin-ajax.php", request.url.toString())
                    respond("""
                        <ul>
                          <li class="sp_li_chp"><a href="/extnu/123/">c1</a></li>
                          <li class="sp_li_chp"><a href="/group/foo/">Group</a><span>c0</span></li>
                        </ul>
                    """)
                }
                else -> error("Unexpected request")
            }
        }
    ) { source ->
        val chapter = source.getChapterList(manga, emptyList()).single()
        assertEquals("https://www.novelupdates.com/extnu/123/", chapter.key)
    }

    @Test
    fun aSignedOutRowDoesNotProduceAFabricatedUrl() = withSource(
        { deps -> object : NovelUpdates(deps) {} },
        { error("Unexpected network request") }
    ) { source ->
        val html = """<table id="myTable"><tr><td><span>c1</span></td></tr></table>"""
        val failure = runCatching { source.getChapterList(manga, listOf(Command.Chapter.Fetch(html = html))) }
        assertTrue(failure.exceptionOrNull()?.message?.contains("WebView") == true)
    }
}
