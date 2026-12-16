package ireader.syosetu

import com.fleeksoft.ksoup.nodes.Document
import com.fleeksoft.ksoup.nodes.Element
import com.fleeksoft.ksoup.nodes.Node
import com.fleeksoft.ksoup.nodes.TextNode
import io.ktor.client.request.get
import io.ktor.http.encodeURLParameter
import ireader.core.source.Dependencies
import ireader.core.source.SourceFactory
import ireader.core.source.asJsoup
import ireader.core.source.findInstance
import ireader.core.source.model.*
import tachiyomix.annotations.Extension

private const val CATALOG = "https://yomou.syosetu.com"
private const val NOVELS = "https://ncode.syosetu.com"

@Extension
abstract class Syosetu(deps: Dependencies) : SourceFactory(deps = deps) {

    override val lang: String get() = "jp"
    override val baseUrl: String get() = NOVELS
    override val id: Long get() = 89L
    override val name: String get() = "Syosetu"

    override fun getFilters(): FilterList = listOf(
        Filter.Title(),
        Filter.Sort("Ranked by", arrayOf("日間", "週間", "月間", "四半期", "年間", "累計")),
        Filter.Select("Modifier", arrayOf("すべて", "連載中", "完結済", "短編")),
    )

    override fun getCommands(): CommandList = listOf(
        Command.Detail.Fetch(),
        Command.Chapter.Fetch(),
        Command.Content.Fetch(),
    )

    private class Ranking : Listing("Popular")

    override fun getListings(): List<Listing> = listOf(Ranking())

    override suspend fun getMangaList(sort: Listing?, page: Int): MangasPageInfo =
        getMangaList(emptyList(), page)

    override suspend fun getMangaList(filters: FilterList, page: Int): MangasPageInfo {
        val query = filters.findInstance<Filter.Title>()?.value.orEmpty().trim()
        val period = filters.findInstance<Filter.Sort>()?.value?.index ?: 5
        val modifier = filters.findInstance<Filter.Select>()?.value ?: 0
        val url = SyosetuParser.listUrl(page, query, period, modifier)
        return SyosetuParser.list(client.get(requestBuilder(url)).asJsoup(), page)
    }

    private suspend fun document(key: String, html: String?): Document {
        if (!html.isNullOrBlank()) return html.asJsoup()
        return client.get(requestBuilder(SyosetuParser.url(key))).asJsoup()
    }

    override suspend fun getMangaDetails(manga: MangaInfo, commands: List<Command<*>>): MangaInfo =
        SyosetuParser.details(manga, document(manga.key, commands.findInstance<Command.Detail.Fetch>()?.html))

    override suspend fun getChapterList(manga: MangaInfo, commands: List<Command<*>>): List<ChapterInfo> {
        val first = document(manga.key, commands.findInstance<Command.Chapter.Fetch>()?.html)
        return SyosetuParser.chapters(manga, first) { url -> client.get(requestBuilder(url)).asJsoup() }
    }

    override suspend fun getPageList(chapter: ChapterInfo, commands: List<Command<*>>): List<Page> =
        SyosetuParser.pages(chapter.key, document(chapter.key, commands.findInstance<Command.Content.Fetch>()?.html))
}

internal object SyosetuParser {
    private val periods = listOf("daily", "weekly", "monthly", "quarter", "yearly", "total")
    private val modifiers = listOf("total", "r", "er", "t")
    private val pageParam = Regex("""[?&]p=(\d+)(?:&|$)""")
    private val workPath = Regex("""/n[0-9a-z]+/""", RegexOption.IGNORE_CASE)

    fun listUrl(page: Int, query: String, period: Int, modifier: Int): String {
        if (query.isNotBlank()) return "$CATALOG/search.php?order=hyoka&p=$page&word=${query.encodeURLParameter()}"
        val ranking = periods.getOrElse(period) { "total" }
        val type = modifiers.getOrElse(modifier) { "total" }
        return "$CATALOG/rank/list/type/${ranking}_$type/?p=$page"
    }

    private fun path(key: String): String {
        val relative = key.removePrefix(NOVELS).removePrefix("//ncode.syosetu.com").removePrefix(CATALOG)
        return "/${relative.trim('/').substringBefore('?').substringBefore('#').trimEnd('/')}/"
    }

    fun url(key: String): String = NOVELS + path(key)

    private fun pageOf(link: Element?): Int? =
        link?.let { pageParam.find(it.attr("href"))?.groupValues?.get(1)?.toIntOrNull() }

