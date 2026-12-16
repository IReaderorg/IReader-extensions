package ireader.rewayatclub

import com.fleeksoft.ksoup.Ksoup
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import ireader.core.source.Dependencies
import ireader.core.source.SourceFactory
import ireader.core.source.asJsoup
import ireader.core.source.findInstance
import ireader.core.source.model.*
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import tachiyomix.annotations.Extension

private const val REWAYAT_API = "https://api.rewayat.club"
private const val REWAYAT_WEB = "https://rewayat.club"

internal fun rewayatCover(poster: String?): String {
    val path = poster?.trim().orEmpty()
    return when {
        path.isBlank() -> ""
        path.startsWith("https://") || path.startsWith("http://") -> path
        path.startsWith("//") -> "https:$path"
        else -> "$REWAYAT_API/" + path.trimStart('/')
    }
}

private fun JsonObject.string(key: String): String? =
    (get(key) as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

internal fun parseRewayatNovels(response: JsonObject): MangasPageInfo {
    val novels = response["results"]?.jsonArray.orEmpty().mapNotNull { item ->
        val obj = item.jsonObject
        val novel = obj["novel"] as? JsonObject ?: obj
        val title = novel.string("arabic") ?: return@mapNotNull null
        val slug = novel.string("slug") ?: return@mapNotNull null
        MangaInfo(
            key = "$REWAYAT_WEB/novel/$slug",
            title = title,
            cover = rewayatCover(novel.string("poster_url") ?: novel.string("poster")),
            description = novel.string("about").orEmpty(),
        )
    }.distinctBy { it.key }
    return MangasPageInfo(novels, response.string("next") != null)
}

internal fun rewayatParagraphs(content: JsonArray): List<String> {
    // Each API page is an array of HTML fragments, including empty <p><br/> rows.
    val fragments = content.flatMap { if (it is JsonArray) it else listOf(it) }
        .mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
    val doc = Ksoup.parse(fragments.joinToString("\n"))
    val paragraphs = doc.select("p").map { it.text().trim() }.filter { it.isNotEmpty() }
    return paragraphs.ifEmpty {
        doc.body()?.wholeText().orEmpty().lines().map { it.trim() }.filter { it.isNotEmpty() }
    }
}

@Extension
abstract class RewayatClub(deps: Dependencies) : SourceFactory(deps = deps) {

    override val lang: String get() = "ar"
    override val baseUrl: String get() = REWAYAT_WEB
    override val id: Long get() = 43L
    override val name: String get() = "Rewayat Club"

    private val apiUrl = REWAYAT_API

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        isLenient = true
    }

    override fun getFilters(): FilterList = listOf(
        Filter.Title(),
        Filter.Sort(
            "الترتيب",
            arrayOf(
                "عدد الفصول (تنازلي)",
                "عدد الفصول (تصاعدي)",
                "الاسم (أ-ي)",
                "الاسم (ي-أ)",
            )
        ),
        Filter.Select(
            "الفئات",
            arrayOf(
                "جميع الروايات",
                "مترجمة",
                "مؤلفة",
                "مكتملة",
            )
        ),
    )

    override fun getCommands(): CommandList = listOf(
        Command.Detail.Fetch(),
        Command.Content.Fetch(),
        Command.Chapter.Fetch(),
    )

    // Novel list fetching via API
    override suspend fun getMangaList(sort: Listing?, page: Int): MangasPageInfo {
        val url = "$apiUrl/api/chapters/weekly/list/?page=$page"
        val response = client.get(requestBuilder(url)).bodyAsText()
        return parseNovelListJson(response)
    }

    override suspend fun getMangaList(filters: FilterList, page: Int): MangasPageInfo {
        val query = filters.findInstance<Filter.Title>()?.value?.trim()

        if (!query.isNullOrBlank()) {
            return searchNovels(query, page)
        }

        val sortFilter = filters.findInstance<Filter.Sort>()
        val categoryFilter = filters.findInstance<Filter.Select>()

        val sortIndex = sortFilter?.value?.index ?: 0
        val categoryIndex = categoryFilter?.value ?: 0

        val ordering = when (sortIndex) {
            0 -> "-num_chapters"
            1 -> "num_chapters"
            2 -> "english"
            3 -> "-english"
            else -> "-num_chapters"
        }

        val url = buildString {
            append("$apiUrl/api/novels/?")
            append("type=$categoryIndex")
            append("&ordering=$ordering")
            append("&page=$page")
        }

        val response = client.get(requestBuilder(url)).bodyAsText()
        return parseNovelListJson(response)
    }

    private suspend fun searchNovels(query: String, page: Int): MangasPageInfo {
        val url = "$apiUrl/api/novels/?type=0&ordering=-num_chapters&page=$page&search=${query.encodeURLParameter()}"
        val response = client.get(requestBuilder(url)).bodyAsText()
        return parseNovelListJson(response)
    }

    private fun parseNovelListJson(jsonText: String): MangasPageInfo =
        parseRewayatNovels(json.parseToJsonElement(jsonText).jsonObject)

    // Novel detail parsing from HTML
    override suspend fun getMangaDetails(manga: MangaInfo, commands: List<Command<*>>): MangaInfo {
        val detailFetch = commands.findInstance<Command.Detail.Fetch>()
        val document = if (detailFetch != null && detailFetch.html.isNotBlank()) {
            detailFetch.html.asJsoup()
        } else {
            client.get(requestBuilder(manga.key)).asJsoup()
        }

        val title = document.selectFirst("h1.primary--text span, h1")?.text()?.trim() ?: manga.title
        val author = document.selectFirst(".novel-author")?.text()?.trim() ?: manga.author
        val description = document.selectFirst("div.text-pre-line span")?.text()?.trim() ?: manga.description

        val script = document.selectFirst("script:containsData(__NUXT__)")?.data().orEmpty()
        val poster = Regex("""poster_url:"([^"]+)"""").find(script)?.groupValues?.get(1)
            ?.replace("\\u002F", "/")
        val cover = rewayatCover(poster).ifBlank { manga.cover }

        // Parse genres
        val mainGenres = document.select(".v-slide-group__content a").map { it.text().trim() }
        val statusWords = setOf("مكتملة", "متوقفة", "مستمرة")
        val statusChips = document.select("div.v-slide-group__content span.v-chip__content")
            .map { it.text().trim() }
            .filter { it in statusWords }

        val genres = (statusChips + mainGenres).filter { it.isNotBlank() }

        // Parse status
        val statusText = statusChips.firstOrNull() ?: ""
        val status = when (statusText) {
            "مكتملة" -> MangaInfo.COMPLETED
            "مستمرة" -> MangaInfo.ONGOING
            "متوقفة" -> MangaInfo.ON_HIATUS
            else -> MangaInfo.UNKNOWN
        }

        return manga.copy(
            title = title,
            author = author,
            description = description,
            cover = cover,
            genres = genres,
            status = status,
        )
    }

    // Chapter list fetching via API with pagination
    override suspend fun getChapterList(manga: MangaInfo, commands: List<Command<*>>): List<ChapterInfo> {
        val captured = commands.findInstance<Command.Chapter.Fetch>()?.html
        if (!captured.isNullOrBlank()) {
            val rows = parseChaptersFromHtml(captured.asJsoup())
            if (rows.isNotEmpty()) return rows
        }

        // The HTML tab only shows the current page and may omit the chapter count.
        // Follow the API's next flag, keeping requests on the configured HTTPS host.
        val slug = manga.key.substringAfter("/novel/").substringBefore('/').substringBefore('?')
        val chapters = linkedMapOf<Int, ChapterInfo>()
        var page = 1
        while (true) {
            val url = "$apiUrl/api/chapters/$slug/?ordering=number&page=$page"
            val response = json.parseToJsonElement(client.get(requestBuilder(url)).bodyAsText()).jsonObject
            val size = chapters.size
            response["results"]?.jsonArray.orEmpty().forEach { row ->
                val obj = row.jsonObject
                val number = obj["number"]?.jsonPrimitive?.intOrNull ?: return@forEach
                chapters[number] = ChapterInfo(
                    name = obj.string("title") ?: "Chapter $number",
                    key = "$baseUrl/novel/$slug/$number",
                    number = number.toFloat(),
                )
            }
            if (chapters.size == size || response.string("next") == null) break
            page++
        }
        return chapters.values.toList()
    }

    private fun parseChaptersFromHtml(document: com.fleeksoft.ksoup.nodes.Document): List<ChapterInfo> {
        return document.select(".chapter-list li a, ul.chapters li a").mapNotNull { element ->
            val name = element.text().trim().takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val href = element.attr("href")
            val chapterNum = href.substringBefore('?').trimEnd('/').substringAfterLast('/').toIntOrNull()
                ?: return@mapNotNull null
            ChapterInfo(
                name = name,
                key = if (href.startsWith("http")) href else "$baseUrl$href",
                number = chapterNum.toFloat(),
            )
        }
    }

    // Chapter content fetching via API
    override suspend fun getPageList(chapter: ChapterInfo, commands: List<Command<*>>): List<Page> {
        val contentFetch = commands.findInstance<Command.Content.Fetch>()
        if (contentFetch != null && contentFetch.html.isNotBlank()) {
            val pages = parseContentFromHtml(contentFetch.html.asJsoup())
            if (pages.isNotEmpty()) return pages
        }

        // Extract chapter path: /novel/slug/number -> slug/number
        val path = chapter.key.substringAfter("/novel/").substringBefore('?').trimEnd('/')
        val apiChapterUrl = "$apiUrl/api/chapters/$path/"

        val response = client.get(requestBuilder(apiChapterUrl)).bodyAsText()
        val jsonElement = json.parseToJsonElement(response).jsonObject
        val contentArray = jsonElement["content"]?.jsonArray ?: return emptyList()

        return rewayatParagraphs(contentArray).map { Text(it) }
    }

    private fun parseContentFromHtml(document: com.fleeksoft.ksoup.nodes.Document): List<Page> {
        return document.select(".chapter-content p, .content p")
            .map { it.text().trim() }
            .filter { it.isNotBlank() }
            .map { Text(it) }
    }

    override fun HttpRequestBuilder.headersBuilder(block: HeadersBuilder.() -> Unit) {
        headers {
            append(HttpHeaders.UserAgent, "Mozilla/5.0 (Linux; Android 11; Pixel 5) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36")
            append(HttpHeaders.Referrer, baseUrl)
            append(HttpHeaders.Accept, "application/json, text/html, */*")
            block()
        }
    }

    // Declarative fetchers as fallback
    override val exploreFetchers: List<BaseExploreFetcher>
        get() = listOf(
            BaseExploreFetcher(
                "Latest",
                endpoint = "/",
                selector = ".novel-item",
                nameSelector = ".title",
                linkSelector = "a",
                linkAtt = "href",
                coverSelector = "img",
                coverAtt = "src",
                addBaseUrlToLink = true,
            ),
        )

    override val detailFetcher: Detail
        get() = SourceFactory.Detail(
            nameSelector = "h1.primary--text span",
            coverSelector = "img",
            coverAtt = "src",
            descriptionSelector = "div.text-pre-line span",
            authorBookSelector = ".novel-author",
            categorySelector = ".v-slide-group__content a",
        )

    override val chapterFetcher: Chapters
        get() = SourceFactory.Chapters(
            selector = ".chapter-list li",
            nameSelector = "a",
            linkSelector = "a",
            linkAtt = "href",
            addBaseUrlToLink = true,
        )

    override val contentFetcher: Content
        get() = SourceFactory.Content(
            pageContentSelector = ".chapter-content p",
        )
}
