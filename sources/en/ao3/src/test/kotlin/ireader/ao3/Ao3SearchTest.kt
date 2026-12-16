package ireader.ao3

import io.ktor.client.engine.mock.respond
import ireader.core.source.model.ChapterInfo
import ireader.core.source.model.Filter
import ireader.core.source.model.Text
import ireader.test.withSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import tachiyomix.extension.Extension

class Ao3SearchTest {
    @Test
    fun selectFiltersAreMappedByNameIncludingPartialSearches() {
        withSource(::Extension, { request ->
            val query = request.url.parameters
            assertEquals("T", query["work_search[complete]"])
            assertEquals("F", query["work_search[crossover]"])
            assertEquals("1", query["work_search[single_chapter]"])
            assertEquals("10", query["work_search[rating_ids]"])
            assertEquals("A & B", query["work_search[creators]"])
            assertEquals("2", query["page"])
            respond("<ol class='work index group'></ol>")
        }) { source ->
            val filters = source.getFilters()
            filters.filterIsInstance<Filter.Author>().single().value = "A & B"
            val options = mapOf("Completion" to 1, "Crossover" to 2, "Single Chapter" to 1, "Rating" to 2)
            filters.filterIsInstance<Filter.Select>().forEach { it.value = options.getValue(it.name) }
            source.getMangaList(filters.filter { !it.isDefaultValue() }.reversed(), 2)
        }
    }

    @Test
    fun partialGroupsKeepCheckboxIdsAndEncodedTags() = withSource(::Extension, { request ->
        val query = request.url.parameters
        assertEquals(listOf("24", "21"), query.getAll("work_search[category_ids][]"))
        assertEquals("16", query["work_search[archive_warning_ids][]"])
        assertEquals("A & B", query["work_search[fandom_names]"])
        respond("<ol class='work index group'></ol>")
    }) { source ->
        val categories = listOf("Other", "Gen").map { Filter.Check(it).apply { value = true } }
        val warning = Filter.Check("No Archive Warnings Apply").apply { value = true }
        val fandom = Filter.Text("Fandoms").apply { value = " A & B " }
        source.getMangaList(listOf(
            Filter.Group("Categories", categories),
            Filter.Group("Warnings", listOf(warning)),
            Filter.Group("Tags / Text Fields", listOf(fandom)),
        ), 1)
    }

    @Test
    fun chapterRequestDoesNotLoadTheWholeWork() {
        withSource(::Extension, { request ->
            assertEquals("/works/1/chapters/22", request.url.encodedPath)
            assertFalse("view_full_work" in request.url.parameters.names())
            respond("""<div id="chapters"><div class="userstuff module"><p>Second chapter</p></div></div>""")
        }) { source ->
            val chapter = ChapterInfo(key = "works/1/chapters/22", name = "Two")
            val pages = source.getPageList(chapter, emptyList())
            assertEquals(listOf(Text("Second chapter")), pages)
        }
    }
}
