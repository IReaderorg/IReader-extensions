package ireader.novebo

import com.fleeksoft.ksoup.Ksoup
import com.fleeksoft.ksoup.nodes.Document
import io.ktor.client.request.get
import io.ktor.http.encodeURLParameter
import ireader.core.source.asJsoup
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
import tachiyomix.annotations.Extension
import tachiyomix.annotations.AutoSourceId
import tachiyomix.annotations.GenerateTests
import tachiyomix.annotations.TestFixture
import tachiyomix.annotations.TestExpectations

@Extension
@AutoSourceId(seed = "Novebo")
@GenerateTests(
    unitTests = true,
    integrationTests = false,
    searchQuery = "ezeli",
    minSearchResults = 1
)
@TestFixture(
    novelUrl = "https://novebo.com/book/ezeli-tutanak",
    chapterUrl = "https://novebo.com/chapter/ezeli-tutanak/denizkizi/bolum-1",
    expectedTitle = "Ezeli Tutanak",
    expectedMinChapters = 10
)
@TestExpectations(
    minLatestNovels = 5,
    minChapters = 10,
    supportsPagination = true,
    requiresLogin = false
)
abstract class Novebo(deps: Dependencies) : SourceFactory(deps = deps) {

    override val lang: String get() = "tu"
    override val baseUrl: String get() = NOVEBO_URL
    override val id: Long get() = NoveboSourceId.ID
    override val name: String get() = "Novebo"

    override fun getFilters(): FilterList = listOf(Filter.Title())

    override fun getCommands(): CommandList = listOf(
        Command.Detail.Fetch(),
        Command.Content.Fetch(),
        Command.Chapter.Fetch(),
    )

    private suspend fun document(url: String, html: String? = null): Document =
        if (!html.isNullOrBlank()) Ksoup.parse(html) else client.get(requestBuilder(url)).asJsoup()

    override suspend fun getMangaList(sort: Listing?, page: Int): MangasPageInfo =
        noveboListing(document(noveboListingUrl(page)))

    override suspend fun getMangaList(filters: FilterList, page: Int): MangasPageInfo {
        val query = filters.findInstance<Filter.Title>()?.value.orEmpty().trim()
        return noveboListing(document(noveboListingUrl(page, query)))
    }

    override suspend fun getMangaDetails(manga: MangaInfo, commands: List<Command<*>>): MangaInfo {
        val doc = document(manga.key, commands.findInstance<Command.Detail.Fetch>()?.html)
        return noveboDetails(manga, doc)
    }

    override suspend fun getChapterList(manga: MangaInfo, commands: List<Command<*>>): List<ChapterInfo> {
        val bookUrl = manga.key.substringBefore('?').trimEnd('/')
        val detail = document(bookUrl, commands.findInstance<Command.Chapter.Fetch>()?.html)
        return noveboChapters(bookUrl, detail) { document(it) }
    }

    override suspend fun getPageList(chapter: ChapterInfo, commands: List<Command<*>>): List<Page> {
        val doc = document(chapter.key, commands.findInstance<Command.Content.Fetch>()?.html)
        return noveboParagraphs(doc).map { Text(it) }
    }
}

private const val NOVEBO_URL = "https://novebo.com"

// Drupal uses zero-based page numbers for both catalogue views.
internal fun noveboListingUrl(page: Int, query: String = ""): String {
    val offset = (page - 1).coerceAtLeast(0)
    return if (query.isBlank()) "$NOVEBO_URL/all-books?page=$offset"
    else "$NOVEBO_URL/search?result=${query.encodeURLParameter()}&page=$offset"
}

private fun String.absoluteUrl(): String = when {
    startsWith("//") -> "https:$this"
    startsWith('/') -> "$NOVEBO_URL$this"
    else -> this
}

internal fun noveboListing(doc: Document): MangasPageInfo {
    val books = doc.select("a[title][href*='/book/']").mapNotNull { link ->
        val title = link.attr("title").trim()
        val key = link.attr("href").absoluteUrl()
        if (title.isBlank() || !key.startsWith("$NOVEBO_URL/book/")) return@mapNotNull null
        MangaInfo(
            key = key,
            title = title,
            cover = link.selectFirst("img")?.attr("src").orEmpty().absoluteUrl()
        )
    }.distinctBy { it.key }
    return MangasPageInfo(books, books.isNotEmpty() && doc.selectFirst("a[rel=next]") != null)
}

internal fun noveboDetails(manga: MangaInfo, doc: Document): MangaInfo = manga.copy(
    title = doc.selectFirst("h1")?.text()?.takeIf { it.isNotBlank() } ?: manga.title,
    author = doc.selectFirst(".author a")?.text() ?: manga.author,
    cover = doc.selectFirst("meta[property=og:image]")?.attr("content").orEmpty()
        .absoluteUrl().ifBlank { manga.cover },
    description = doc.selectFirst("meta[name=description]")?.attr("content") ?: manga.description,
    genres = doc.select(".tags a").map { it.text().removePrefix("#") }.ifEmpty { manga.genres },
    status = when (doc.selectFirst(".book-status")?.text()?.lowercase()) {
        "devam ediyor" -> MangaInfo.ONGOING
        "tamamlandı" -> MangaInfo.COMPLETED
        else -> manga.status
    }
)

internal suspend fun noveboChapters(
    bookUrl: String,
    detail: Document,
    fetch: suspend (String) -> Document
): List<ChapterInfo> {
    val chapters = linkedMapOf<String, ChapterInfo>()
    val prefix = "$NOVEBO_URL/chapter/${bookUrl.substringAfterLast('/')}/"
    var page = 0
    var doc = detail
    while (true) {
        val rows = doc.select(".book-chapters .chapters")
        check(rows.isNotEmpty() || page == 0) { "Missing Novebo chapter page $page" }
        for (row in rows) {
            if (row.selectFirst(".purchasable") != null) continue
            val link = row.selectFirst(".ct a[href]") ?: continue
            val key = link.attr("href").absoluteUrl()
            if (!key.startsWith(prefix)) continue
            val number = row.selectFirst(".cc")?.text().orEmpty().trim()
            val title = link.text().trim()
            val name = if (number.isBlank()) title else "Bölüm $number: $title"
            chapters[key] = ChapterInfo(key = key, name = name, number = number.toFloatOrNull() ?: -1f)
        }
        // The first pager is for comments. The second one advances the chapter index.
        val href = doc.selectFirst(".book-chapters a[rel=next]")?.attr("href") ?: break
        val cursor = href.substringAfter("?page=").replace("%2C", ",", ignoreCase = true)
        check(cursor == "0,${page + 1}") { "Unexpected Novebo chapter pagination on page $page" }
        page++
        doc = fetch("$bookUrl?page=0%2C$page")
    }
    return chapters.values.toList().asReversed()
}

internal fun noveboParagraphs(doc: Document): List<String> {
    // .ec-content is the comments section, not the chapter.
    return doc.select("div.chapter > p, .chapter-content > p, .text-content > p")
        .map { it.text().trim() }
        .filter { it.isNotBlank() }
}
