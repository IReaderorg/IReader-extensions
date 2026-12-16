package ireader.freewebnovel

import com.fleeksoft.ksoup.Ksoup
import com.fleeksoft.ksoup.nodes.Document
import com.fleeksoft.ksoup.nodes.Element
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.request.headers
import io.ktor.client.request.url
import io.ktor.http.encodeURLParameter
import ireader.core.source.Dependencies
import ireader.core.source.ParsedHttpSource
import ireader.core.source.asJsoup
import ireader.core.source.findInstance
import ireader.core.source.model.ChapterInfo
import ireader.core.source.model.Command
import ireader.core.source.model.CommandList
import ireader.core.source.model.Filter
import ireader.core.source.model.FilterList
import ireader.core.source.model.Listing
import ireader.core.source.model.MangaInfo
import ireader.core.source.model.MangasPageInfo
import kotlinx.coroutines.Dispatchers
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.int
import tachiyomix.annotations.AutoSourceId
import tachiyomix.annotations.Extension
import tachiyomix.annotations.GenerateCommands
import tachiyomix.annotations.GenerateTests
import tachiyomix.annotations.TestExpectations
import tachiyomix.annotations.TestFixture

/**
 * 📚 FreeWebNovel Source
 *
 * Defines its filters explicitly so Region is available in generated clients.
 * Custom fetch logic required due to different selectors per listing type.
 */
@Extension
@AutoSourceId(seed = "FreeWebNovel")
@GenerateCommands(detailFetch = true, chapterFetch = true, contentFetch = true)
@GenerateTests(
    unitTests = true,
    integrationTests = false,
    "status",
    1
)
@TestFixture(
    "https://freewebnovel.com/novel/follow-the-path-of-dao-from-infancy",
    chapterUrl = "https://freewebnovel.com/novel/follow-the-path-of-dao-from-infancy/chapter-1575",
    expectedAuthor = "Ancient Xi",
    expectedTitle = "Follow the path of Dao from infancy"
)
@TestExpectations()
abstract class FreeWebNovel(deps: Dependencies) : ParsedHttpSource(deps) {

    override val name = "FreeWebNovel"
    override val id: Long get() = 4
    override val baseUrl = "https://freewebnovel.com"
    override val lang = "en"

    override fun getFilters(): FilterList = listOf(
        Filter.Title(),
        Filter.Sort("Sort By:", arrayOf("Latest", "Popular", "New Novels")),
        Filter.Select("Region", arrayOf("All", "Chinese", "Japanese", "Korean", "English")),
    )

    override fun getCommands(): CommandList = listOf(
        Command.Detail.Fetch(),
        Command.Chapter.Fetch(),
        Command.Content.Fetch(),
    )

    override fun getListings(): List<Listing> = listOf(PopularListing(), LatestListing(), NewNovelsListing())
    class PopularListing : Listing("Popular")
    class LatestListing : Listing("Latest")
    class NewNovelsListing : Listing("New Novels")

    private val regions = listOf("", "chinese-novel", "japanese-novel", "korean-novel", "english-novel")

    override suspend fun getMangaList(sort: Listing?, page: Int): MangasPageInfo =
        listBooks(sort?.name, "", "", page)

    override suspend fun getMangaList(filters: FilterList, page: Int): MangasPageInfo {
        val sort = filters.findInstance<Filter.Sort>()?.value?.index
        val query = filters.findInstance<Filter.Title>()?.value.orEmpty().trim()
        val region = filters.filterIsInstance<Filter.Select>().firstOrNull { it.name == "Region" }
        return listBooks(
            when (sort) {
                1 -> "Popular"
                2 -> "New Novels"
                else -> "Latest"
            },
            query, regions.getOrNull(region?.value ?: 0).orEmpty(), page
        )
    }

