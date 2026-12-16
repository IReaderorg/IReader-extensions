package ireader.novelbuddy.shared

import com.fleeksoft.ksoup.Ksoup
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.encodeURLParameter
import io.ktor.http.isSuccess
import ireader.core.source.Dependencies
import ireader.core.source.SourceFactory
import ireader.core.source.findInstance
import ireader.core.source.model.*
import kotlinx.serialization.json.*
import kotlin.time.Instant

/** The original NovelBuddy and NovelFull.me packages share the same public catalogue. */
abstract class NovelBuddySource(deps: Dependencies) : SourceFactory(deps) {
    override val lang: String get() = "en"
    override val baseUrl: String get() = "https://novelbuddy.me"

    private class Popular : Listing("Popular")
    private class Latest : Listing("Latest")

    private val sorts = listOf("views", "latest", "newest", "alphabetical", "rating", "popular", "chapters")
    private val statuses = listOf("", "ongoing", "completed", "hiatus", "cancelled")

    override fun getListings(): List<Listing> = listOf(Popular(), Latest())

    override fun getFilters(): FilterList = listOf(
        Filter.Title(),
        Filter.Sort("Order by", arrayOf("Views", "Updated", "Added", "Name", "Rating", "Most followed", "Chapters")),
        Filter.Select("Status", arrayOf("All", "Ongoing", "Completed", "Hiatus", "Cancelled")),
    )

    override fun getCommands(): CommandList = listOf(
        Command.Detail.Fetch(),
        Command.Chapter.Fetch(),
        Command.Content.Fetch(),
    )

    private suspend fun fetch(url: String): String {
        val response = client.get(requestBuilder(url))
        check(response.status.isSuccess()) { "NovelBuddy returned HTTP ${response.status.value}" }
        return response.bodyAsText()
    }

