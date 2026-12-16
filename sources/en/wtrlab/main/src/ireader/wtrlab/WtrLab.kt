package ireader.wtrlab

import com.fleeksoft.ksoup.Ksoup
import com.fleeksoft.ksoup.nodes.Document
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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

private const val SITE = "https://wtr-lab.com"
private const val BOOKS = "$SITE/en/novel/"
private const val PAGE_SIZE = 10

private fun JsonObject.string(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
private fun JsonObject.int(key: String) = (get(key) as? JsonPrimitive)?.intOrNull
private fun JsonObject.rows(key: String) = (get(key) as? JsonArray).orEmpty().filterIsInstance<JsonObject>()

private fun Document.pageProps(): JsonObject {
    val data = selectFirst("script#__NEXT_DATA__")?.data() ?: error("WTR-LAB page data is missing")
    return Json.parseToJsonElement(data).jsonObject.getValue("props").jsonObject.getValue("pageProps").jsonObject
}

private fun wtrBook(row: JsonObject): MangaInfo? {
    val rawId = row.int("raw_id") ?: return null
    val slug = row.string("slug")
    val data = row["data"] as? JsonObject ?: return null
    val title = data.string("title")
    if (slug.isEmpty() || title.isEmpty()) return null
    return MangaInfo(
        key = "$BOOKS$rawId/$slug",
        title = title,
        author = data.string("author").ifBlank { row.string("author") },
        description = data.string("description"),
        cover = data.string("image"),
        status = when (row.int("status")) {
            0 -> MangaInfo.ONGOING
            1 -> MangaInfo.COMPLETED
            else -> MangaInfo.UNKNOWN
        },
    )
}

internal fun wtrCatalogue(doc: Document, page: Int): MangasPageInfo {
    val props = doc.pageProps()
    val books = props.rows("series").mapNotNull(::wtrBook)
    val more = books.isNotEmpty() && page * PAGE_SIZE < (props.int("count") ?: 0)
    return MangasPageInfo(books, more)
}

// The search box uses a single result set. The novel list ignores search parameters.
internal fun wtrSearch(response: JsonObject): MangasPageInfo =
    MangasPageInfo(response.rows("data").mapNotNull(::wtrBook), false)

internal fun wtrDetails(doc: Document, manga: MangaInfo): MangaInfo {
    val series = doc.pageProps()["serie"] as? JsonObject ?: return manga
    val details = series["serie_data"] as? JsonObject ?: return manga
    val book = wtrBook(details) ?: return manga
    val genres = doc.select("a[href*='/novel-list?genre=']").map { it.text().trim() }.distinct()
    return book.copy(key = manga.key, genres = genres)
}

internal fun wtrChapters(bookUrl: String, response: JsonObject): List<ChapterInfo> =
    response.rows("chapters").mapNotNull { row ->
        if ((row["locked"] as? JsonPrimitive)?.booleanOrNull != false) return@mapNotNull null
        val order = row.int("order") ?: return@mapNotNull null
        // The AI preview stops at chapter ten. WTR-LAB links guests to Web Translation.
        ChapterInfo(
            key = "$bookUrl/chapter-$order?service=web",
            name = row.string("title").ifBlank { "Chapter $order" },
            number = order.toFloat(),
        )
    }.distinctBy { it.key }.sortedBy { it.number }

// The web reader preloads other chapters in the same document.
private fun chapterSelector(order: Int) = "#chapter-$order .chapter-body[data-chapter-id] .wtr-line[data-line]"

internal fun wtrContent(doc: Document, order: Int): List<String> =
    doc.select(chapterSelector(order)).map { it.text().trim() }.filter { it.isNotEmpty() }

@Extension
@AutoSourceId(seed = "WtrLab")
@GenerateTests(unitTests = true, integrationTests = false, searchQuery = "Beast Taming", minSearchResults = 1)
@TestFixture(
    novelUrl = "https://wtr-lab.com/en/novel/125712/beast-taming-loach-im-deducing-an-ancient-dragon",
    chapterUrl = "https://wtr-lab.com/en/novel/125712/beast-taming-loach-im-deducing-an-ancient-dragon/chapter-11?service=web",
    expectedTitle = "Beast Taming: Loach? I'm Deducing an Ancient Dragon",
    expectedAuthor = "Meng Ru Ji",
    expectedMinChapters = 50,
)
@TestExpectations(minLatestNovels = 10, minChapters = 50, supportsPagination = true)
abstract class WtrLab(deps: Dependencies) : SourceFactory(deps = deps) {
    override val name = "WTRLab"
    override val lang = "en"
    override val baseUrl: String get() = SITE

    private val browser by lazy { deps.httpClients.browser }
    private val readerLock = Mutex()

    override fun getFilters(): FilterList = listOf(Filter.Title())
    override fun getListings(): List<Listing> = listOf(Latest())
    private class Latest : Listing("Latest")

    override fun getCommands(): CommandList = listOf(Command.Detail.Fetch(), Command.Content.Fetch())

    override suspend fun getMangaList(sort: Listing?, page: Int): MangasPageInfo {
        val html = client.get(requestBuilder("$SITE/en/novel-list?page=$page")).bodyAsText()
        return wtrCatalogue(Ksoup.parse(html), page)
    }

    override suspend fun getMangaList(filters: FilterList, page: Int): MangasPageInfo {
        val query = filters.findInstance<Filter.Title>()?.value.orEmpty().trim()
        if (query.isEmpty()) return getMangaList(null, page)
        if (page > 1) return MangasPageInfo(emptyList(), false)
        val request = requestBuilder("$SITE/api/search") {
            append("Origin", SITE)
            append("Referer", "$SITE/en/novel-list")
        }.apply {
            contentType(ContentType.Application.Json)
            setBody(JsonObject(mapOf("text" to JsonPrimitive(query))).toString())
        }
        return wtrSearch(Json.parseToJsonElement(client.post(request).bodyAsText()).jsonObject)
    }

    override suspend fun getMangaDetails(manga: MangaInfo, commands: List<Command<*>>): MangaInfo {
        val html = commands.findInstance<Command.Detail.Fetch>()?.html?.takeIf { it.isNotBlank() }
            ?: client.get(requestBuilder(manga.key)).bodyAsText()
        return wtrDetails(Ksoup.parse(html, manga.key), manga)
    }

    override suspend fun getChapterList(manga: MangaInfo, commands: List<Command<*>>): List<ChapterInfo> {
        val url = manga.key.substringBefore('?').trimEnd('/')
        val rawId = url.substringAfter(BOOKS, "").substringBefore('/').toIntOrNull() ?: return emptyList()
        val json = client.get(requestBuilder("$SITE/api/chapters/$rawId")).bodyAsText()
        return wtrChapters(url, Json.parseToJsonElement(json).jsonObject)
    }

    override suspend fun getPageList(chapter: ChapterInfo, commands: List<Command<*>>): List<Page> {
        val url = chapter.key.substringBefore('?')
        require(url.startsWith(BOOKS)) { "Invalid WTR-LAB chapter URL" }
        val order = url.substringAfterLast("/chapter-").toInt()
        val captured = commands.findInstance<Command.Content.Fetch>()?.html
        val html = captured?.takeIf { it.isNotBlank() } ?: readerLock.withLock {
            check(browser.isAvailable()) { "WTR-LAB requires a JavaScript-enabled WebView" }
            browser.fetch("$url?service=web", selector = chapterSelector(order)).responseBody
        }
        val lines = wtrContent(Ksoup.parse(html), order)
        check(lines.isNotEmpty()) { "Open the chapter in WebView and fetch it after Web Translation loads" }
        return lines.map { Text(it) }
    }
}
