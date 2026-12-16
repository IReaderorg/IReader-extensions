package ireader.brightnovels

import com.fleeksoft.ksoup.Ksoup
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.encodeURLParameter
import ireader.core.source.Dependencies
import ireader.core.source.SourceFactory
import ireader.core.source.findInstance
import ireader.core.source.model.ChapterInfo
import ireader.core.source.model.Command
import ireader.core.source.model.CommandList
import ireader.core.source.model.Filter
import ireader.core.source.model.FilterList
import ireader.core.source.model.Listing
import ireader.core.source.model.MangaInfo
import ireader.core.source.model.MangasPageInfo
import ireader.core.source.model.Page
import ireader.core.source.model.Text
import kotlinx.serialization.json.*
import tachiyomix.annotations.AutoSourceId
import tachiyomix.annotations.Extension

@Extension
@AutoSourceId(seed = "BrightNovels")
abstract class BrightNovels(deps: Dependencies) : SourceFactory(deps) {
    override val name = "Bright Novels"
    override val lang = "en"
    override val baseUrl = "https://brightnovels.com"

    override fun getFilters(): FilterList = listOf(Filter.Title())
    override fun getListings(): List<Listing> = listOf(Series())
    private class Series : Listing("Series")
    override fun getCommands(): CommandList = listOf(Command.Detail.Fetch(), Command.Content.Fetch())

    private suspend fun fetch(url: String): String = client.get(requestBuilder(url)).bodyAsText()

    // Public Inertia pages carry their initial state in an HTML-escaped attribute.
    private fun props(html: String): JsonObject {
        val page = Ksoup.parse(html).selectFirst("#app[data-page]")?.attr("data-page")
        require(!page.isNullOrBlank()) { "Bright Novels did not return a reader page" }
        return Json.parseToJsonElement(page).jsonObject.getValue("props").jsonObject
    }

    override suspend fun getMangaList(sort: Listing?, page: Int): MangasPageInfo =
        getMangaList(emptyList(), page)

    override suspend fun getMangaList(filters: FilterList, page: Int): MangasPageInfo {
        val title = filters.findInstance<Filter.Title>()?.value.orEmpty().trim()
        val search = if (title.isBlank()) "" else "&search=${title.encodeURLParameter()}"
        val list = props(fetch("$baseUrl/series?page=$page$search")).getValue("seriesList").jsonObject
        // Zero means there are no publicly readable chapters yet. The series
        // may still show premium preview entries on its detail page.
        val books = list.getValue("data").jsonArray.mapNotNull { row ->
            val book = row.jsonObject
            if (book["chapters_count"]?.jsonPrimitive?.intOrNull == 0) null else parseBook(book)
        }
        return MangasPageInfo(books, list.string("next_page_url").isNotBlank())
    }

    private fun parseBook(book: JsonObject): MangaInfo? {
        val slug = book.string("slug").takeIf { it.isNotBlank() } ?: return null
        val title = book.string("title").takeIf { it.isNotBlank() } ?: return null
        val cover = (book["cover"] as? JsonObject)?.string("url").orEmpty()
        return MangaInfo(
            key = "$baseUrl/series/$slug",
            title = title,
            cover = if (cover.startsWith("/")) "$baseUrl$cover" else cover,
            description = Ksoup.parse(book.string("description")).text(),
            genres = (book["genres"] as? JsonArray).orEmpty().map { it.jsonObject.string("name") },
            status = when (book.string("story_state")) {
                "ongoing" -> MangaInfo.ONGOING
                "completed" -> MangaInfo.COMPLETED
                "hiatus" -> MangaInfo.ON_HIATUS
                else -> MangaInfo.UNKNOWN
            }
        )
    }

    override suspend fun getMangaDetails(manga: MangaInfo, commands: List<Command<*>>): MangaInfo {
        val html = commands.findInstance<Command.Detail.Fetch>()?.html?.takeIf { it.isNotBlank() }
            ?: fetch(manga.key)
        return parseBook(props(html).getValue("series").jsonObject) ?: manga
    }

    override suspend fun getChapterList(manga: MangaInfo, commands: List<Command<*>>): List<ChapterInfo> {
        // The embedded detail list is a preview and includes premium entries.
        val url = manga.key.trimEnd('/')
        val result = Json.parseToJsonElement(fetch("$url/chapters/free")).jsonObject
        return result.getValue("chapters").jsonArray.mapNotNull { row ->
            val chapter = row.jsonObject
            if (chapter["is_premium"]?.jsonPrimitive?.booleanOrNull == true) return@mapNotNull null
            val slug = chapter.string("slug").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            ChapterInfo(
                key = "$url/$slug",
                name = chapter.string("name").ifBlank { chapter.string("title").ifBlank { "Chapter $slug" } },
                number = chapter.string("number").toFloatOrNull() ?: -1f,
            )
        }.distinctBy { it.key }.reversed()
    }

    override suspend fun getPageList(chapter: ChapterInfo, commands: List<Command<*>>): List<Page> {
        val html = commands.findInstance<Command.Content.Fetch>()?.html?.takeIf { it.isNotBlank() }
            ?: fetch(chapter.key)
        val page = props(html)
        if (page["isUnlocked"]?.jsonPrimitive?.booleanOrNull == false) return emptyList()
        val content = page.getValue("chapter").jsonObject.string("content")
        val document = Ksoup.parse(content)
        return document.select("p, h1, h2, h3, li").eachText()
            .ifEmpty { document.body().wholeText().lines() }
            .filter { it.isNotBlank() }.map(::Text)
    }

    private fun JsonObject.string(name: String) = this[name]?.jsonPrimitive?.contentOrNull.orEmpty()
}
