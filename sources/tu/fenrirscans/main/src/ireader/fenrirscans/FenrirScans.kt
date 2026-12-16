package ireader.fenrirscans

import com.fleeksoft.ksoup.Ksoup
import com.fleeksoft.ksoup.nodes.Document
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.Parameters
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
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import tachiyomix.annotations.AutoSourceId
import tachiyomix.annotations.Extension

private const val SITE = "https://fenrirscans.com"

@Extension
@AutoSourceId(seed = "FenrirScans")
abstract class FenrirScans(deps: Dependencies) : SourceFactory(deps = deps) {
    override val lang: String get() = "tu"
    override val baseUrl: String get() = SITE
    override val id: Long get() = FenrirScansSourceId.ID
    override val name: String get() = "Fenrir Scans"

    override fun getFilters(): FilterList = listOf(Filter.Title())

    override fun getCommands(): CommandList = listOf(
        Command.Detail.Fetch(), Command.Chapter.Fetch(), Command.Content.Fetch()
    )

    private suspend fun html(url: String, supplied: String? = null): String =
        supplied?.takeIf { it.isNotBlank() } ?: client.get(requestBuilder(url)).bodyAsText()

    private suspend fun submit(form: Parameters): String =
        client.submitForm("$SITE/wp-admin/admin-ajax.php", form).bodyAsText()

    override suspend fun getMangaList(sort: Listing?, page: Int): MangasPageInfo {
        val url = if (page <= 1) "$SITE/novel/" else "$SITE/novel/page/$page/"
        return fenrirListing(Ksoup.parse(html(url)))
    }

    override suspend fun getMangaList(filters: FilterList, page: Int): MangasPageInfo {
        val query = filters.findInstance<Filter.Title>()?.value.orEmpty().trim()
        if (query.isEmpty()) return getMangaList(null, page)
        val nonce = fenrirNonce(html("$SITE/novel/"))
        val form = Parameters.build {
            append("action", "filter_novels_archive")
            append("nonce", nonce)
            append("search", query)
            append("genre", "")
            append("type", "")
            append("status", "")
            append("sort", "alphabetical")
            append("order", "asc")
            append("page", page.toString())
        }
        return fenrirSearch(submit(form))
    }

    override suspend fun getMangaDetails(manga: MangaInfo, commands: List<Command<*>>): MangaInfo {
        val body = html(manga.key, commands.findInstance<Command.Detail.Fetch>()?.html)
        return fenrirDetails(manga, Ksoup.parse(body))
    }

    override suspend fun getChapterList(manga: MangaInfo, commands: List<Command<*>>): List<ChapterInfo> {
        val body = html(manga.key, commands.findInstance<Command.Chapter.Fetch>()?.html)
        return fenrirChapters(body) { form -> submit(form) }
    }

    override suspend fun getPageList(chapter: ChapterInfo, commands: List<Command<*>>): List<Page> {
        val body = html(chapter.key, commands.findInstance<Command.Content.Fetch>()?.html)
        return fenrirParagraphs(Ksoup.parse(body)).map { Text(it) }
    }
}

internal fun fenrirListing(doc: Document, hasNext: Boolean = doc.selectFirst("a.next-page") != null): MangasPageInfo {
    val books = doc.select(".novel-card-dark").mapNotNull { card ->
        val link = card.selectFirst(".novel-card-title-dark a[href]") ?: return@mapNotNull null
        val key = link.attr("href")
        if (!key.startsWith("$SITE/novel/") || link.text().isBlank()) return@mapNotNull null
        MangaInfo(
            key = key,
            title = link.text().trim(),
            cover = card.selectFirst(".novel-card-cover-dark img")?.attr("src").orEmpty(),
            genres = card.select(".genre-badge-card-dark").map { it.text() }
        )
    }.distinctBy { it.key }
    return MangasPageInfo(books, hasNext && books.isNotEmpty())
}