    fun list(doc: Document, page: Int): MangasPageInfo {
        val novels = doc.select(".p-ranklist-item__detail, .searchkekka_box, .smpnovel_list").mapNotNull { row ->
            // On mobile the title is a span and only the separate read button opens the work.
            val mobile = row.hasClass("smpnovel_list")
            val link = row.selectFirst(if (mobile) "a.read_button" else ".p-ranklist-item__title a, .novel_h a")
                ?: return@mapNotNull null
            val key = path(link.attr("href"))
            val title = (if (mobile) row.selectFirst(".novel_h") else link)?.text().orEmpty().trim()
            if (!key.matches(workPath) || title.isBlank()) return@mapNotNull null
            MangaInfo(
                key = key,
                title = title,
                cover = "https://sbo.syosetu.com${key}twitter.png",
                author = row.selectFirst(".p-ranklist-item__author, a[href*=mypage.syosetu.com]")?.text().orEmpty(),
                description = row.selectFirst(".p-ranklist-item__synopsis, .ex, .smpnovel_ex")?.text().orEmpty(),
            )
        }.distinctBy { it.key }
        val next = doc.select(".c-pager a, .pager a, .page_bar a").any { pageOf(it) == page + 1 }
        return MangasPageInfo(novels, novels.isNotEmpty() && next)
    }

    fun details(manga: MangaInfo, doc: Document): MangaInfo {
        val date = doc.selectFirst(".p-novel__date-published")?.text().orEmpty()
        val notices = doc.select(".c-announce").text()
        val status = when {
            date.startsWith("最終エピソード掲載日") || date.startsWith("掲載日") -> MangaInfo.COMPLETED
            "更新されていません" in notices -> MangaInfo.ON_HIATUS
            date.startsWith("最新エピソード掲載日") || "連載中" in notices || "未完結" in notices -> MangaInfo.ONGOING
            "完結" in notices -> MangaInfo.COMPLETED
            else -> manga.status
        }
        val tags = doc.selectFirst("meta[property=og:description]")?.attr("content")
            ?.split(" ")?.filter(String::isNotBlank)
        return manga.copy(
            title = doc.selectFirst(".p-novel__title")?.text()?.trim() ?: manga.title,
            author = doc.selectFirst(".p-novel__author")?.text()?.removePrefix("作者：")?.trim() ?: manga.author,
            description = doc.selectFirst("#novel_ex, .p-novel__summary")?.text()
                ?: manga.description.ifBlank { doc.selectFirst("meta[name=description]")?.attr("content").orEmpty() },
            genres = tags ?: manga.genres,
            status = status,
            cover = doc.selectFirst("meta[property=og:image]")?.attr("content")?.ifBlank { manga.cover } ?: manga.cover,
        )
    }

    suspend fun chapters(manga: MangaInfo, first: Document, load: suspend (String) -> Document): List<ChapterInfo> {
        val work = path(manga.key)
        // Short stories have the full reader on the work page and no table of contents.
        if (first.selectFirst(".p-novel__body .p-novel__text") != null &&
            first.selectFirst(".p-eplist__sublist, .p-novel__title--rensai") == null
        ) {
            val title = first.selectFirst(".p-novel__title")?.text()?.trim() ?: manga.title
            return listOf(ChapterInfo(key = work, name = title, number = 1f))
        }

        val chapters = linkedMapOf<String, ChapterInfo>()
        var doc = first
        var page = 1
        while (true) {
            val before = chapters.size
            for (link in doc.select(".p-eplist__sublist a[href]")) {
                val key = path(link.attr("href"))
                val number = key.removePrefix(work).trimEnd('/').toIntOrNull() ?: continue
                val title = link.text().trim()
                if (title.isEmpty() || number <= 0 || key in chapters) continue
                chapters[key] = ChapterInfo(key = key, name = title, number = number.toFloat())
            }
            if (chapters.size == before) break
            val next = pageOf(doc.selectFirst("a.c-pager__item--next"))
            val last = pageOf(doc.selectFirst("a.c-pager__item--last")) ?: page
            if (next != page + 1 && last <= page) break
            page++
            doc = load("$NOVELS$work?p=$page")
        }
        return chapters.values.toList()
    }

    fun pages(key: String, doc: Document): List<Page> {
        val sections = doc.select(".p-novel__body .p-novel__text")
        val pages = mutableListOf<Page>()
        val line = StringBuilder()
        fun flush() {
            val text = line.toString().trim()
            if (text.isNotEmpty()) pages.add(Text(text))
            line.clear()
        }
        fun visit(node: Node) {
            when (node) {
                is TextNode -> line.append(node.text())
                is Element -> when (node.tagName()) {
                    "rt", "rp", "script", "style", "noscript" -> Unit
                    "br" -> flush()
                    "img" -> {
                        val attr = if (node.attr("data-src").isNotBlank()) "data-src" else "src"
                        val src = node.absUrl(attr)
                        if (src.startsWith("https://") || src.startsWith("http://")) {
                            flush()
                            pages.add(ImageUrl(src))
                        }
                    }
                    else -> {
                        node.childNodes().forEach(::visit)
                        if (node.tagName() == "p") flush()
                    }
                }
            }
        }
        // Syosetu also places illustrations in the preface and afterword.
        for (section in sections) {
            section.setBaseUri(url(key))
            visit(section)
            flush()
        }
        if (pages.isEmpty()) return emptyList()
        val title = doc.selectFirst(".p-novel__title")?.text()?.trim()
        if (!title.isNullOrEmpty()) pages.add(0, Text(title))
        return pages
    }
}
