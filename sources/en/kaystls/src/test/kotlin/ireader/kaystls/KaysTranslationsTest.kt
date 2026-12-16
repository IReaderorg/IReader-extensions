package ireader.kaystls

import io.ktor.client.engine.mock.respond
import io.ktor.client.request.forms.FormDataContent
import io.ktor.http.HttpMethod
import ireader.core.source.model.Command
import ireader.core.source.model.Filter
import ireader.core.source.model.MangaInfo
import ireader.core.source.model.Text
import ireader.test.withSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tachiyomix.extension.Extension

class KaysTranslationsTest {
    private val site = "https://kaystls.site"
    private val series = "$site/pharmacist/"

    private fun card(title: String) = """
        <article class='kay-card'>
          <a class='kay-card-thumb' href='$series'><img src='$site/cover.jpg'></a>
          <h3 class='kay-card-title'><a href='$series'>$title</a></h3>
          <ul class='kay-card-chapters'><li><a href='$series/chapter-2/'>Chapter 2</a></li></ul>
        </article>
    """.trimIndent().replace("\n", "")

    @Test
    fun browseUsesThePublicGridAndItsPaginationForm() = withSource(::Extension, { request ->
        when (request.url.toString()) {
            "$site/browse/" -> respond("""
                <div id='kay-browse-grid' data-nonce='current'>${card("First")}</div>
                <nav id='kay-browse-pagination'><a class='kay-pg' data-page='2'>2</a></nav>
            """)
            "$site/wp-admin/admin-ajax.php" -> {
                assertEquals(HttpMethod.Post, request.method)
                val form = (request.body as FormDataContent).formData
                assertEquals("kay_browse_query", form["action"])
                assertEquals("current", form["_wpnonce"])
                assertEquals("all", form["status"])
                val title = when (form["sort"]) {
                    "popular" -> {
                        assertEquals("2", form["page"])
                        "Second"
                    }
                    "updated_free" -> {
                        assertEquals("1", form["page"])
                        "Updated"
                    }
                    else -> error("Unexpected sort")
                }
                respond("""{"html":"${card(title)}","pagination":"<a class='kay-pg' data-page='1'>1</a>"}""")
            }
            else -> error("Unexpected URL ${request.url}")
        }
    }) { source ->
        val (popular, latest) = source.getListings()
        val first = source.getMangaList(popular, 1)
        assertTrue(first.hasNextPage)
        assertEquals("First", first.mangas.single().title)
        assertEquals("$site/cover.jpg", first.mangas.single().cover)
        val second = source.getMangaList(popular, 2)
        assertEquals("Second", second.mangas.single().title)
        assertFalse(second.hasNextPage)
        assertEquals("Updated", source.getMangaList(latest, 1).mangas.single().title)
    }

    @Test
    fun searchUsesTheSeriesOnlyEndpointOnce() = withSource(::Extension, { request ->
        assertEquals("$site/wp-admin/admin-ajax.php", request.url.toString())
        val form = (request.body as FormDataContent).formData
        assertEquals("kay_series_search", form["action"])
        assertEquals("Magic & Medicine", form["q"])
        respond("""[{"title":"Magic & Medicine","url":"$series","image":"$site/small.jpg"}]""")
    }) { source ->
        val filters = source.getFilters()
        filters.filterIsInstance<Filter.Title>().single().value = " Magic & Medicine "
        val result = source.getMangaList(filters, 1)
        assertFalse(result.hasNextPage)
        assertEquals(series, result.mangas.single().key)
        assertEquals("$site/small.jpg", result.mangas.single().cover)
        assertTrue(source.getMangaList(filters, 2).mangas.isEmpty())
    }

    @Test
    fun completeTableOfContentsSupersedesTheOldMenuAndOmitsLockedChapters() {
        val rows = (103 downTo 1).joinToString(",") { n ->
            """{"id":$n,"href":"${series}chapter-$n/","title":"Chapter $n","ts":$n}"""
        }
        val html = """
            <div class="entry-content">
              <div class="wp-block-cover"><h1>Site</h1><img src="$site/cover.jpg"></div>
              <div class="wp-block-column">
                <h1>Pharmacist</h1>
                <p class="wp-block-paragraph">First line.</p>
                <p class="wp-block-paragraph">Second line.</p>
                <p class="wp-block-paragraph">Rate on <a href="https://www.novelupdates.com/">Novel Updates</a></p>
                <nav><a href="${series}chapter-1/">Chapter 1</a></nav>
              </div>
            </div>
            <script id="kay-series-toc-js-js-after">
              window.KaySeriesTOCData = {"seriesHref":"$series","statusKey":"ongoing","pageSize":100,"numLocked":2,"chapters":[$rows]};
              function renderList() {}
            </script>
        """
        withSource(::Extension, { request ->
            assertEquals(series, request.url.toString())
            respond(html)
        }) { source ->
            val book = source.getMangaDetails(MangaInfo(series, "Old"), emptyList())
            assertEquals("Pharmacist", book.title)
            assertEquals("$site/cover.jpg", book.cover)
            assertEquals("First line.\nSecond line.", book.description)
            assertEquals(MangaInfo.ONGOING, book.status)
            val chapters = source.getChapterList(book, emptyList())
            assertEquals(101, chapters.size)
            assertEquals("${series}chapter-1/", chapters.first().key)
            assertEquals("Chapter 101", chapters.last().name)
            assertEquals(101000L, chapters.last().dateUpload)
        }
    }

    @Test
    fun volumeTitlesAndReaderExcludeNavigationAndComments() = withSource(::Extension, { request ->
        assertEquals("${series}v4c106/", request.url.toString())
        respond("""
            <div class="entry-content">
              <div class="wp-block-cover"><p class="wp-block-paragraph">Banner</p></div>
              <div class="wp-block-column">
                <h3>Chapter 106</h3>
                <p class="wp-block-paragraph">First <em>line</em>.</p>
                <p class="wp-block-paragraph"> </p>
                <p class="wp-block-paragraph">A &amp; B.</p>
                <h3><a href="$series">TOC</a></h3>
              </div>
            </div>
            <p class="wp-block-paragraph">Comment</p>
        """)
    }) { source ->
        val toc = """
            <script id="kay-series-toc-js-js-after">
            window.KaySeriesTOCData = {"seriesHref":"$series","numLocked":0,"chapters":[{"id":1,"href":"${series}v4c106/","ts":1,"title":"Chapter 106"}]};
            </script>
        """
        val chapter = source.getChapterList(MangaInfo(series, "Volume"), listOf(Command.Chapter.Fetch(html = toc))).single()
        assertEquals("Volume 4 Chapter 106", chapter.name)
        assertEquals(listOf(Text("First line."), Text("A & B.")), source.getPageList(chapter, emptyList()))
    }
}