    private fun JsonObject.text(key: String): String =
        (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()

    private fun JsonObject.rows(key: String): List<JsonObject> =
        (this[key] as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()

    private fun JsonObject.names(key: String): List<String> =
        rows(key).map { it.text("name") }.filter { it.isNotBlank() }.distinct()

    private fun properties(html: String): JsonObject {
        val data = Ksoup.parse(html).selectFirst("script#__NEXT_DATA__")?.data()
            ?: error("NovelBuddy did not return a reader page")
        return Json.parseToJsonElement(data).jsonObject["props"]?.jsonObject?.get("pageProps")?.jsonObject
            ?: error("NovelBuddy page data is missing")
    }

    private fun String.decoded(): String = if ('&' in this || '<' in this) Ksoup.parse(this).text() else this

    private fun JsonObject.manga(): MangaInfo? {
        if (text("isDeleted") == "true") return null
        val path = titlePath.find(text("url"))?.groupValues?.get(1) ?: return null
        val title = text("name").takeIf { it.isNotBlank() } ?: return null
        return MangaInfo(
            key = "$baseUrl/titles/$path",
            title = title.decoded(),
            author = names("authors").joinToString(", "),
            description = text("summary").decoded(),
            genres = names("genres"),
            cover = text("cover").let { if (it.startsWith("//")) "https:$it" else it },
            status = when (text("status").lowercase()) {
                "ongoing" -> MangaInfo.ONGOING
                "completed" -> MangaInfo.COMPLETED
                "hiatus" -> MangaInfo.ON_HIATUS
                "cancelled" -> MangaInfo.CANCELLED
                else -> MangaInfo.UNKNOWN
            },
        )
    }

    override suspend fun getMangaList(sort: Listing?, page: Int): MangasPageInfo {
        val section = if (sort?.name == "Latest") "latest" else "popular"
        return catalogue("$baseUrl/$section?page=$page")
    }

    override suspend fun getMangaList(filters: FilterList, page: Int): MangasPageInfo {
        val query = filters.findInstance<Filter.Title>()?.value.orEmpty().trim()
        val sort = filters.findInstance<Filter.Sort>()?.value?.index?.let { sorts.getOrNull(it) }
        val status = statuses.getOrNull(filters.findInstance<Filter.Select>()?.value ?: 0).orEmpty()
        if (query.isEmpty() && sort == null && status.isEmpty()) return getMangaList(null, page)
        val url = buildString {
            append("$baseUrl/search?q=${query.encodeURLParameter()}&page=$page")
            if (sort != null) append("&sort=$sort")
            if (status.isNotEmpty()) append("&status=$status")
        }
        return catalogue(url)
    }

    private suspend fun catalogue(url: String): MangasPageInfo {
        val props = properties(fetch(url))
        val search = "ssrItems" in props
        val rows = props.rows(if (search) "ssrItems" else "items")
        val pager = props[if (search) "ssrPagination" else "pagination"] as? JsonObject
        val novels = rows.mapNotNull { it.manga() }.distinctBy { it.key }
        return MangasPageInfo(novels, pager?.text("has_next") == "true" && novels.isNotEmpty())
    }

    // Old keys sometimes contain two concatenated hosts. Only the path identifies the work.
    private val titlePath = Regex("""(?:^|/)titles/([A-Za-z0-9]+(?:-[^/?#]+)?)(?:/([^/?#]+))?""")
    private val legacyPath = Regex("""(?:^|/)novel/([^/?#]+)(?:/([^/?#]+))?""")
    private val chapterNumber = Regex("""(?:^|-)chapter-?(\d+(?:\.\d+)?)(?:-|$)""", RegexOption.IGNORE_CASE)

    private suspend fun title(key: String): String {
        titlePath.find(key)?.let { return it.groupValues[1] }
        val slug = legacyPath.find(key)?.groupValues?.get(1) ?: error("Unrecognized NovelBuddy title link")
        val query = slug.removePrefix("mtl-").replace('-', ' ').encodeURLParameter()
        val result = properties(fetch("$baseUrl/search?q=$query&page=1"))
        // The search is fuzzy. Never choose the first hit unless its slug actually matches.
        val work = result.rows("ssrItems").firstOrNull { it.text("slug").equals(slug, ignoreCase = true) }
        return titlePath.find(work?.text("url").orEmpty())?.groupValues?.get(1)
            ?: error("NovelBuddy no longer lists this title. Search for it again to update your library.")
    }

    override suspend fun getMangaDetails(manga: MangaInfo, commands: List<Command<*>>): MangaInfo {
        val html = commands.findInstance<Command.Detail.Fetch>()?.html?.takeIf { it.isNotBlank() }
            ?: fetch("$baseUrl/titles/${title(manga.key)}")
        val details = (properties(html)["initialManga"] as? JsonObject)?.manga() ?: return manga
        return details.copy(
            author = details.author.ifBlank { manga.author },
            description = details.description.ifBlank { manga.description },
            genres = details.genres.ifEmpty { manga.genres },
            cover = details.cover.ifBlank { manga.cover },
        )
    }

    private suspend fun allChapters(book: String): List<JsonObject> {
        // The HTML contains at most 50 rows. The public reader requests the complete set once.
        val id = book.substringBefore('-')
        val body = fetch("https://api.novelbuddy.me/titles/$id/chapters")
        val response = Json.parseToJsonElement(body).jsonObject
        val data = response["data"] as? JsonObject
        check(data?.get("chapters") is JsonArray) { "NovelBuddy did not return the chapter list" }
        return data.rows("chapters")
    }

    private fun chapterUrl(book: String, row: JsonObject): String? {
        val path = titlePath.find(row.text("url")) ?: return null
        if (path.groupValues[1] != book || path.groupValues[2].isEmpty()) return null
        return "$baseUrl/titles/$book/${path.groupValues[2]}"
    }

    override suspend fun getChapterList(manga: MangaInfo, commands: List<Command<*>>): List<ChapterInfo> {
        val html = commands.findInstance<Command.Chapter.Fetch>()?.html?.takeIf { it.isNotBlank() }
        val work = html?.let { properties(it)["initialManga"] as? JsonObject }
        val book = titlePath.find(work?.text("url").orEmpty())?.groupValues?.get(1) ?: title(manga.key)
        val preview = work?.rows("chapters").orEmpty()
        val total = (work?.get("stats") as? JsonObject)?.text("chaptersCount")?.toIntOrNull()
        val rows = if (preview.isNotEmpty() && preview.size == total) preview else allChapters(book)
        return rows.asReversed().mapNotNull { row ->
            val key = chapterUrl(book, row) ?: return@mapNotNull null
            val number = row.text("number")
            val date = row.text("updated_at").ifBlank { row.text("updatedAt") }
            ChapterInfo(
                key = key,
                name = row.text("name").ifBlank { "Chapter $number" }.decoded(),
                number = number.toFloatOrNull() ?: -1f,
                dateUpload = Instant.parseOrNull(date)?.toEpochMilliseconds() ?: 0L,
            )
        }.distinctBy { it.key }
    }

    private suspend fun readerUrl(key: String): String {
        val current = titlePath.find(key)
        if (current != null && current.groupValues[2].isNotEmpty()) {
            return "$baseUrl/titles/${current.groupValues[1]}/${current.groupValues[2]}"
        }
        val chapter = legacyPath.find(key)?.groupValues?.get(2)?.takeIf { it.isNotBlank() }
            ?: error("Unrecognized NovelBuddy chapter link")
        val book = title(key)
        val rows = allChapters(book)
        val number = chapterNumber.find(chapter)?.groupValues?.get(1)?.toFloatOrNull()
        val row = rows.firstOrNull { it.text("slug") == chapter }
            ?: number?.let { n -> rows.singleOrNull { it.text("number").toFloatOrNull() == n } }
        return row?.let { chapterUrl(book, it) }
            ?: error("NovelBuddy no longer lists this chapter. Refresh the book's chapter list.")
    }

    override suspend fun getPageList(chapter: ChapterInfo, commands: List<Command<*>>): List<Page> {
        val html = commands.findInstance<Command.Content.Fetch>()?.html?.takeIf { it.isNotBlank() }
            ?: fetch(readerUrl(chapter.key))
        val content = (properties(html)["initialChapter"] as? JsonObject)?.text("content")
        if (content.isNullOrBlank()) return emptyList()
        val doc = Ksoup.parse(content)
        doc.select("script, style, noscript, iframe").remove()
        val pages = doc.select("p, img").mapNotNull { node ->
            if (node.tagName() == "img") {
                val src = node.attr("data-src").ifBlank { node.attr("src") }
                when {
                    src.startsWith("//") -> ImageUrl("https:$src")
                    src.startsWith("/") -> ImageUrl("$baseUrl$src")
                    src.startsWith("https://") || src.startsWith("http://") -> ImageUrl(src)
                    else -> null
                }
            } else {
                node.text().trim().takeIf { it.isNotEmpty() }?.let { Text(it) }
            }
        }
        return pages.ifEmpty {
            doc.wholeText().lines().map { it.trim() }.filter { it.isNotBlank() }.map { Text(it) }
        }
    }
}
