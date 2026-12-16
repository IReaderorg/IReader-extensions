package ireader.allnovelfull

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
import tachiyomix.annotations.Extension

/** allnovelfull.com now redirects to NOVGO. Saved links still use the old host. */
@Extension
abstract class AllNovelFull(deps: Dependencies) : SourceFactory(deps) {
    override val lang = "en"
    override val name = "AllNovelFull"
    override val baseUrl = "https://novgo.net"
    override val id: Long get() = 36

    override fun getFilters(): FilterList = listOf(Filter.Title())
    override fun getCommands(): CommandList = listOf(
        Command.Detail.Fetch(), Command.Chapter.Fetch(), Command.Content.Fetch(),
    )
    override fun getListings(): List<Listing> = listOf(Popular(), Latest())
    private class Popular : Listing("Popular")
    private class Latest : Listing("Latest")

    private fun url(value: String): String {
        val path = value.trim().replace(
            Regex("""^(?:https?:)?//(?:www\.)?(?:allnovelfull\.com|novgo\.net)/""", RegexOption.IGNORE_CASE),
            "/",
        )
        require(path.isNotBlank() && !path.startsWith("//") && "://" !in path) { "Invalid AllNovelFull link" }
        return "$baseUrl/${path.trimStart('/')}"
    }

    private suspend fun document(key: String, html: String? = null): Document {
        val address = url(key)
        val body = html?.takeIf { it.isNotBlank() } ?: client.get(requestBuilder(address)).bodyAsText()
        return Ksoup.parse(body, address)
    }

    override suspend fun getMangaList(sort: Listing?, page: Int): MangasPageInfo =
        list(if (sort is Latest) "/latest-release-novel" else "/most-popular", page)

    override suspend fun getMangaList(filters: FilterList, page: Int): MangasPageInfo {
        val title = filters.findInstance<Filter.Title>()?.value.orEmpty().trim()
        return if (title.isBlank()) getMangaList(null, page)
        else list("/search?keyword=${title.encodeURLParameter()}", page)
    }

    private suspend fun list(endpoint: String, page: Int): MangasPageInfo {
        val separator = if ('?' in endpoint) '&' else '?'
        val doc = document(if (page > 1) "$endpoint${separator}page=$page" else endpoint)
        val books = doc.select("div.ul-list1 div.li-row").mapNotNull { row ->
            val link = row.selectFirst("div.txt h3 a[href]") ?: return@mapNotNull null
            val title = link.attr("title").ifBlank { link.text() }
            if (title.isBlank() || link.attr("href").isBlank()) return@mapNotNull null
            MangaInfo(key = url(link.attr("href")), title = title, cover = row.select("div.pic img").attr("abs:src"))
        }
        val next = doc.select("a[href]").any { it.attr("href").endsWith("${separator}page=${page + 1}") }
        return MangasPageInfo(books.distinctBy { it.key }, books.isNotEmpty() && next)
    }

    override suspend fun getMangaDetails(manga: MangaInfo, commands: List<Command<*>>): MangaInfo {
        val doc = document(manga.key, commands.findInstance<Command.Detail.Fetch>()?.html)
        return manga.copy(
            title = doc.select("div.m-desc h1.tit").text().ifBlank { manga.title },
            cover = doc.select("div.m-book1 div.pic img").attr("abs:src").ifBlank { manga.cover },
            description = doc.select("div.inner p").eachText().joinToString("\n"),
            author = doc.selectFirst("div.right a.a1")?.text().orEmpty(),
            genres = doc.select("[title=Genre] + .right a").eachText(),
            status = when (doc.select("[title=Status] + .right").text().lowercase()) {
                "complete", "completed" -> MangaInfo.COMPLETED
                "ongoing" -> MangaInfo.ONGOING
                else -> manga.status
            },
        )
    }

    override suspend fun getChapterList(manga: MangaInfo, commands: List<Command<*>>): List<ChapterInfo> {
        val book = url(manga.key).substringBefore('?').substringBefore('#')
        val chapters = linkedMapOf<String, ChapterInfo>()
        var page = 1
        var doc = document(book, commands.findInstance<Command.Chapter.Fetch>()?.html)
        while (true) {
            val before = chapters.size
            for (link in doc.select("div.m-newest2 ul.ul-list5 li a[href]")) {
                val name = link.attr("title").ifBlank { link.text() }
                if (link.attr("href").isBlank() || name.isBlank()) continue
                val key = url(link.attr("href"))
                chapters[key] = ChapterInfo(key = key, name = name)
            }
            if (chapters.size == before) break
            val next = doc.selectFirst("a[data-page-action=next][href]") ?: break
            if (next.attr("abs:href") != "$book?page=${page + 1}") break
            page++
            doc = document("$book?page=$page")
        }
        return chapters.values.toList()
    }

    override suspend fun getPageList(chapter: ChapterInfo, commands: List<Command<*>>): List<Page> {
        val doc = document(chapter.key, commands.findInstance<Command.Content.Fetch>()?.html)
        return doc.select("#chapter-content p").mapNotNull { it.text().trim().takeIf(String::isNotEmpty)?.let(::Text) }
    }
}
