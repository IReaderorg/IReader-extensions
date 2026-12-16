package ireader.madara

import com.fleeksoft.ksoup.Ksoup
import com.fleeksoft.ksoup.nodes.Document
import io.ktor.client.request.get
import io.ktor.http.encodeURLParameter
import ireader.core.source.Dependencies
import ireader.core.source.asJsoup
import ireader.core.source.findInstance
import ireader.core.source.model.ChapterInfo
import ireader.core.source.model.Command
import ireader.core.source.model.Filter
import ireader.core.source.model.FilterList
import ireader.core.source.model.Listing
import ireader.core.source.model.MangaInfo
import ireader.core.source.model.MangasPageInfo
import ireader.core.source.model.Page
import ireader.core.source.model.Text

/** Madara sites with paginated archives and public text chapters. */
abstract class MadaraNovelArchive(
    deps: Dependencies,
    id: Long,
    site: String,
    name: String,
    lang: String,
    private val archive: String,
    private val paragraphs: String,
) : Madara(deps, id, site, name, lang) {
    override fun getFilters(): FilterList = listOf(Filter.Title())

    override suspend fun getMangaList(sort: Listing?, page: Int): MangasPageInfo =
        getMangaList(emptyList(), page)

    override suspend fun getMangaList(filters: FilterList, page: Int): MangasPageInfo {
        val query = filters.findInstance<Filter.Title>()?.value.orEmpty().trim()
        val url = madaraArchiveUrl(baseUrl, archive, query, page)
        return madaraArchiveListing(baseUrl, archive, client.get(requestBuilder(url)).asJsoup())
    }

    override fun detailParse(document: Document, manga: MangaInfo): MangaInfo {
        document.select(".wp-biographia-container-around, .code-block, ul[id^=lcp_], a[href*=capitulo-]").remove()
        val info = super.detailParse(document, manga)
        val summary = document.selectFirst(".description-summary .summary__content")
        return info.copy(
            key = manga.key,
            title = info.title.ifBlank { manga.title },
            cover = info.cover.ifBlank { manga.cover },
            description = summary?.text().orEmpty().ifBlank { info.description }
        )
    }

    override suspend fun getPageList(chapter: ChapterInfo, commands: List<Command<*>>): List<Page> {
        val supplied = commands.findInstance<Command.Content.Fetch>()?.html?.takeIf { it.isNotBlank() }
        val doc = supplied?.let { Ksoup.parse(it) } ?: client.get(requestBuilder(chapter.key)).asJsoup()
        return doc.select(paragraphs).map { it.text().trim() }.filter { it.isNotEmpty() }.map { Text(it) }
    }
}

internal fun madaraArchiveUrl(site: String, archive: String, query: String, page: Int): String {
    val path = if (page <= 1) "" else "page/$page/"
    return if (query.isEmpty()) "$site/$archive/$path"
    else "$site/$path?s=${query.encodeURLParameter()}&post_type=wp-manga"
}

internal fun madaraArchiveListing(site: String, archive: String, doc: Document): MangasPageInfo {
    val books = doc.select(".page-item-detail, .c-tabs-item__content").mapNotNull { card ->
        val link = card.selectFirst(".post-title a[href]") ?: return@mapNotNull null
        val key = link.attr("href").substringBefore('?').substringBefore('#')
        val title = link.text().trim()
        if (!key.startsWith("$site/$archive/") || title.isEmpty()) return@mapNotNull null
        val image = card.selectFirst("img")
        val cover = image?.attr("data-src").orEmpty().ifBlank { image?.attr("src").orEmpty() }
        MangaInfo(key = key, title = title, cover = cover)
    }.distinctBy { it.key }
    val next = doc.selectFirst(".nav-previous a, link[rel=next], .navigation-ajax a.load-ajax")
    return MangasPageInfo(books, books.isNotEmpty() && next != null)
}
