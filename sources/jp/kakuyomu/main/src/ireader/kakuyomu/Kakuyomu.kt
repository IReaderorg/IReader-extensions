package ireader.kakuyomu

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
import kotlinx.serialization.json.*
import tachiyomix.annotations.Extension

private const val KAKUYOMU = "https://kakuyomu.jp"

@Extension
abstract class Kakuyomu(deps: Dependencies) : SourceFactory(deps = deps) {

    override val lang: String get() = "jp"
    override val baseUrl: String get() = KAKUYOMU
    override val id: Long get() = 92L
    override val name: String get() = "Kakuyomu"

    override fun getFilters(): FilterList = listOf(
        Filter.Title(),
        Filter.Sort(
            "Genre",
            arrayOf(
                "総合", "異世界ファンタジー", "現代ファンタジー", "SF",
                "恋愛", "ラブコメ", "現代ドラマ", "ホラー",
                "ミステリー", "エッセイ・ノンフィクション", "歴史・時代・伝奇",
                "創作論・評論", "詩・童話・その他"
            )
        ),
        Filter.Select("Period", arrayOf("累計", "日間", "週間", "月間", "年間")),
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
        val genre = filters.findInstance<Filter.Sort>()?.value?.index ?: 0
        val period = filters.findInstance<Filter.Select>()?.value ?: 0
        val url = KakuyomuParser.listUrl(page, query, genre, period)
        return KakuyomuParser.list(client.get(requestBuilder(url)).asJsoup(), page)
    }

    private suspend fun document(key: String, html: String?): Document {
        if (!html.isNullOrBlank()) return html.asJsoup()
        return client.get(requestBuilder(KakuyomuParser.url(key))).asJsoup()
    }

    override suspend fun getMangaDetails(manga: MangaInfo, commands: List<Command<*>>): MangaInfo =
        KakuyomuParser.details(manga, document(manga.key, commands.findInstance<Command.Detail.Fetch>()?.html))

    override suspend fun getChapterList(manga: MangaInfo, commands: List<Command<*>>): List<ChapterInfo> =
        KakuyomuParser.chapters(manga.key, document(manga.key, commands.findInstance<Command.Chapter.Fetch>()?.html))

    override suspend fun getPageList(chapter: ChapterInfo, commands: List<Command<*>>): List<Page> =
        KakuyomuParser.pages(chapter.key, document(chapter.key, commands.findInstance<Command.Content.Fetch>()?.html))
}

internal object KakuyomuParser {
    private val genres = listOf(
        "all", "fantasy", "action", "sf", "love_story", "romance", "drama", "horror",
        "mystery", "nonfiction", "history", "criticism", "others"
    )
    private val periods = listOf("entire", "daily", "weekly", "monthly", "yearly")

    fun listUrl(page: Int, query: String, genre: Int, period: Int): String {
        if (query.isNotBlank()) return "$KAKUYOMU/search?q=${query.encodeURLParameter()}&page=$page"
        val path = "${genres.getOrElse(genre) { "all" }}/${periods.getOrElse(period) { "entire" }}"
        return "$KAKUYOMU/rankings/$path?work_variation=all&page=$page"
    }

    fun url(key: String): String = "$KAKUYOMU/${key.removePrefix(KAKUYOMU).trimStart('/')}"

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

    private fun JsonObject.resolve(value: JsonElement?): JsonObject? {
        val obj = value as? JsonObject ?: return null
        val ref = obj.string("__ref") ?: return obj
        return this[ref] as? JsonObject
    }

    private fun state(doc: Document): JsonObject? {
        val data = doc.selectFirst("script#__NEXT_DATA__")?.data() ?: return null
        val root = runCatching { Json.parseToJsonElement(data) }.getOrNull() as? JsonObject
        val props = root?.get("props") as? JsonObject
        val pageProps = props?.get("pageProps") as? JsonObject
        return pageProps?.get("__APOLLO_STATE__") as? JsonObject
    }

    private fun JsonObject.work(key: String): JsonObject? {
        val id = key.substringAfter("/works/").substringBefore('/').substringBefore('?').substringBefore('#')
        return this["Work:$id"] as? JsonObject
    }

