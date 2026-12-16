package ireader.freewebnovel

import io.ktor.client.engine.mock.respond
import ireader.core.source.model.Filter
import ireader.core.source.model.MangaInfo
import ireader.test.withSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tachiyomix.extension.Extension

class FreeWebNovelTest {
    private val site = "https://freewebnovel.com"

    private fun card(slug: String, region: String) = """
        <div class="li-row">
          <div class="pic"><img src="//cdn.example/$slug.png"></div>
          <div class="txt">
            <a href="/novel/$slug" title="$slug">$slug</a>
            <a href="/sort/latest-release/$region-novel">$region</a>
          </div>
        </div>
    """

    @Test
    fun regionUsesTheNativeLatestListingAndItsNextPage() = withSource(::Extension, { request ->
        assertEquals("$site/sort/latest-release/japanese-novel/2", request.url.toString())
        respond("""<div class="ul-list1">${card("hope", "japanese")}</div>
            <a href="/sort/latest-release/japanese-novel/3">Next</a>""")
    }) { source ->
        val filters = source.getFilters()
        filters.filterIsInstance<Filter.Select>().single { it.name == "Region" }.value = 2
        val result = source.getMangaList(filters, 2)
        assertTrue(result.hasNextPage)
        assertEquals("$site/novel/hope", result.mangas.single().key)
        assertEquals("https://cdn.example/hope.png", result.mangas.single().cover)
    }

    @Test
    fun searchKeepsThePageAndFiltersCardsByRegion() = withSource(::Extension, { request ->
        assertEquals("/search", request.url.encodedPath)
        assertEquals("sea & sky", request.url.parameters["keyword"])
        assertEquals("2", request.url.parameters["page"])
        respond("""<div class="ul-list1">
            ${card("sea", "japanese")}${card("sky", "korean")}
        </div>""")
    }) { source ->
        val filters = source.getFilters()
        filters.filterIsInstance<Filter.Title>().single().value = "sea & sky"
        filters.filterIsInstance<Filter.Select>().single { it.name == "Region" }.value = 3
        val result = source.getMangaList(filters, 2)
        assertFalse(result.hasNextPage)
        assertEquals("sky", result.mangas.single().title)
    }

    @Test
    fun chapterPagesAcceptBothAbsoluteAndRelativeLinks() = withSource(::Extension, { request ->
        val page = request.url.parameters["page"]
        val prefix = if (page == "1") "" else site
        respond("""{"totalPage":2,"html":"<li><a href='$prefix/novel/a/$page'>Chapter $page</a></li>"}""")
    }) { source ->
        val chapters = source.getChapterList(MangaInfo(key = "$site/novel/a", title = "A"), emptyList())
        assertEquals(listOf("$site/novel/a/1", "$site/novel/a/2"), chapters.map { it.key })
    }
}
