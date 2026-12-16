package ireader.novelgecesi

import com.fleeksoft.ksoup.Ksoup
import com.fleeksoft.ksoup.nodes.Document
import ireader.core.source.Dependencies
import ireader.core.source.SourceFactory
import ireader.core.source.findInstance
import ireader.core.source.model.ChapterInfo
import ireader.core.source.model.Command
import ireader.core.source.model.CommandList
import ireader.core.source.model.Filter
import ireader.core.source.model.FilterList
import ireader.core.source.model.MangaInfo
import tachiyomix.annotations.Extension

@Extension
abstract class NovelGecesi(deps: Dependencies) : SourceFactory(
    deps = deps,
) {
    override val lang: String
        get() = "tu"
    override val baseUrl: String
        get() = "https://www.novelgecesi.com"
    override val id: Long
        get() = 91
    override val name: String
        get() = "Novel Gecesi"

    override fun getFilters(): FilterList = listOf(
        Filter.Title(),
        Filter.Sort(
            "Sıralama:",
            arrayOf(
                "Popüler",
                "En Yeni",
                "En Eski",
                "Puan",
            )
        ),
    )

    override fun getCommands(): CommandList = listOf(
        Command.Detail.Fetch(),
        Command.Content.Fetch(),
        Command.Chapter.Fetch(),
    )

    override val exploreFetchers: List<BaseExploreFetcher>
        get() = listOf(
            BaseExploreFetcher(
                "Popüler",
                endpoint = "/seriler?sort=popular&page={page}",
                selector = "div.series-card",
                nameSelector = "h3.series-title a",
                linkSelector = "div.series-image a",
                linkAtt = "href",
                coverSelector = "div.series-image img",
                coverAtt = "src",
                maxPage = 50,
                addBaseUrlToLink = true
            ),
            BaseExploreFetcher(
                "En Yeni",
                endpoint = "/seriler?sort=newest&page={page}",
                selector = "div.series-card",
                nameSelector = "h3.series-title a",
                linkSelector = "div.series-image a",
                linkAtt = "href",
                coverSelector = "div.series-image img",
                coverAtt = "src",
                maxPage = 50,
                addBaseUrlToLink = true
            ),
            BaseExploreFetcher(
                "Puan",
                endpoint = "/seriler?sort=rating&page={page}",
                selector = "div.series-card",
                nameSelector = "h3.series-title a",
                linkSelector = "div.series-image a",
                linkAtt = "href",
                coverSelector = "div.series-image img",
                coverAtt = "src",
                maxPage = 50,
                addBaseUrlToLink = true
            ),
            BaseExploreFetcher(
                "Search",
                endpoint = "/?q={query}",
                selector = "div.series-card",
                nameSelector = "h3.series-title a",
                linkSelector = "div.series-image a",
                linkAtt = "href",
                coverSelector = "div.series-image img",
                coverAtt = "src",
                maxPage = 50,
                addBaseUrlToLink = true,
                type = SourceFactory.Type.Search
            ),
        )

    override val detailFetcher: Detail
        get() = SourceFactory.Detail(
            nameSelector = "h1.series-title",
            coverSelector = "div.series-cover img",
            coverAtt = "src",
            descriptionSelector = "#series-description",
            authorBookSelector = "span.series-author",
            categorySelector = "span.badge-secondary, a.genre-tag",
            statusSelector = "span.series-status",
            onStatus = { status ->
                when {
                    status.contains("Devam", ignoreCase = true) -> MangaInfo.ONGOING
                    status.contains("Tamamlandı", ignoreCase = true) -> MangaInfo.COMPLETED
                    status.contains("Askıda", ignoreCase = true) -> MangaInfo.ON_HIATUS
                    status.contains("Bırakıldı", ignoreCase = true) -> MangaInfo.CANCELLED
                    else -> MangaInfo.UNKNOWN
                }
            }
        )

    override suspend fun getChapterList(
        manga: MangaInfo,
        commands: List<Command<*>>
    ): List<ChapterInfo> {
        val seriesUrl = buildAbsoluteUrl(manga.key).substringBefore('#').substringBefore('?').trimEnd('/')
        val supplied = commands.findInstance<Command.Chapter.Fetch>()?.html?.takeIf { it.isNotBlank() }
        val detail = supplied?.let { Ksoup.parse(it) }
            ?: getChapterListRequest(manga.copy(key = seriesUrl), commands)
        return novelGecesiChapters(seriesUrl, detail) { url ->
            getChapterListRequest(manga.copy(key = url), emptyList())
        }
    }

    override val contentFetcher: Content
        get() = SourceFactory.Content(
            pageTitleSelector = "h1",
            pageContentSelector = "#novel-content .content-text",
            onContent = { contents ->
                contents.firstOrNull()?.let { text ->
                    text.split(Regex("(?<=[\\.!?])\\s*(?=[A-ZÇĞİÖŞÜ\\[])"))
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                } ?: emptyList()
            }
        )

    override fun getUserAgent(): String {
        return "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
    }
}

private val chapterPage = Regex("""[?&]chaptersPage=(\d+)(?:[&#]|$)""")
private val chapterNumber = Regex("""^Bölüm\s+(\d+(?:[.,]\d+)?)""", RegexOption.IGNORE_CASE)

// The detail page only previews the first and last four episodes. Its "Tüm Bölümleri
// Yükle" link leads to a separate, oldest-first index with 100 episodes per page.
internal suspend fun novelGecesiChapters(
    seriesUrl: String,
    detail: Document,
    fetch: suspend (String) -> Document
): List<ChapterInfo> {
    val chapters = linkedMapOf<String, ChapterInfo>()
    val path = "/" + seriesUrl.substringAfterLast('/') + "/"
    var document = detail
    var page = 0
    while (true) {
        val hasNext = document.select("a[href*=chaptersPage]").any { link ->
            chapterPage.find(link.attr("href"))?.groupValues?.get(1)?.toIntOrNull() == page + 1
        }
        if (page > 0 || !hasNext) {
            val previousSize = chapters.size
            for (link in document.select("a[href]")) {
                val href = link.attr("href").substringBefore('#').substringBefore('?').trimEnd('/')
                val episode = when {
                    href.startsWith(path) -> href.removePrefix(path)
                    href.startsWith("$seriesUrl/") -> href.removePrefix("$seriesUrl/")
                    else -> continue
                }
                if (episode.isBlank() || '/' in episode) continue
                val title = (link.selectFirst(".episode-title")?.text() ?: link.text()).trim()
                val number = chapterNumber.find(title)?.groupValues?.get(1)?.replace(',', '.')?.toFloatOrNull()
                if (number == null && !link.hasClass("episode-link")) continue
                val key = "$seriesUrl/$episode"
                chapters[key] = ChapterInfo(key = key, name = title, number = number ?: -1f)
            }
            check(page == 0 || chapters.size > previousSize) {
                "Novel Gecesi returned no new chapters on page $page"
            }
        }
        if (!hasNext) break
        // Construct same-series URLs instead of following arbitrary links from the document.
        page++
        document = fetch("$seriesUrl?chaptersPage=$page")
    }
    return chapters.values.toList().asReversed()
}
