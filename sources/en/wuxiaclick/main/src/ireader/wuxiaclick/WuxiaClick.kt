package ireader.wuxiaclick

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
import tachiyomix.annotations.Extension

@Extension
abstract class WuxiaClick(deps: Dependencies) : SourceFactory(deps) {
    override val lang = "en"
    override val baseUrl = "https://wuxia.click"
    override val id = 92L
    override val name = "WuxiaClick"

    private class Popular : Listing("Popular")
    private class Latest : Listing("Latest")
    private class Rating : Listing("Rating")

    override fun getListings(): List<Listing> = listOf(Popular(), Latest(), Rating())

    override fun getFilters(): FilterList = listOf(
        Filter.Title(),
        Filter.Sort("Sort By:", arrayOf("Latest", "Popular", "Rating")),
    )

    override fun getCommands(): CommandList = listOf(
        Command.Detail.Fetch(),
        Command.Chapter.Fetch(),
        Command.Content.Fetch(),
    )

    private fun JsonObject.text(key: String): String =
        (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()

    private fun JsonObject.rows(key: String): List<JsonObject> =
        (this[key] as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()

    // The public pages include the listing, table of contents and reader in their Next.js data.
    private suspend fun properties(key: String, supplied: String? = null): JsonObject {
        val html = if (!supplied.isNullOrBlank()) supplied else {
            val response = client.get(requestBuilder(getAbsoluteUrl(key)))
            check(response.status.isSuccess()) { "WuxiaClick returned HTTP ${response.status.value}" }
            response.bodyAsText()
        }
        val data = Ksoup.parse(html).selectFirst("script#__NEXT_DATA__")?.data()
            ?: error("WuxiaClick did not return a reader page")
        return Json.parseToJsonElement(data).jsonObject["props"]?.jsonObject?.get("pageProps")?.jsonObject
            ?: error("WuxiaClick page data is missing")
    }

    private fun JsonObject.manga(): MangaInfo? {
        val slug = text("slug").ifBlank { return null }
        val title = text("title").ifBlank { return null }
        val coverKey = text("coverKey")
        val cover = if (coverKey.isNotBlank()) {
            "https://cdn.wuxiaworld.eu/$coverKey-480.webp"
        } else {
            text("coverOriginal").takeIf { it.startsWith("https://") }.orEmpty()
        }
        return MangaInfo(
            key = "$baseUrl/novel/$slug",
            title = title,
            cover = cover,
            author = (get("author") as? JsonObject)?.text("name").orEmpty().ifBlank { text("authorName") },
            description = text("description"),
            genres = rows("genres").map { it.text("name") }.filter { it.isNotBlank() },
            status = when (text("status")) {
                "COMPLETED" -> MangaInfo.COMPLETED
                "ONGOING" -> MangaInfo.ONGOING
                "HIATUS" -> MangaInfo.ON_HIATUS
                else -> MangaInfo.UNKNOWN
            },
        )
    }

    override suspend fun getMangaList(sort: Listing?, page: Int): MangasPageInfo =
        list(page, "", sort?.name?.lowercase() ?: "popular")

    override suspend fun getMangaList(filters: FilterList, page: Int): MangasPageInfo {
        val query = filters.findInstance<Filter.Title>()?.value.orEmpty().trim()
        val sort = when (filters.findInstance<Filter.Sort>()?.value?.index) {
            1 -> "popular"
            2 -> "rating"
            else -> "latest"
        }
        return list(page, query, sort)
    }

    private suspend fun list(page: Int, query: String, sort: String): MangasPageInfo {
        val listing = (if (query.isBlank()) {
            properties("/browse?order_by=$sort&page=$page")["listing"]
        } else {
            properties("/search/${query.encodeURLParameter()}?page=$page")["result"]
        }) as? JsonObject ?: error("WuxiaClick did not return a listing")
        val books = listing.rows("items").mapNotNull { it.manga() }
        val current = listing.text("page").toIntOrNull() ?: page
        val last = listing.text("totalPages").toIntOrNull() ?: current
        return MangasPageInfo(books, books.isNotEmpty() && current < last)
    }

    override suspend fun getMangaDetails(manga: MangaInfo, commands: List<Command<*>>): MangaInfo {
        val props = properties(manga.key, commands.findInstance<Command.Detail.Fetch>()?.html)
        val book = (props["novel"] as? JsonObject)?.manga() ?: error("WuxiaClick did not return a book")
        return book.copy(key = manga.key, cover = book.cover.ifBlank { manga.cover })
    }

    override suspend fun getChapterList(manga: MangaInfo, commands: List<Command<*>>): List<ChapterInfo> {
        val first = properties(manga.key, commands.findInstance<Command.Chapter.Fetch>()?.html)
        val slug = first["novel"]?.jsonObject?.text("slug").orEmpty().ifBlank {
            manga.key.substringBefore('?').trimEnd('/').substringAfterLast('/')
        }
        val toc = first["toc"]?.jsonObject ?: error("WuxiaClick did not return a chapter list")
        val current = toc["range"]?.jsonObject?.text("page")?.toIntOrNull() ?: 1
        val pages = toc.rows("ranges").mapNotNull { it.text("page").toIntOrNull() }.toSet() + current
        val chapters = mutableListOf<ChapterInfo>()
        for (page in pages.sorted()) {
            val chunk = if (page == current) toc else {
                val next = properties("/novel/$slug?page=$page")
                next["toc"]?.jsonObject ?: error("WuxiaClick did not return chapter page $page")
            }
            // Position numbers can have gaps and differ from the translated title.
            for (row in chunk.rows("items")) {
                val number = row.text("number").toIntOrNull() ?: continue
                chapters.add(ChapterInfo(
                    key = "$baseUrl/chapter/$slug-$number",
                    name = row.text("title").ifBlank { "Chapter $number" },
                    number = number.toFloat(),
                    dateUpload = Instant.parseOrNull(row.text("createdAt"))?.toEpochMilliseconds() ?: 0L,
                ))
            }
        }
        return chapters.distinctBy { it.key }.sortedBy { it.number }
    }

    override suspend fun getPageList(chapter: ChapterInfo, commands: List<Command<*>>): List<Page> {
        val props = properties(chapter.key, commands.findInstance<Command.Content.Fetch>()?.html)
        val data = props["data"]?.jsonObject?.get("chapter")?.jsonObject
            ?: error("WuxiaClick did not return a chapter")
        return (data["paragraphs"] as? JsonArray).orEmpty().mapNotNull { element ->
            val line = (element as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            if (line.isBlank()) null else Text(line)
        }
    }
}
