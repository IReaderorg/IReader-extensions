package ireader.mydramanovel

import com.fleeksoft.ksoup.nodes.Document
import io.ktor.client.request.get
import io.ktor.http.isSuccess
import ireader.core.source.Dependencies
import ireader.core.source.SourceFactory
import ireader.core.source.asJsoup
import ireader.core.source.findInstance
import ireader.core.source.model.*
import tachiyomix.annotations.Extension

@Extension
abstract class MyDamaNovel(deps: Dependencies) : SourceFactory(deps) {
    override val lang = "en"
    override val baseUrl = "https://mydramanovel.com"
    override val id = 42L
    override val name = "MyDramanovel"

    private class Novels : Listing("Novels")

    override fun getListings(): List<Listing> = listOf(Novels())
    override fun getFilters(): FilterList = listOf(Filter.Title())

    override fun getCommands(): CommandList = listOf(
        Command.Detail.Fetch(),
        Command.Content.Fetch(),
        Command.Chapter.Fetch(),
    )

    private suspend fun document(key: String, supplied: String? = null): Document {
        if (!supplied.isNullOrBlank()) return supplied.asJsoup()
        val response = client.get(requestBuilder(getAbsoluteUrl(key)))
        check(response.status.isSuccess()) { "MyDramaNovel returned HTTP ${response.status.value}" }
        return response.asJsoup()
    }

    override suspend fun getMangaList(sort: Listing?, page: Int): MangasPageInfo =
        getMangaList(emptyList(), page)

    override suspend fun getMangaList(filters: FilterList, page: Int): MangasPageInfo {
        // The single alphabetical index lists series. The WordPress search returns individual posts.
        if (page > 1) return MangasPageInfo(emptyList(), false)
        val query = filters.findInstance<Filter.Title>()?.value.orEmpty().trim()
        val books = document("/novels/").select(".td-ct-wrap a.td-ct-item[href]").mapNotNull { link ->
            val title = link.select(".td-ct-item-name").text()
            val href = link.attr("href").trim()
            if (title.isBlank() || href.isBlank() || !title.contains(query, ignoreCase = true)) return@mapNotNull null
            MangaInfo(key = getAbsoluteUrl(href), title = title)
        }.distinctBy { it.key }
        return MangasPageInfo(books, false)
    }

    override suspend fun getMangaDetails(manga: MangaInfo, commands: List<Command<*>>): MangaInfo {
        val doc = document(manga.key, commands.findInstance<Command.Detail.Fetch>()?.html)
        val paragraphs = doc.select(".tdb_category_description p")
        val author = paragraphs.asSequence().flatMap { it.wholeText().lineSequence() }
            .map { it.trim() }.firstOrNull { it.startsWith("Author:", ignoreCase = true) }
            ?.substringAfter(':')?.trim()
        val cover = doc.selectFirst(".td-module-thumb span[data-img-url]")?.attr("data-img-url")
        return manga.copy(
            title = doc.select(".tdb-title-text").text().ifBlank { manga.title },
            author = author.orEmpty().ifBlank { manga.author },
            cover = if (cover.isNullOrBlank()) manga.cover else getAbsoluteUrl(cover),
            description = paragraphs.eachText().joinToString("\n").ifBlank { manga.description },
        )
    }

    override suspend fun getChapterList(manga: MangaInfo, commands: List<Command<*>>): List<ChapterInfo> {
        val root = getAbsoluteUrl(manga.key).substringBefore('?').trimEnd('/') + "/"
        var doc = document(root, commands.findInstance<Command.Chapter.Fetch>()?.html)
        val chapters = linkedMapOf<String, ChapterInfo>()
        val visited = mutableSetOf(root)
        while (true) {
            // The first chapter uses h2. The sidebar also contains h3 entries for unrelated series.
            for (link in doc.select(".td-big-grid-flex .entry-title a[href], .tdb_loop_2 .entry-title a[href]")) {
                val key = getAbsoluteUrl(link.attr("href"))
                val title = link.text()
                if (key.startsWith(root) && key != root && title.isNotBlank() && key !in chapters) {
                    chapters[key] = ChapterInfo(key = key, name = title, number = chapters.size + 1f)
                }
            }
            val href = doc.selectFirst(".page-nav a[aria-label=next-page]")?.attr("href") ?: break
            val next = getAbsoluteUrl(href)
            if (!next.startsWith("${root}page/") || !visited.add(next)) break
            doc = document(next)
        }
        return chapters.values.toList()
    }

    override suspend fun getPageList(chapter: ChapterInfo, commands: List<Command<*>>): List<Page> {
        val doc = document(chapter.key, commands.findInstance<Command.Content.Fetch>()?.html)
        return doc.select(".tdb_single_content p, .td-post-content p").eachText().map { Text(it) }
    }
}
