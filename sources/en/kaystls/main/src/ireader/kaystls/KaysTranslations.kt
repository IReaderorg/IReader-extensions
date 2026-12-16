package ireader.kaystls

import com.fleeksoft.ksoup.Ksoup
import com.fleeksoft.ksoup.nodes.Document
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.Parameters
import ireader.core.source.Dependencies
import ireader.core.source.SourceFactory
import ireader.core.source.findInstance
import ireader.core.source.model.ChapterInfo
import ireader.core.source.model.Command
import ireader.core.source.model.CommandList
import ireader.core.source.model.Filter
import ireader.core.source.model.FilterList
import ireader.core.source.model.Listing
import ireader.core.source.model.MangaInfo
import ireader.core.source.model.MangasPageInfo
import ireader.core.source.model.Page
import ireader.core.source.model.Text
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import tachiyomix.annotations.AutoSourceId
import tachiyomix.annotations.Extension

@Extension
@AutoSourceId(seed = "KaysTranslations")
abstract class KaysTranslations(deps: Dependencies) : SourceFactory(deps) {
    override val name = "Kay's Translations"
    override val lang = "en"
    override val baseUrl = "https://kaystls.site"

    private class Popular : Listing("Popular")
    private class Updated : Listing("Latest free chapters")

    override fun getListings(): List<Listing> = listOf(Popular(), Updated())
    override fun getFilters(): FilterList = listOf(Filter.Title())
    override fun getCommands(): CommandList = listOf(
        Command.Detail.Fetch(), Command.Chapter.Fetch(), Command.Content.Fetch()
    )

    private suspend fun document(url: String, html: String? = null): Document {
        val body = html?.takeIf { it.isNotBlank() } ?: client.get(requestBuilder(url)).bodyAsText()
        return Ksoup.parse(body, url)
    }

    private suspend fun submit(form: Parameters) =
        Json.parseToJsonElement(client.submitForm("$baseUrl/wp-admin/admin-ajax.php", form).bodyAsText())

    override suspend fun getMangaList(sort: Listing?, page: Int): MangasPageInfo {
        val browse = document("$baseUrl/browse/")
        if (sort !is Updated && page == 1) return parseGrid(browse, page)

        val nonce = browse.selectFirst("#kay-browse-grid[data-nonce]")?.attr("data-nonce")
        check(!nonce.isNullOrBlank()) { "Kay's browse form is missing" }
        val response = submit(Parameters.build {
            append("action", "kay_browse_query")
            append("_wpnonce", nonce)
            append("status", "all")
            append("sort", if (sort is Updated) "updated_free" else "popular")
            append("page", page.toString())
        }).jsonObject
        val cards = response.getValue("html").jsonPrimitive.content
        val pagination = response.getValue("pagination").jsonPrimitive.content
        return parseGrid(Ksoup.parse(cards + pagination, baseUrl), page)
    }

    private fun parseGrid(doc: Document, page: Int): MangasPageInfo {
        val books = doc.select("article.kay-card").mapNotNull { card ->
            val link = card.selectFirst(".kay-card-title a[href]") ?: return@mapNotNull null
            MangaInfo(
                key = link.absUrl("href"),
                title = link.text(),
                cover = card.selectFirst(".kay-card-thumb img")?.absUrl("src").orEmpty()
            )
        }.distinctBy { it.key }
        val more = doc.select(".kay-pg[data-page]").any { (it.attr("data-page").toIntOrNull() ?: 0) > page }
        return MangasPageInfo(books, books.isNotEmpty() && more)
    }