internal fun fenrirDetails(manga: MangaInfo, doc: Document): MangaInfo = manga.copy(
    title = doc.selectFirst("h1.novel-title-main")?.text() ?: manga.title,
    author = doc.selectFirst(".novel-author .author-link")?.text() ?: manga.author,
    cover = doc.selectFirst(".novel-cover-large img")?.attr("src") ?: manga.cover,
    description = doc.selectFirst(".description-full")?.text()
        ?: doc.selectFirst(".description-short")?.text() ?: manga.description,
    genres = doc.select(".novel-genres-main .genre-tag-main").map { it.text() }.ifEmpty { manga.genres },
    status = when (doc.selectFirst(".status-badge")?.text()?.trim()) {
        "Tamamlandı" -> MangaInfo.COMPLETED
        "Devam Ediyor" -> MangaInfo.ONGOING
        else -> manga.status
    }
)

internal fun fenrirNonce(html: String): String {
    val nonce = Regex("""\bstarlab_ajax\s*=\s*\{[^}]*?"nonce"\s*:\s*"([a-zA-Z0-9]+)"""")
    return nonce.find(html)?.groupValues?.get(1) ?: error("Fenrir Scans form missing")
}

private fun responseData(response: String): JsonObject {
    val result = Json.parseToJsonElement(response).jsonObject
    check(result["success"]?.jsonPrimitive?.booleanOrNull == true) { "Fenrir Scans request failed" }
    return result.getValue("data").jsonObject
}

internal fun fenrirSearch(response: String): MangasPageInfo {
    val data = responseData(response)
    val page = data.getValue("current_page").jsonPrimitive.intOrNull ?: 1
    val last = data.getValue("max_pages").jsonPrimitive.intOrNull ?: page
    return fenrirListing(Ksoup.parse(data.getValue("html").jsonPrimitive.content), page < last)
}

internal suspend fun fenrirChapters(
    html: String,
    submit: suspend (Parameters) -> String
): List<ChapterInfo> {
    val doc = Ksoup.parse(html)
    val pager = doc.selectFirst(".chapters-pagination-nav[data-novel-id]")
    if (pager == null) {
        return doc.select(".chapters-list a.chapter-title-link[href]").mapNotNull { link ->
            val key = link.attr("href")
            if (!key.startsWith("$SITE/chapter/")) return@mapNotNull null
            ChapterInfo(key = key, name = link.text())
        }.distinctBy { it.key }
    }
    val novelId = pager.attr("data-novel-id")
    val nonce = fenrirNonce(html)
    val chapters = linkedMapOf<String, ChapterInfo>()
    // The detail page previews eight rows. The reader's dropdown returns 200 per
    // request, oldest first, and provides the actual URL for each chapter.
    var page = 1
    do {
        val form = Parameters.build {
            append("action", "get_all_novel_chapters")
            append("nonce", nonce)
            append("novel_id", novelId)
            append("page", page.toString())
        }
        val data = responseData(submit(form))
        check(data.getValue("current_page").jsonPrimitive.intOrNull == page) {
            "Fenrir Scans returned an unexpected chapter page"
        }
        val previousSize = chapters.size
        for (item in data.getValue("chapters").jsonArray) {
            val chapter = item.jsonObject
            val key = chapter.getValue("value").jsonPrimitive.content
            val title = chapter.getValue("text").jsonPrimitive.content.trim()
            if (!key.startsWith("$SITE/chapter/") || title.isEmpty()) continue
            val number = title.removePrefix("Bölüm ").replace(',', '.').toFloatOrNull() ?: -1f
            chapters[key] = ChapterInfo(key = key, name = title, number = number)
        }
        val last = data.getValue("total_pages").jsonPrimitive.intOrNull ?: error("Missing chapter page count")
        check(chapters.size > previousSize || last == 0) { "No new chapters on Fenrir Scans page $page" }
        page++
    } while (page <= last)
    return chapters.values.toList().asReversed()
}

internal fun fenrirParagraphs(doc: Document): List<String> =
    doc.select("#htmlContent > p").map { it.text().trim() }.filter { it.isNotEmpty() }
