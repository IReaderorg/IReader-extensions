package ireader.novelokur

import com.fleeksoft.ksoup.Ksoup
import com.fleeksoft.ksoup.nodes.Document
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.Parameters
import io.ktor.http.encodeURLParameter
import ireader.core.source.Dependencies
import ireader.core.source.SourceFactory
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
import ireader.core.source.model.Page
import ireader.core.source.model.Text
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import tachiyomix.annotations.AutoSourceId
import tachiyomix.annotations.Extension

private const val SITE = "https://novelokur.com.tr"

@Extension
@AutoSourceId(seed = "NovelOkur")
abstract class NovelOkur(deps: Dependencies) : SourceFactory(deps = deps) {
    override val lang: String get() = "tu"
    override val baseUrl: String get() = SITE
    override val id: Long get() = NovelOkurSourceId.ID
    override val name: String get() = "Novel Okur"

    override fun getFilters(): FilterList = listOf(Filter.Title())

    override fun getCommands(): CommandList = listOf(
        Command.Detail.Fetch(), Command.Chapter.Fetch(), Command.Content.Fetch()
    )

    override suspend fun getMangaList(sort: Listing?, page: Int): MangasPageInfo =
        archive("", page)

    override suspend fun getMangaList(filters: FilterList, page: Int): MangasPageInfo =
        archive(filters.findInstance<Filter.Title>()?.value.orEmpty().trim(), page)

    private suspend fun archive(query: String, page: Int): MangasPageInfo {
        val url = "$SITE/novel/" + if (query.isEmpty()) "" else "?search=${query.encodeURLParameter()}"
        val html = client.get(requestBuilder(url)).bodyAsText()
        if (page == 1) return novelOkurListing(Ksoup.parse(html))

        // /novel/page/2/ repeats the first grid. The site's infinite scroll uses this form.
        val form = Parameters.build {
            append("action", "load_more_novels")
            append("page", page.toString())
            append("status", "")
            append("language", "")
            append("orderby", "name")
            append("genre", "")
            append("search", query)
            append("nonce", novelOkurNonce(html))
        }
        val result = client.submitForm("$SITE/wp-admin/admin-ajax.php", form).bodyAsText()
        return novelOkurNextPage(result)
    }

    private suspend fun document(url: String, html: String?): Document =
        if (!html.isNullOrBlank()) Ksoup.parse(html) else client.get(requestBuilder(url)).asJsoup()

    override suspend fun getMangaDetails(manga: MangaInfo, commands: List<Command<*>>): MangaInfo =
        novelOkurDetails(manga, document(manga.key, commands.findInstance<Command.Detail.Fetch>()?.html))

    override suspend fun getChapterList(manga: MangaInfo, commands: List<Command<*>>): List<ChapterInfo> =
        novelOkurChapters(document(manga.key, commands.findInstance<Command.Chapter.Fetch>()?.html))

    override suspend fun getPageList(chapter: ChapterInfo, commands: List<Command<*>>): List<Page> =
        novelOkurParagraphs(document(chapter.key, commands.findInstance<Command.Content.Fetch>()?.html))
            .map { Text(it) }
}

internal fun novelOkurNonce(html: String): String {
    val nonce = Regex("""formData\.append\(\s*['"]nonce['"]\s*,\s*['"]([a-zA-Z0-9]+)['"]""")
    return nonce.find(html)?.groupValues?.get(1) ?: error("Novel Okur archive form missing")
}

internal fun novelOkurNextPage(json: String): MangasPageInfo {
    val result = Json.parseToJsonElement(json).jsonObject
    check(result["success"]?.jsonPrimitive?.booleanOrNull == true) { "Novel Okur archive request failed" }
    val data = result.getValue("data").jsonObject
    val page = data.getValue("current_page").jsonPrimitive.intOrNull ?: 1
    val last = data.getValue("max_pages").jsonPrimitive.intOrNull ?: page
    return novelOkurListing(Ksoup.parse(data.getValue("html").jsonPrimitive.content), page < last)
}

internal fun novelOkurListing(
    doc: Document,
    hasNext: Boolean = (doc.selectFirst("#novel-grid")?.attr("data-max-pages")?.toIntOrNull() ?: 1) > 1
): MangasPageInfo {
    val books = doc.select("a.novel-card-horizontal[href]").mapNotNull { card ->
        val key = card.attr("href")
        val title = card.selectFirst(".title")?.text().orEmpty().trim()
        if (!key.startsWith("$SITE/novel/") || title.isEmpty()) return@mapNotNull null
        MangaInfo(
            key = key,
            title = title,
            cover = card.selectFirst(".cover img")?.attr("src").orEmpty(),
            genres = card.select(".tags .tag").map { it.text() },
            description = card.selectFirst(".description")?.text().orEmpty(),
            status = when (card.selectFirst(".status-badge")?.text()?.trim()) {
                "Tamamlandı" -> MangaInfo.COMPLETED
                "Devam Ediyor" -> MangaInfo.ONGOING
                else -> MangaInfo.UNKNOWN
            }
        )
    }.distinctBy { it.key }
    return MangasPageInfo(books, books.isNotEmpty() && hasNext)
}

internal fun novelOkurDetails(book: MangaInfo, doc: Document): MangaInfo = book.copy(
    title = doc.selectFirst("h1.novel-title")?.text() ?: book.title,
    cover = doc.selectFirst(".novel-cover img")?.attr("src") ?: book.cover,
    author = doc.selectFirst(".novel-info .author-name")?.text() ?: book.author,
    description = doc.selectFirst("#novelSynopsis")?.text() ?: book.description,
    genres = doc.select(".novel-tags a").map { it.text() }.ifEmpty { book.genres }
)

private val chapterNumber = Regex("""^Bölüm\s+(\d+(?:[.,]\d+)?)""", RegexOption.IGNORE_CASE)

internal fun novelOkurChapters(doc: Document): List<ChapterInfo> =
    doc.select(".chapter-list a.chapter-item[href]").mapNotNull { link ->
        val key = link.attr("href")
        if (link.hasClass("locked") || !key.startsWith("$SITE/chapter/")) return@mapNotNull null
        val title = link.selectFirst(".chapter-title")?.text()?.trim().orEmpty()
        if (title.isEmpty()) return@mapNotNull null
        val number = chapterNumber.find(title)?.groupValues?.get(1)?.replace(',', '.')?.toFloatOrNull()
        ChapterInfo(key = key, name = title, number = number ?: -1f)
    }.distinctBy { it.key }

internal fun novelOkurParagraphs(doc: Document): List<String> =
    doc.select("article#chapterContent > p").map { it.text().trim() }.filter { it.isNotEmpty() }