    private fun JsonObject.toManga(work: JsonObject, previous: MangaInfo): MangaInfo {
        val author = resolve(work["author"])
        val tags = (work["tagLabels"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        return previous.copy(
            title = work.string("title") ?: previous.title,
            author = work.string("alternateAuthorName") ?: author?.string("activityName")
                ?: author?.string("name") ?: previous.author,
            cover = work.string("adminCoverImageUrl") ?: work.string("ogImageUrl") ?: previous.cover,
            description = work.string("introduction") ?: previous.description,
            genres = tags ?: previous.genres,
            status = when (work.string("serialStatus")) {
                "COMPLETED" -> MangaInfo.COMPLETED
                "RUNNING" -> MangaInfo.ONGOING
                else -> previous.status
            },
        )
    }

    fun list(doc: Document, page: Int): MangasPageInfo {
        val state = state(doc)
        val root = state?.get("ROOT_QUERY") as? JsonObject
        val connection = root?.entries?.firstOrNull {
            it.key.startsWith("rankedWorks(") || it.key.startsWith("searchWorks(")
        }?.value as? JsonObject
        val nodes = connection?.get("nodes") as? JsonArray
        if (state != null && nodes != null) {
            // The cache also includes promoted and related works. Only the connection is ordered.
            val novels = nodes.mapNotNull { node ->
                val work = state.resolve(node) ?: return@mapNotNull null
                val id = work.string("id") ?: return@mapNotNull null
                val title = work.string("title") ?: return@mapNotNull null
                val card = MangaInfo(
                    key = "/works/$id",
                    title = title,
                    cover = "https://cdn-static.kakuyomu.jp/works/$id/ogimage.png",
                )
                state.toManga(work, card)
            }.distinctBy { it.key }
            val pageInfo = connection["pageInfo"] as? JsonObject
            return MangasPageInfo(novels, novels.isNotEmpty() && pageInfo?.string("hasNextPage") == "true")
        }

        val novels = doc.select("h3 a[href^=/works/], a.widget-workCard-titleLabel").mapNotNull { link ->
            val key = link.attr("href").removePrefix(KAKUYOMU)
            if (!key.matches(Regex("/works/[0-9]+")) || link.text().isBlank()) return@mapNotNull null
            MangaInfo(key = key, title = link.text().trim())
        }.distinctBy { it.key }
        val next = doc.select("a[href*=page=]").any {
            it.attr("href").substringAfter("page=", "").substringBefore("&").toIntOrNull() == page + 1
        }
        return MangasPageInfo(novels, novels.isNotEmpty() && next)
    }

    fun details(manga: MangaInfo, doc: Document): MangaInfo {
        val state = state(doc) ?: return manga
        val work = state.work(manga.key) ?: return manga
        return state.toManga(work, manga)
    }

    fun chapters(key: String, doc: Document): List<ChapterInfo> {
        val state = state(doc) ?: return emptyList()
        val work = state.work(key) ?: return emptyList()
        val path = "/works/${work.string("id") ?: return emptyList()}"
        // The visible HTML can omit hundreds of episodes on long works.
        val toc = work["tableOfContentsV2"] as? JsonArray ?: return emptyList()
        val episodes = linkedMapOf<String, ChapterInfo>()
        for (group in toc) {
            val section = state.resolve(group) ?: continue
            val heading = state.resolve(section["chapter"])?.string("title")
            val refs = section["episodeUnions"] as? JsonArray ?: continue
            for (ref in refs) {
                val episode = state.resolve(ref) ?: continue
                if (episode.string("__typename") != "Episode") continue
                val id = episode.string("id") ?: continue
                if (id in episodes) continue
                val title = episode.string("title") ?: continue
                episodes[id] = ChapterInfo(
                    key = "$path/episodes/$id",
                    name = if (heading == null) title else "$heading - $title",
                    number = (episodes.size + 1).toFloat(),
                )
            }
        }
        return episodes.values.toList()
    }

    fun pages(key: String, doc: Document): List<Page> {
        val body = doc.selectFirst(".widget-episodeBody") ?: return emptyList()
        body.setBaseUri(url(key))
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
        visit(body)
        flush()
        if (pages.isEmpty()) return emptyList()
        val headings = doc.select(".chapterTitle, .widget-episodeTitle")
            .map { it.text().trim() }.filter { it.isNotEmpty() }.map { Text(it) }
        return headings + pages
    }
}
