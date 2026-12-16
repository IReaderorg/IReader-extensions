package ireader.arnovel

import com.fleeksoft.ksoup.Ksoup
import com.fleeksoft.ksoup.nodes.Document
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.statement.bodyAsText
import io.ktor.http.encodeURLParameter
import ireader.core.source.Dependencies
import ireader.core.source.findInstance
import ireader.core.source.model.ChapterInfo
import ireader.core.source.model.Command
import ireader.core.source.model.Filter
import ireader.core.source.model.FilterList
import ireader.core.source.model.MangaInfo
import ireader.core.source.model.MangasPageInfo
import ireader.madara.Madara
import tachiyomix.annotations.Extension

private const val SITE = "https://ar-no.com"

internal fun arNovelSearchUrl(query: String, page: Int): String {
    val path = if (page == 1) "/" else "/page/$page/"
    return "$SITE$path?s=" + query.trim().encodeURLParameter() + "&post_type=wp-manga"
}

internal fun arNovelSearch(doc: Document): MangasPageInfo {
    val results = doc.select("div.c-tabs-item__content").mapNotNull { item ->
        val link = item.selectFirst(".post-title a[href]") ?: return@mapNotNull null
        val title = link.text().trim()
        val key = link.absUrl("href")
        if (title.isEmpty() || key.isEmpty()) return@mapNotNull null
        val cover = item.selectFirst("img")?.let { it.absUrl("data-src").ifBlank { it.absUrl("src") } }
        MangaInfo(key = key, title = title, cover = cover.orEmpty())
    }
    return MangasPageInfo(results, doc.selectFirst("div.nav-previous > a[href]") != null)
}

@Extension
abstract class ArNovel(deps: Dependencies) : Madara(
    deps,
    key = SITE,
    sourceName = "arnovel",
    sourceId = 65,
    language = "ar",
) {
    override suspend fun getMangaList(filters: FilterList, page: Int): MangasPageInfo {
        val query = filters.findInstance<Filter.Title>()?.value.orEmpty()
        if (query.isBlank()) return super.getMangaList(filters, page)
        val target = arNovelSearchUrl(query, page)
        val html = client.get(target) { headersBuilder() }.bodyAsText()
        return arNovelSearch(Ksoup.parse(html, target))
    }

    override suspend fun getChapterList(
        manga: MangaInfo,
        commands: List<Command<*>>,
    ): List<ChapterInfo> {
        val bookUrl = manga.key.trimEnd('/') + "/"
        val captured = commands.findInstance<Command.Chapter.Fetch>()?.html
        if (!captured.isNullOrBlank()) {
            val chapters = chaptersParse(Ksoup.parse(captured, bookUrl))
            if (chapters.isNotEmpty()) return chapters.reversed()
        }
        // The unexpanded detail page contains no chapter rows.
        val html = client.post(bookUrl + "ajax/chapters/").bodyAsText()
        return chaptersParse(Ksoup.parse(html, bookUrl)).reversed()
    }
}