    private suspend fun listBooks(sort: String?, query: String, region: String, page: Int): MangasPageInfo {
        val number = page.coerceAtLeast(1)
        val kind = when (sort) {
            "Popular" -> "most-popular"
            "New Novels" -> "latest-novel"
            else -> "latest-release"
        }
        // Only Latest exposes region endpoints. Other listings and search
        // put the same region URL on each card.
        val regionPath = "/sort/latest-release/$region"
        val nativeRegion = region.isNotBlank() && query.isBlank() && kind == "latest-release"
        val path = if (nativeRegion) regionPath else "/sort/$kind"
        val url = if (query.isNotBlank()) {
            "$baseUrl/search?keyword=${query.encodeURLParameter()}&page=$number"
        } else {
            baseUrl + path + if (number > 1) "/$number" else ""
        }
        val document = client.get(requestBuilder(url)).asJsoup()
        val books = document.select("div.ul-list1 div.li-row").mapNotNull { row ->
            if (region.isNotBlank() && !nativeRegion &&
                row.select("a[href$='$regionPath']").isEmpty()
            ) return@mapNotNull null
            val link = row.selectFirst("div.txt a[href*='/novel/']") ?: return@mapNotNull null
            val title = link.attr("title").ifBlank { link.text() }
            val key = absolute(link.attr("href"))
            if (title.isBlank() || key.isBlank()) return@mapNotNull null
            MangaInfo(key = key, title = title, cover = absolute(row.select("div.pic img").attr("src")))
        }
        val next = if (query.isNotBlank()) "&page=${number + 1}" else "$path/${number + 1}"
        return MangasPageInfo(books, document.select("a[href$='$next']").isNotEmpty())
    }

    private fun absolute(path: String): String = when {
        path.isBlank() -> ""
        path.startsWith("//") -> "https:$path"
        path.startsWith("https://") || path.startsWith("http://") -> path
        else -> "$baseUrl/${path.trimStart('/')}"
    }

    override fun detailParse(document: Document) = MangaInfo(
        title = document.select("div.m-desc h1.tit").text(),
        cover = absolute(document.select("div.m-book1 div.pic img").attr("src")),
        description = document.select("div.inner p").eachText().joinToString("\n"),
        author = document.select("div.right a.a1").attr("title"),
        genres = next(document.select("[title=Genre]")).text().split(",").map { it.trim() },
        key = absolute(document.select("link[rel=canonical]").attr("href").ifBlank {
            document.select("div.cur div.wp a:nth-child(5)").attr("href")
        }),
        status = next(document.select("[title=Status]")).text().handleStatus()
    )

    private fun String.handleStatus(): Long = when {
        equals("OnGoing", ignoreCase = true) || equals("Ongoing", ignoreCase = true) -> MangaInfo.ONGOING
        equals("Complete", ignoreCase = true) || equals("Completed", ignoreCase = true) -> MangaInfo.COMPLETED
        contains("Hiatus", ignoreCase = true) -> MangaInfo.ON_HIATUS
        contains("Cancelled", ignoreCase = true) || contains("Canceled", ignoreCase = true) -> MangaInfo.CANCELLED
        else -> MangaInfo.UNKNOWN
    }

    override fun chaptersRequest(book: MangaInfo) = HttpRequestBuilder().apply {
        url(book.key)
        headers { headers }
    }

    override fun chaptersSelector() = "div.m-newest2 ul.ul-list5 li"

    override fun chapterFromElement(element: Element) = ChapterInfo(
        name = element.select("a").attr("title"),
        key = absolute(element.select("a").attr("href"))
    )

    override suspend fun getChapterList(manga: MangaInfo, commands: List<Command<*>>): List<ChapterInfo> =
        withContext(Dispatchers.Default) {
            val chapters = mutableListOf<ChapterInfo>()
            var page = 1
            var totalPage = 1
            do {
                val response = client.get("${manga.key}?ajax=chapters&page=$page&pageSize=200")
                val json = Json.parseToJsonElement(response.bodyAsText()).jsonObject
                totalPage = json["totalPage"]?.jsonPrimitive?.int ?: 1
                val html = json["html"]?.jsonPrimitive?.content ?: ""
                val doc = Ksoup.parse("<ul>$html</ul>")
                doc.select("li").forEach { element ->
                    val a = element.selectFirst("a[href]") ?: return@forEach
                    if (a.attr("href").isBlank()) return@forEach
                    chapters.add(
                        ChapterInfo(
                            name = a.attr("title").ifBlank { a.text() },
                            key = absolute(a.attr("href"))
                        )
                    )
                }
                page++
            } while (page <= totalPage)
            chapters
        }

    override fun pageContentParse(document: Document): List<String> =
        document.select("div.txt #article h4,div.txt #article p").eachText()

    override fun contentRequest(chapter: ChapterInfo) = HttpRequestBuilder().apply {
        url(chapter.key)
        headers { headers }
    }
}
