package ireader.ranobes

import ireader.chapter.ChapterReader
import com.fleeksoft.ksoup.nodes.Document
import com.fleeksoft.ksoup.nodes.Element
import io.ktor.client.request.get
import io.ktor.http.encodeURLParameter
import io.ktor.http.isSuccess
import ireader.core.source.Dependencies
import ireader.core.source.ParsedHttpSource
import ireader.core.source.asJsoup
import ireader.core.source.findInstance
import ireader.core.source.model.*
import kotlinx.serialization.json.Json
import tachiyomix.annotations.Extension

@Extension
abstract class Ranobes(deps: Dependencies) : ParsedHttpSource(deps) {

    override val name = "Ranobes"
    override val id: Long get() = 13L
    override val baseUrl = "https://ranobes.top"
    override val lang = "en"

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }
    private val dataAssignment = Regex("""window\.__DATA__\s*=\s*""")
    private val bookNumber = Regex("""(?:^|/)(\d+)(?=-|/|\.|$)""")
    private val backgroundImage = Regex("""url\(\s*['"]?([^'")]+)""")

    override fun getFilters(): FilterList = listOf(
        Filter.Title(),
        Filter.Sort("Sort By:", arrayOf("Latest", "Popular")),
    )

    class LatestListing : Listing("Latest")

    override fun getListings(): List<Listing> = listOf(LatestListing())

    override fun getCommands(): CommandList = listOf(
        Command.Chapter.Select("Get Chapters", arrayOf("All", "Last 25 chapters"), 0),
        Command.Chapter.Fetch(),
        Command.Content.Fetch(),
        Command.Detail.Fetch(),
    )

    private fun absolute(path: String): String = when {
        path.isBlank() -> ""
        path.startsWith("//") -> "https:$path"
        else -> getAbsoluteUrl(path)
    }

    private suspend fun fetch(url: String): Document {
        val response = client.get(requestBuilder(absolute(url)))
        check(response.status.isSuccess()) { "Ranobes returned HTTP ${response.status.value}" }
        return response.asJsoup()
    }

    override suspend fun getMangaList(sort: Listing?, page: Int): MangasPageInfo =
        getMangaList(emptyList(), page)

    override suspend fun getMangaList(filters: FilterList, page: Int): MangasPageInfo {
        val query = filters.findInstance<Filter.Title>()?.value.orEmpty().trim()
        val popular = filters.findInstance<Filter.Sort>()?.value?.index == 1
        val search = query.isNotEmpty()
        val path = when {
            search -> "/index.php?do=search&subaction=search&search_start=${page - 1}" +
                "&full_search=0&result_from=1&story=${query.encodeURLParameter()}"
            popular -> "/ranking/cstart=$page&ajax=true"
            else -> "/novels/page/$page/"
        }
        val selector = when {
            search -> ".shortstory"
            popular -> ".rank-story"
            else -> ".short-cont"
        }
        val doc = fetch(path)
        val novels = doc.select(selector).mapNotNull { element ->
            val anchor = element.selectFirst(".title a[href]") ?: element.selectFirst("a[href]") ?: return@mapNotNull null
            val title = element.select(".title").text().ifBlank { anchor.text() }
            val url = absolute(anchor.attr("href"))
            if (url.isBlank() || title.isBlank()) return@mapNotNull null
            val src = element.select(".fit-cover img").attr("src").ifBlank {
                val style = element.select("figure, .cont-in .cover").attr("style")
                backgroundImage.find(style)?.groupValues?.get(1).orEmpty()
            }
            MangaInfo(
                key = url,
                title = title,
                cover = absolute(src),
                description = element.select(".moreless__full, .cont-in div").text(),
                genres = element.select(".rank-story-genre .small a").eachText(),
            )
        }
        return MangasPageInfo(novels, novels.isNotEmpty() && doc.selectFirst(".icon-right") != null)
    }

    override suspend fun getMangaDetails(manga: MangaInfo, commands: List<Command<*>>): MangaInfo {
        val html = commands.findInstance<Command.Detail.Fetch>()?.html
        val doc = if (!html.isNullOrBlank()) html.asJsoup() else fetch(manga.key)
        val parsed = detailParse(doc)
        return parsed.copy(
            key = manga.key,
            title = parsed.title.ifBlank { manga.title },
            cover = parsed.cover.ifBlank { manga.cover },
            status = if (parsed.status == MangaInfo.UNKNOWN) manga.status else parsed.status,
        )
    }

    override fun detailParse(document: Document): MangaInfo {
        val status = document.selectFirst(".r-fullstory-spec .grey")?.text()?.trim()?.lowercase()
        return MangaInfo(
            key = "",
            title = document.selectFirst("h1.title")?.ownText().orEmpty(),
            cover = absolute(document.select(".r-fullstory-poster a").attr("href")),
            description = document.select(".cont-in .showcont-h .moreless__full").text(),
            author = document.select(".tag_list a").text(),
            genres = document.select("#mc-fs-genre .links a").eachText(),
            status = when (status) {
                "completed" -> MangaInfo.COMPLETED
                "ongoing" -> MangaInfo.ONGOING
                else -> MangaInfo.UNKNOWN
            },
        )
    }

    override fun chaptersSelector() = ".cat_line"

    override fun chapterFromElement(element: Element): ChapterInfo {
        val anchor = element.select("a")
        val name = anchor.attr("title").ifBlank { element.select("h6").text() }.ifBlank { anchor.text() }
        return ChapterInfo(key = absolute(anchor.attr("href")), name = name)
    }

    private fun chapterData(document: Document): ChapterDTO? {
        for (script in document.select("script")) {
            val data = script.data()
            val assignment = dataAssignment.find(data) ?: continue
            val payload = data.substring(assignment.range.last + 1).trim().removeSuffix(";")
            return json.decodeFromString<ChapterDTO>(payload)
        }
        return null
    }

    private fun htmlChapters(document: Document): List<ChapterInfo> {
        val rows = document.select(chaptersSelector()).ifEmpty { document.select("#dle-content a:has(h6)") }
        return rows.map { chapterFromElement(it) }.filter { it.key.isNotBlank() && it.name.isNotBlank() }
    }

    private fun ChapterDTO.items(): List<ChapterInfo> = chapters.map {
        ChapterInfo(key = "$baseUrl/read-${it.id}.html", name = it.title)
    }

    override fun chaptersParse(document: Document): List<ChapterInfo> =
        chapterData(document)?.items() ?: htmlChapters(document)

    override suspend fun getChapterList(manga: MangaInfo, commands: List<Command<*>>): List<ChapterInfo> {
        val recent = commands.findInstance<Command.Chapter.Select>()?.value == 1
        val supplied = commands.findInstance<Command.Chapter.Fetch>()?.html
        val chapters = linkedMapOf<String, ChapterInfo>()
        fun append(rows: List<ChapterInfo>) {
            for (chapter in rows) {
                if (chapter.key !in chapters) chapters[chapter.key] = chapter
                if (recent && chapters.size == 25) break
            }
        }

        if (!supplied.isNullOrBlank()) {
            append(chaptersParse(supplied.asJsoup()))
        } else {
            val id = bookNumber.find(manga.key)?.groupValues?.get(1) ?: error("Missing Ranobes book ID")
            val first = fetch("/chapters/$id/page/1/")
            val data = chapterData(first)
            append(data?.items() ?: htmlChapters(first))
            if (!recent && data != null) {
                val book = data.book_id?.toString() ?: id
                for (page in 2..data.pages_count) {
                    val previousSize = chapters.size
                    append(chaptersParse(fetch("/chapters/$book/page/$page/")))
                    if (chapters.size == previousSize) break
                }
            }
        }
        return chapters.values.toList().asReversed()
    }

    override fun pageContentParse(document: Document): List<String> {
        val body = document.selectFirst(".shortstory") ?: document.selectFirst("#dle-content") ?: return emptyList()
        if (body.select("p").eachText().none { it.isNotBlank() }) return emptyList()
        return body.select("h1, h3, p").eachText()
    }

    private val chapterReader = ChapterReader(baseUrl) { deps.httpClients.browser }

    override suspend fun getPageList(chapter: ChapterInfo, commands: List<Command<*>>): List<Page> {
        val url = absolute(chapter.key)
        return chapterReader.read(
            url, commands, ".shortstory p, #dle-content p",
            request = { client.get(requestBuilder(url)) },
        ) { doc -> pageContentParse(doc).map { Text(it) } }
    }

    override suspend fun getContents(chapter: ChapterInfo): List<String> =
        pageContentParse(fetch(chapter.key))
}
