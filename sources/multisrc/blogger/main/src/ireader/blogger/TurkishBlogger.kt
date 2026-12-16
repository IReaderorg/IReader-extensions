package ireader.blogger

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
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Both blogs use the Seri label for books and a separate Bölüm label for chapters. */
abstract class TurkishBlogger(
    deps: Dependencies,
    private val blogId: String,
    override val baseUrl: String,
    override val name: String,
) : SourceFactory(deps = deps) {
    override val lang: String get() = "tu"

    override fun getFilters(): FilterList = listOf(Filter.Title())

    override fun getCommands(): CommandList = listOf(Command.Content.Fetch())

    private suspend fun fetch(url: String) = client.get(requestBuilder(url)).bodyAsText()

    private suspend fun catalogue() = bloggerSeries(blogId, baseUrl, ::fetch)

    override suspend fun getMangaList(sort: Listing?, page: Int): MangasPageInfo =
        getMangaList(emptyList(), page)

    override suspend fun getMangaList(filters: FilterList, page: Int): MangasPageInfo {
        if (page > 1) return MangasPageInfo(emptyList(), false)
        val query = filters.findInstance<Filter.Title>()?.value.orEmpty().searchKey()
        val books = catalogue().map { it.book }.filter { query in it.title.searchKey() }
        return MangasPageInfo(books, false)
    }

    private suspend fun seriesFor(manga: MangaInfo): BloggerSeries? {
        val key = manga.key.substringBefore('?').substringBefore('#').replaceFirst("http://", "https://")
        return catalogue().firstOrNull { it.book.key == key }
    }

    override suspend fun getMangaDetails(manga: MangaInfo, commands: List<Command<*>>): MangaInfo =
        seriesFor(manga)?.book ?: manga

    override suspend fun getChapterList(manga: MangaInfo, commands: List<Command<*>>): List<ChapterInfo> {
        val label = seriesFor(manga)?.label ?: error("Series not found on $name")
        return bloggerChapters(blogId, baseUrl, label, ::fetch)
    }

    override suspend fun getPageList(chapter: ChapterInfo, commands: List<Command<*>>): List<Page> {
        // The feed contains a short teaser. Fetch the full chapter from its public post.
        val html = commands.findInstance<Command.Content.Fetch>()?.html?.takeIf { it.isNotBlank() }
            ?: fetch(chapter.key)
        return bloggerParagraphs(html).map { Text(it) }
    }
}

internal data class BloggerSeries(val book: MangaInfo, val label: String)

private fun String.searchKey() = filter { it.isLetterOrDigit() }.lowercase()

private fun JsonObject.text(key: String) = this[key]?.jsonObject?.get("\$t")?.jsonPrimitive?.content.orEmpty()

private fun JsonObject.articleUrl(site: String): String? =
    this["link"]?.jsonArray?.map { it.jsonObject }
        ?.firstOrNull { it["rel"]?.jsonPrimitive?.content == "alternate" }
        ?.get("href")?.jsonPrimitive?.content?.replaceFirst("http://", "https://")
        ?.takeIf { it.startsWith("$site/") }

private suspend fun <T> bloggerEntries(
    url: String,
    fetch: suspend (String) -> String,
    parse: (JsonObject) -> T?
): List<T> {
    val entries = mutableListOf<T>()
    var start = 1
    do {
        val result = fetch("$url&max-results=150&start-index=$start")
        val feed = Json.parseToJsonElement(result).jsonObject.getValue("feed").jsonObject
        val total = feed.text("openSearch\$totalResults").toInt()
        check(feed.text("openSearch\$startIndex").toInt() == start) { "Unexpected Blogger index" }
        val rows = feed["entry"]?.jsonArray.orEmpty()
        check(rows.isNotEmpty() || total == 0) { "Missing Blogger entries at $start" }
        rows.mapNotNullTo(entries) { parse(it.jsonObject) }
        // The API can return fewer rows than itemsPerPage while still advertising
        // the full page size in its next link. Advancing by that link skips chapters.
        start += rows.size
    } while (start <= total)
    return entries
}

internal suspend fun bloggerSeries(
    blogId: String,
    site: String,
    fetch: suspend (String) -> String
): List<BloggerSeries> {
    val url = "https://www.blogger.com/feeds/$blogId/posts/default/-/Seri?alt=json"
    return bloggerEntries(url, fetch) { entry ->
        val key = entry.articleUrl(site) ?: return@bloggerEntries null
        val title = entry.text("title").trim().removeSuffix(" - Tanıtım")
        if (title.isBlank()) return@bloggerEntries null
        val categories = entry["category"]?.jsonArray.orEmpty().mapNotNull {
            it.jsonObject["term"]?.jsonPrimitive?.content
        }
        // The King’s Avatar, for example, is filed under "The Kings Avatar".
        val label = categories.firstOrNull { it.searchKey() == title.searchKey() } ?: title
        val doc = Ksoup.parse(entry.text("content").ifBlank { entry.text("summary") })
        val book = MangaInfo(
            key = key,
            title = title,
            cover = doc.selectFirst("img[src]")?.attr("src")
                ?: entry["media\$thumbnail"]?.jsonObject?.get("url")?.jsonPrimitive?.content.orEmpty(),
            description = doc.selectFirst("#syn_bod")?.text() ?: doc.text(),
            author = doc.selectFirst("#tauther")?.text().orEmpty(),
            genres = categories - setOf(label, "Seri", "Novel", "Series", "Tamamlandı", "Devam Ediyor"),
            status = when {
                "Tamamlandı" in categories -> MangaInfo.COMPLETED
                "Devam Ediyor" in categories -> MangaInfo.ONGOING
                else -> MangaInfo.UNKNOWN
            }
        )
        BloggerSeries(book, label)
    }
}

private val chapterNumber = Regex("""Bölüm\s+(\d+(?:[.,]\d+)?)""", RegexOption.IGNORE_CASE)

internal suspend fun bloggerChapters(
    blogId: String,
    site: String,
    label: String,
    fetch: suspend (String) -> String
): List<ChapterInfo> {
    val url = "https://www.blogger.com/feeds/$blogId/posts/summary/-/${label.encodeURLParameter()}/" +
        "B%C3%B6l%C3%BCm?alt=json&orderby=published"
    return bloggerEntries(url, fetch) { entry ->
        val key = entry.articleUrl(site) ?: return@bloggerEntries null
        val title = entry.text("title").trim()
        if (title.isEmpty()) return@bloggerEntries null
        val number = chapterNumber.find(title)?.groupValues?.get(1)?.replace(',', '.')?.toFloatOrNull()
        ChapterInfo(key = key, name = title, number = number ?: -1f)
    }.distinctBy { it.key }
}

internal fun bloggerParagraphs(html: String): List<String> {
    val chapter = Ksoup.parse(html).selectFirst("#ceviri") ?: return emptyList()
    chapter.select("script, style, ins, select").remove()
    return chapter.wholeText().lines().map { it.trim() }.filter { it.isNotEmpty() }
}
