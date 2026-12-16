package ireader.wattpad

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
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import tachiyomix.annotations.AutoSourceId
import tachiyomix.annotations.Extension

@Extension
@AutoSourceId(seed = "Wattpad")
abstract class Wattpad(deps: Dependencies) : SourceFactory(deps) {
    override val name = "Wattpad"
    override val lang = "en"
    override val baseUrl = "https://www.wattpad.com"

    private val fields = "id,title,description,cover,url,user,completed,mature,tags,paidModel"
    private val storyKey = Regex("""https://www\.wattpad\.com/story/(\d+)(?:-[^/?#]*)?""")
    private val partKey = Regex("""https://www\.wattpad\.com/(\d+)(?:-[^/?#]*)?""")

    private class Stories : Listing("Stories")

    override fun getListings(): List<Listing> = listOf(Stories())
    override fun getFilters(): FilterList = listOf(Filter.Title())
    override fun getCommands(): CommandList = emptyList()

    private fun JsonObject.str(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
    private fun JsonObject.rows(key: String) = (get(key) as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
    private fun JsonObject.isPublic() = str("paidModel").isBlank() &&
        listOf("paid", "locked", "isPaid", "isLocked", "mature").none { str(it) in listOf("true", "1") }

    private suspend fun getJson(url: String): JsonObject =
        Json.parseToJsonElement(client.get(requestBuilder(url)).bodyAsText()).jsonObject

    private fun JsonObject.book(): MangaInfo? {
        val id = str("id").toLongOrNull()?.takeIf { it > 0 } ?: return null
        val title = str("title").ifEmpty { return null }
        if (!isPublic()) return null
        val url = str("url").takeIf { storyKey.matchEntire(it)?.groupValues?.get(1) == id.toString() }
        return MangaInfo(
            key = url ?: "$baseUrl/story/$id",
            title = title,
            author = (get("user") as? JsonObject)?.str("name").orEmpty(),
            description = str("description"),
            cover = str("cover"),
            genres = (get("tags") as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull },
            status = when (str("completed")) {
                "true" -> MangaInfo.COMPLETED
                "false" -> MangaInfo.ONGOING
                else -> MangaInfo.UNKNOWN
            },
        )
    }

    override suspend fun getMangaList(sort: Listing?, page: Int) = stories("", page)

    override suspend fun getMangaList(filters: FilterList, page: Int): MangasPageInfo =
        stories(filters.findInstance<Filter.Title>()?.value.orEmpty().trim(), page)

    private suspend fun stories(query: String, page: Int): MangasPageInfo {
        val offset = (page.coerceAtLeast(1) - 1) * 20L
        val search = if (query.isBlank()) "" else "&query=${query.encodeURLParameter()}"
        val response = getJson("$baseUrl/v4/stories?limit=20&offset=$offset&fields=stories($fields),nextUrl$search")
        val books = response.rows("stories").mapNotNull { it.book() }.distinctBy { it.key }
        return MangasPageInfo(books, response.str("nextUrl").isNotBlank())
    }

    private suspend fun details(manga: MangaInfo): JsonObject {
        val id = requireNotNull(storyKey.matchEntire(manga.key)?.groupValues?.get(1)) { "Invalid Wattpad story" }
        return getJson("$baseUrl/api/v3/stories/$id?fields=$fields,parts(id,title,url,paid,locked,isPaid,isLocked)")
    }

    override suspend fun getMangaDetails(manga: MangaInfo, commands: List<Command<*>>): MangaInfo =
        details(manga).book()?.copy(key = manga.key) ?: manga

    override suspend fun getChapterList(manga: MangaInfo, commands: List<Command<*>>): List<ChapterInfo> {
        val story = details(manga)
        if (!story.isPublic()) return emptyList()
        return story.rows("parts").mapIndexedNotNull { index, part ->
            if (!part.isPublic()) return@mapIndexedNotNull null
            val url = part.str("url")
            val id = partKey.matchEntire(url)?.groupValues?.get(1) ?: return@mapIndexedNotNull null
            if (id != part.str("id")) return@mapIndexedNotNull null
            ChapterInfo(
                key = url,
                name = part.str("title").ifBlank { "Part ${index + 1}" },
                number = (index + 1).toFloat(),
            )
        }.distinctBy { it.key }
    }

    override suspend fun getPageList(chapter: ChapterInfo, commands: List<Command<*>>): List<Page> {
        if (!partKey.matches(chapter.key)) return emptyList()
        val document = Ksoup.parse(client.get(requestBuilder(chapter.key)).bodyAsText())
        // Use the same public reading panel as a visitor. Never include a sign-in prompt or comments.
        return document.select("article.story-part .part-content .panel-reading p[data-p-id]")
            .mapNotNull { it.text().trim().takeIf(String::isNotEmpty)?.let(::Text) }
    }
}