    override suspend fun getMangaList(filters: FilterList, page: Int): MangasPageInfo {
        val query = filters.findInstance<Filter.Title>()?.value.orEmpty().trim()
        if (query.isEmpty()) return getMangaList(Popular(), page)
        if (page > 1 || query.length < 2) return MangasPageInfo(emptyList(), false)

        // WordPress's default search also returns hundreds of individual chapter pages.
        val results = submit(Parameters.build {
            append("action", "kay_series_search")
            append("q", query)
        }).jsonArray
        val books = results.map { it.jsonObject }.map { series ->
            MangaInfo(
                key = series.getValue("url").jsonPrimitive.content,
                title = series.getValue("title").jsonPrimitive.content,
                cover = series["image"]?.jsonPrimitive?.contentOrNull.orEmpty()
            )
        }.distinctBy { it.key }
        return MangasPageInfo(books, false)
    }

    private fun seriesData(doc: Document): JsonObject {
        val script = doc.selectFirst("script#kay-series-toc-js-js-after")?.data().orEmpty()
        val data = script.substringAfter("window.KaySeriesTOCData =", "").trimStart()
            .substringBefore('\n').trim().removeSuffix(";")
        check(data.isNotBlank()) { "Kay's table of contents is missing" }
        return Json.parseToJsonElement(data).jsonObject
    }

    override suspend fun getMangaDetails(manga: MangaInfo, commands: List<Command<*>>): MangaInfo {
        val doc = document(manga.key, commands.findInstance<Command.Detail.Fetch>()?.html)
        val description = doc.select(".entry-content .wp-block-column > p.wp-block-paragraph")
            .filter { it.selectFirst("a[href*=novelupdates.com]") == null }
            .map { it.text().trim() }.filter { it.isNotEmpty() }.joinToString("\n")
        return manga.copy(
            title = doc.selectFirst(".entry-content .wp-block-column > h1")?.text() ?: manga.title,
            cover = doc.selectFirst(".entry-content .wp-block-cover img")?.absUrl("src") ?: manga.cover,
            description = description.ifBlank { manga.description },
            status = when (seriesData(doc)["statusKey"]?.jsonPrimitive?.content) {
                "ongoing" -> MangaInfo.ONGOING
                "completed" -> MangaInfo.COMPLETED
                "hiatus" -> MangaInfo.ON_HIATUS
                "dropped" -> MangaInfo.CANCELLED
                else -> manga.status
            }
        )
    }

    private val volume = Regex("""/v(\d+)c\d+""", RegexOption.IGNORE_CASE)

    override suspend fun getChapterList(manga: MangaInfo, commands: List<Command<*>>): List<ChapterInfo> {
        val doc = document(manga.key, commands.findInstance<Command.Chapter.Fetch>()?.html)
        // The legacy WordPress menu is incomplete. Kay's pager slices this full array client-side.
        val data = seriesData(doc)
        val locked = data.getValue("numLocked").jsonPrimitive.int
        val chapters = data.getValue("chapters").jsonArray.map { it.jsonObject }
            .sortedWith(compareBy({ it.getValue("ts").jsonPrimitive.long }, { it.getValue("id").jsonPrimitive.long }))
            .dropLast(locked)
        return chapters.distinctBy { it["href"] }.mapIndexed { index, row ->
            val href = row.getValue("href").jsonPrimitive.content
            val title = row.getValue("title").jsonPrimitive.content.replace("&nbsp;", " ").trim()
                .ifEmpty { "Chapter ${index + 1}" }
            val part = volume.find(href)?.groupValues?.get(1)
            ChapterInfo(
                key = href,
                name = if (part != null && !title.startsWith("Volume ", true)) "Volume $part $title" else title,
                number = (index + 1).toFloat(),
                dateUpload = row.getValue("ts").jsonPrimitive.long * 1000L
            )
        }
    }

    override suspend fun getPageList(chapter: ChapterInfo, commands: List<Command<*>>): List<Page> {
        val doc = document(chapter.key, commands.findInstance<Command.Content.Fetch>()?.html)
        return doc.select(".entry-content .wp-block-column > p.wp-block-paragraph")
            .map { it.text().trim() }.filter { it.isNotEmpty() }.map { Text(it) }
    }
}
