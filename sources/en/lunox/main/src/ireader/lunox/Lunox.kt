package ireader.lunox

import com.fleeksoft.ksoup.Ksoup
import com.fleeksoft.ksoup.nodes.Document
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
import kotlinx.datetime.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import tachiyomix.annotations.AutoSourceId
import tachiyomix.annotations.Extension
import tachiyomix.annotations.GenerateTests
import tachiyomix.annotations.TestExpectations
import tachiyomix.annotations.TestFixture

private const val SITE = "https://lunoxscans.com"
private const val API = "https://api.lunoxscans.com"
private const val SERIES = "$SITE/series/novels/"
private val sortFields = listOf("latest", "total_views", "created_at")

internal fun lunoxCatalogueUrl(page: Int, query: String = "", sort: Int = 0): String {
    val field = sortFields.getOrElse(sort) { "latest" }
    return "$API/query?page=$page&perPage=24&series_type=Novel&adult=false" +
        "&orderBy=$field&order=desc&query_string=" + query.trim().encodeURLParameter()
}

private fun JsonObject.string(key: String): String =
    (get(key) as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()

private fun JsonObject.int(key: String): Int? = (get(key) as? JsonPrimitive)?.intOrNull

private val JsonObject.rows: List<JsonObject>
    get() = (get("data") as? JsonArray).orEmpty().filterIsInstance<JsonObject>()

private fun JsonObject.hasNext(page: Int): Boolean {
    val meta = get("meta") as? JsonObject ?: return false
    return meta.int("current_page") == page && page < (meta.int("last_page") ?: page)
}

private fun lunoxStatus(value: String): Long = when (value.lowercase()) {
    "ongoing" -> MangaInfo.ONGOING
    "completed" -> MangaInfo.COMPLETED
    "hiatus" -> MangaInfo.ON_HIATUS
    else -> MangaInfo.UNKNOWN
}

internal fun lunoxCatalogue(response: JsonObject, page: Int): MangasPageInfo {
    val books = response.rows.mapNotNull { row ->
        val slug = row.string("series_slug")
        val title = row.string("title")
        if (slug.isBlank() || title.isBlank() || row.string("series_type") != "Novel") return@mapNotNull null
        MangaInfo(
            key = SERIES + slug,
            title = title,
            cover = row.string("thumbnail"),
            description = Ksoup.parse(row.string("description")).text(),
            status = lunoxStatus(row.string("status")),
        )
    }.distinctBy { it.key }
    return MangasPageInfo(books, response.hasNext(page))
}

internal fun lunoxDetails(doc: Document, manga: MangaInfo): MangaInfo {
    val book = doc.select("script[type=application/ld+json]").firstNotNullOfOrNull { script ->
        runCatching { Json.parseToJsonElement(script.data()).jsonObject }.getOrNull()
            ?.takeIf { it.string("@type") == "Book" }
    } ?: return manga
    val genres = (book["genre"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
    val status = doc.select("span").asSequence().map { lunoxStatus(it.text().trim()) }
        .firstOrNull { it != MangaInfo.UNKNOWN }
    return manga.copy(
        title = book.string("name").ifBlank { manga.title },
        author = (book["author"] as? JsonObject)?.string("name").orEmpty().ifBlank { manga.author },
        description = book.string("description").ifBlank { manga.description },
        cover = book.string("image").ifBlank { manga.cover },
        genres = genres.ifEmpty { manga.genres },
        status = status ?: manga.status,
    )
}

internal fun lunoxSeriesId(response: JsonObject, slug: String): Int? =
    response.rows.firstOrNull { it.string("series_slug") == slug }?.int("id")

// The HTML only contains the twelve newest chapters, which can all be paid.
// Page through the public catalogue even when the current page has no free entries.
internal suspend fun lunoxChapters(bookUrl: String, fetch: suspend (Int) -> JsonObject): List<ChapterInfo> {
    val chapters = linkedMapOf<String, ChapterInfo>()
    var page = 1
    while (true) {
        val response = fetch(page)
        val rows = response.rows
        for (row in rows) {
            if (row.int("price") != 0 || (row["public"] as? JsonPrimitive)?.booleanOrNull == false) continue
            val slug = row.string("chapter_slug")
            if (slug.isBlank()) continue
            val key = "$bookUrl/$slug"
            val name = row.string("chapter_name").ifBlank { slug.replace('-', ' ') }
            val title = row.string("chapter_title")
            chapters[key] = ChapterInfo(
                key = key,
                name = if (title.isBlank() || title == name) name else "$name — $title",
                number = ChapterInfo.extractChapterNumber(name),
                dateUpload = runCatching { Instant.parse(row.string("created_at")).toEpochMilliseconds() }
                    .getOrDefault(0L),
            )
        }
        if (rows.isEmpty() || !response.hasNext(page)) break
        page++
    }
    return chapters.values.toList()
}

internal fun lunoxContent(doc: Document): List<String> =
    doc.select("div[data-reader-text] p").map { it.text().trim() }.filter { it.isNotEmpty() }

@Extension
@AutoSourceId(seed = "Lunox")
@GenerateTests(unitTests = true, integrationTests = false, searchQuery = "Contract", minSearchResults = 1)
@TestFixture(
    novelUrl = "https://lunoxscans.com/series/novels/my-mom-got-a-contract-marriage",
    chapterUrl = "https://lunoxscans.com/series/novels/my-mom-got-a-contract-marriage/chapter-1",
    expectedTitle = "My Mom Got a Contract Marriage",
    expectedAuthor = "Siya",
    expectedMinChapters = 32,
)
@TestExpectations(minLatestNovels = 10, minChapters = 32, supportsPagination = true)
abstract class Lunox(deps: Dependencies) : SourceFactory(deps = deps) {
    override val name = "Lunox"
    override val lang = "en"
    override val baseUrl: String get() = SITE

    override fun getFilters(): FilterList = listOf(
        Filter.Title(),
        Filter.Sort("Sort by", arrayOf("Latest", "Most viewed", "Newest")),
    )

    override fun getListings(): List<Listing> = listOf(Latest())
    private class Latest : Listing("Latest")

    override fun getCommands(): CommandList = listOf(Command.Detail.Fetch(), Command.Content.Fetch())

    private suspend fun requestJson(url: String): JsonObject =
        Json.parseToJsonElement(client.get(requestBuilder(url)).bodyAsText()).jsonObject

    private suspend fun document(url: String, captured: String?): Document =
        Ksoup.parse(captured?.takeIf { it.isNotBlank() } ?: client.get(requestBuilder(url)).bodyAsText(), url)

    override suspend fun getMangaList(sort: Listing?, page: Int): MangasPageInfo =
        lunoxCatalogue(requestJson(lunoxCatalogueUrl(page)), page)

    override suspend fun getMangaList(filters: FilterList, page: Int): MangasPageInfo {
        val query = filters.findInstance<Filter.Title>()?.value.orEmpty()
        val sort = filters.findInstance<Filter.Sort>()?.value?.index ?: 0
        return lunoxCatalogue(requestJson(lunoxCatalogueUrl(page, query, sort)), page)
    }

    override suspend fun getMangaDetails(manga: MangaInfo, commands: List<Command<*>>): MangaInfo {
        val captured = commands.findInstance<Command.Detail.Fetch>()?.html
        return lunoxDetails(document(manga.key, captured), manga)
    }

    override suspend fun getChapterList(manga: MangaInfo, commands: List<Command<*>>): List<ChapterInfo> {
        val slug = manga.key.substringAfter(SERIES, "").substringBefore('?').trim('/')
        if (slug.isBlank()) return emptyList()
        val id = lunoxSeriesId(requestJson(lunoxCatalogueUrl(1, slug)), slug) ?: return emptyList()
        return lunoxChapters(SERIES + slug) { page ->
            requestJson("$API/chapter/query?page=$page&perPage=100&query=&order=asc&series_id=$id")
        }
    }

    override suspend fun getPageList(chapter: ChapterInfo, commands: List<Command<*>>): List<Page> {
        val captured = commands.findInstance<Command.Content.Fetch>()?.html
        return lunoxContent(document(chapter.key, captured)).map { Text(it) }
    }
}
