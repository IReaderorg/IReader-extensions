package ireader.royalroad

import com.fleeksoft.ksoup.Ksoup
import com.fleeksoft.ksoup.nodes.Element
import com.fleeksoft.ksoup.nodes.Node
import com.fleeksoft.ksoup.nodes.TextNode
import io.ktor.client.request.get
import io.ktor.http.encodeURLParameter
import io.ktor.http.isSuccess
import ireader.core.source.Dependencies
import ireader.core.source.SourceFactory
import ireader.core.source.asJsoup
import ireader.core.source.findInstance
import ireader.core.source.model.ChapterInfo
import ireader.core.source.model.Command
import ireader.core.source.model.CommandList
import ireader.core.source.model.Filter
import ireader.core.source.model.FilterList
import ireader.core.source.model.ImageUrl
import ireader.core.source.model.Page
import ireader.core.source.model.Text
import tachiyomix.annotations.Extension

@Extension
abstract class RoyalRoad(deps: Dependencies) : SourceFactory(
    deps = deps,
) {

    override val lang: String
        get() = "en"
    override val baseUrl: String
        get() = "https://www.royalroad.com"
    override val id: Long
        get() = 49
    override val name: String
        get() = "RoyalRoad"

    override fun getFilters(): FilterList = listOf(
        Filter.Title()
    )

    override fun getCommands(): CommandList {
        return listOf(
            Command.Detail.Fetch(),
            Command.Chapter.Fetch(),
            Command.Content.Fetch(),
        )
    }

    private fun listing(name: String, path: String) = BaseExploreFetcher(
        name,
        endpoint = "/fictions/$path?page={page}",
        selector = ".fiction-list-item",
        nameSelector = ".fiction-title a",
        coverSelector = "img",
        coverAtt = "src",
        linkSelector = ".fiction-title a",
        linkAtt = "href",
        addBaseUrlToLink = true,
        maxPage = 2000,
    )

    override val exploreFetchers: List<BaseExploreFetcher>
        get() = listOf(
            listing("Last Update", "latest-updates"),
            listing("Trending", "trending"),
            listing("Best Rated", "best-rated"),
            listing("Popular", "active-popular"),
            listing("Complete", "complete"),
            listing("Weekly Popular", "weekly-popular"),
            listing("New Releases", "new-releases"),
            listing("Rising Stars", "rising-stars"),
            listing("Writathon", "writathon"),
            listing("Search", "search").copy(
                endpoint = "/fictions/search?page={page}&title={query}",
                type = Type.Search,
                onQuery = { it.encodeURLParameter() },
            ),
        )

    override val detailFetcher: Detail
        get() = SourceFactory.Detail(
            nameSelector = "h1.font-white",
            coverSelector = ".thumbnail",
            coverAtt = "src",
            authorBookSelector = "h4.font-white",
            categorySelector = ".margin-bottom-10 span a.label",
            descriptionSelector = ".description p",
        )

    override val chapterFetcher: Chapters
        get() = SourceFactory.Chapters(
            selector = "#chapters .chapter-row",
            reverseChapterList = true,
            nameSelector = "td:first-child a",
            linkSelector = "td:first-child a",
            linkAtt = "href",
            addBaseUrlToLink = true,
        )

    override suspend fun getPageList(chapter: ChapterInfo, commands: List<Command<*>>): List<Page> {
        val supplied = commands.findInstance<Command.Content.Fetch>()?.html
        val doc = if (supplied.isNullOrBlank()) {
            val response = client.get(requestBuilder(chapter.key))
            check(response.status.isSuccess()) { "Royal Road returned HTTP ${response.status.value}" }
            response.asJsoup()
        } else {
            Ksoup.parse(supplied)
        }
        val body = doc.selectFirst(".chapter-content") ?: return emptyList()
        body.setBaseUri(chapter.key)
        return chapterPages(body)
    }
}

// Walk the original order so a picture inside a paragraph stays between the surrounding lines.
private fun chapterPages(body: Element): List<Page> {
    val pages = mutableListOf<Page>()
    val line = StringBuilder()
    fun flush() {
        val text = line.toString().trim()
        if (text.isNotBlank()) pages.add(Text(text))
        line.clear()
    }
    fun visit(node: Node) {
        when (node) {
            is TextNode -> line.append(node.text())
            is Element -> when (node.tagName()) {
                "script", "style", "noscript", "button", "ins", "iframe" -> Unit
                "br" -> flush()
                "img" -> {
                    val attr = if (node.attr("data-src").isNotBlank()) "data-src" else "src"
                    if (node.attr(attr).isBlank()) return
                    val url = node.absUrl(attr)
                    if (url.startsWith("https://") || url.startsWith("http://")) {
                        flush()
                        pages.add(ImageUrl(url))
                    }
                }
                else -> {
                    val block = node.tagName() in blockTags
                    if (block) flush()
                    node.childNodes().forEach(::visit)
                    if (block) flush()
                }
            }
        }
    }
    visit(body)
    flush()
    return pages
}

private val blockTags = setOf("p", "div", "figure", "li", "blockquote")
