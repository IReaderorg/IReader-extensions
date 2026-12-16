package ireader.mydramanovel

import io.ktor.client.engine.mock.respond
import ireader.core.source.model.Command
import ireader.core.source.model.Filter
import ireader.core.source.model.MangaInfo
import ireader.core.source.model.Text
import ireader.test.withSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class MyDamaNovelTest {
    private val book = MangaInfo("https://mydramanovel.com/a-chan/", "A Chan")

    @Test
    fun searchMatchesSeriesNamesOnTheSingleIndex() = withSource(
        { deps -> object : MyDamaNovel(deps) {} },
        { request ->
            assertEquals("https://mydramanovel.com/novels/", request.url.toString())
            respond("""
                <div class="td-ct-wrap">
                  <a class="td-ct-item" href="/a-chan/"><span class="td-ct-item-name">A Chan</span><span>155</span></a>
                  <a class="td-ct-item" href="/other/"><span class="td-ct-item-name">Other</span></a>
                </div>
            """)
        }
    ) { source ->
        val title = Filter.Title().apply { value = " CHAn " }
        val page = source.getMangaList(listOf(title), 1)
        assertEquals(book.key, page.mangas.single().key)
        assertEquals(book.title, page.mangas.single().title)
        assertFalse(page.hasNextPage)
    }

    @Test
    fun firstChapterIsIncludedAndSidebarAndDuplicateChaptersAreExcluded() {
        val first = """
            <div class="td-big-grid-flex">
              <h2 class="entry-title"><a href="/a-chan/one/">First</a></h2>
            </div>
            <div class="tdb_loop_2">
              <h3 class="entry-title"><a href="/a-chan/two/">Second</a></h3>
            </div>
            <aside><h3 class="entry-title"><a href="/other/book/">Unrelated</a></h3></aside>
            <div class="page-nav"><a aria-label="next-page" href="/a-chan/page/2/">Next</a></div>
        """
        var requests = 0
        withSource(
            { deps -> object : MyDamaNovel(deps) {} },
            { request ->
                requests++
                assertEquals("https://mydramanovel.com/a-chan/page/2/", request.url.toString())
                respond("""
                    <div class="tdb_loop_2">
                      <h3 class="entry-title"><a href="/a-chan/two/">Second</a></h3>
                      <h3 class="entry-title"><a href="/a-chan/three/">Third</a></h3>
                    </div>
                    <div class="page-nav"><a aria-label="next-page" href="/a-chan/page/2/">Next</a></div>
                """)
            }
        ) { source ->
            val rows = source.getChapterList(book, listOf(Command.Chapter.Fetch(html = first)))
            assertEquals(listOf("First", "Second", "Third"), rows.map { it.name })
            assertEquals(1, requests)
            val reader = """
                <div class="td-fix-index">
                  <div class="tdb_single_content td-post-content"><p>One</p><p>Two</p></div>
                  <p>Footer</p>
                </div>
            """
            val pages = source.getPageList(rows.first(), listOf(Command.Content.Fetch(html = reader)))
            assertEquals(listOf(Text("One"), Text("Two")), pages)
        }
    }

    @Test
    fun metadataHandlesInlineBreaksAndRelativeCovers() = withSource(
        { deps -> object : MyDamaNovel(deps) {} },
        { error("Unexpected network request") }
    ) { source ->
        val html = """
            <div class="tdb_category_description"><p>Original Title: Title<br>Author: Writer<br>Raw Link: Book</p></div>
            <div class="td-module-thumb"><span data-img-url="/cover.jpg"></span></div>
        """
        val detail = source.getMangaDetails(book, listOf(Command.Detail.Fetch(html = html)))
        assertEquals("Writer", detail.author)
        assertEquals("https://mydramanovel.com/cover.jpg", detail.cover)
    }
}
