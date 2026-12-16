package ireader.novelupdates

import com.fleeksoft.ksoup.nodes.Document
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.get
import io.ktor.http.Parameters
import ireader.core.source.Dependencies
import ireader.core.source.SourceFactory
import ireader.core.source.asJsoup
import ireader.core.source.findInstance
import ireader.core.source.model.ChapterInfo
import ireader.core.source.model.Command
import ireader.core.source.model.CommandList
import ireader.core.source.model.Filter
import ireader.core.source.model.FilterList
import ireader.core.source.model.MangaInfo
import tachiyomix.annotations.Extension

@Extension
abstract class NovelUpdates(private val deps: Dependencies) : SourceFactory(
    deps = deps,
) {

    override val lang: String
        get() = "en"
    override val baseUrl: String
        get() = "https://www.novelupdates.com"
    override val id: Long
        get() = 25
    override val name: String
        get() = "NovelUpdates"

    override fun getFilters(): FilterList = listOf(
        Filter.Title(),

    )

    override fun getCommands(): CommandList {
        return listOf(
            Command.Detail.Fetch(),
            Command.Content.Fetch(),
            Command.Chapter.Fetch()
        )
    }

    override val exploreFetchers: List<BaseExploreFetcher>
        get() = listOf(
            BaseExploreFetcher(
                "Trending",
                endpoint = "/series-ranking/?rank=week&pg={page}",
                selector = "div.search_main_box_nu",
                nameSelector = ".search_title > a",
                linkSelector = ".search_title > a",
                linkAtt = "href",
                coverSelector = "img",
                coverAtt = "src",
                nextPageSelector = ".digg_pagination a.next_page",
            ),
            BaseExploreFetcher(
                "Search",
                endpoint = "/page/{page}/?s={query}&post_type=seriesplans",
                selector = "div.search_main_box_nu",
                nameSelector = ".search_title > a",
                linkSelector = ".search_title > a",
                linkAtt = "href",
                coverSelector = "img",
                coverAtt = "src",
                nextPageSelector = ".digg_pagination a.next_page",
                type = SourceFactory.Type.Search
            ),
        )

    override val detailFetcher: Detail
        get() = SourceFactory.Detail(
            nameSelector = ".seriestitlenu",
            coverSelector = ".seriesimg > img",
            coverAtt = "src",
            authorBookSelector = "#showauthors #authtag",
            categorySelector = "#seriesgenre a",
            descriptionSelector = "#editdescription p",
            statusSelector = "#editstatus",
            onStatus = { status ->
                if (status.contains("Complete")) {
                    MangaInfo.COMPLETED
                } else {
                    MangaInfo.ONGOING
                }
            }
        )

    override val contentFetcher: Content
        get() = SourceFactory.Content(
            pageTitleSelector = "h1,h2,h3,h4,h5,h6",
            pageContentSelector = "p",
        )

    override fun getUserAgent(): String {
        return "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/83.0.4103.116 Safari/537.36"
    }

    override suspend fun getChapterList(
        manga: MangaInfo,
        commands: List<Command<*>>
    ): List<ChapterInfo> {
        val supplied = commands.findInstance<Command.Chapter.Fetch>()?.html
        if (!supplied.isNullOrBlank()) {
            // Use the links in the page the reader opened, including a signed-in release table.
            return releases(supplied.asJsoup()).requireLinks()
        }

        val html = client.get(requestBuilder(getAbsoluteUrl(manga.key))).asJsoup()
        val visible = releases(html)
        val bookId = html.select("#mypostid").attr("value")
        if (bookId.isBlank() || html.selectFirst("li.sp_li_chp") != null) return visible.requireLinks()

        val chapterHtml = client.submitForm(
            url = "$baseUrl/wp-admin/admin-ajax.php",
            formParameters = Parameters.build {
                append("action", "nd_getchapters")
                append("mygrr", "0")
                append("mypostid", bookId)
            }
        ) {
            headersBuilder()
        }.asJsoup()

        return releases(chapterHtml).ifEmpty { visible }.requireLinks()
    }

    private fun List<ChapterInfo>.requireLinks(): List<ChapterInfo> {
        check(isNotEmpty()) {
            "NovelUpdates returned no release links. Open the series in WebView, sign in if needed, then fetch chapters."
        }
        return this
    }

    private fun releases(document: Document): List<ChapterInfo> {
        val popup = document.select("li.sp_li_chp")
        val rows = popup.ifEmpty { document.select("table#myTable tr") }
        return rows.mapNotNull { row ->
            val release = row.selectFirst("a.chp-release[href], a[href*=/extnu/]")
                ?: if (row.hasClass("sp_li_chp")) {
                    row.select("a[href]").lastOrNull { "/group/" !in it.attr("href") }
                } else null
            if (release == null) return@mapNotNull null
            val href = release.attr("href").trim()
            val key = when {
                href.startsWith("//") -> "https:$href"
                href.startsWith("/") -> "$baseUrl$href"
                href.startsWith("https://") || href.startsWith("http://") -> href
                else -> return@mapNotNull null
            }
            val title = release.text().trim().ifBlank { release.attr("title") }.ifBlank { row.text().trim() }
            if (title.isBlank()) return@mapNotNull null
            ChapterInfo(
                key = key,
                name = title,
                scanlator = row.selectFirst("a[href*=/group/]")?.text().orEmpty(),
            )
        }.distinctBy { it.key }.asReversed()
    }
}
