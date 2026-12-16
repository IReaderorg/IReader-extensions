package ireader.internetarchive

import com.fleeksoft.ksoup.Ksoup
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.encodeURLParameter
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
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import tachiyomix.annotations.AutoSourceId
import tachiyomix.annotations.Extension

@Extension
@AutoSourceId(seed = "InternetArchive")
abstract class InternetArchive(deps: Dependencies) : SourceFactory(deps) {
    override val name = "Internet Archive"
    override val lang = "en"
    override val baseUrl = "https://archive.org"

    private class Gutenberg : Listing("Project Gutenberg")
    private class Scans : Listing("Scanned texts")

    override fun getListings(): List<Listing> = listOf(Gutenberg(), Scans())
    override fun getFilters(): FilterList = listOf(Filter.Title())
    override fun getCommands(): CommandList = emptyList()

    private val identifier = Regex("[A-Za-z0-9][A-Za-z0-9._-]*")
    private val gutenberg = "collection:gutenberg AND format:\"Text\""
    private val scans = "format:\"DjVuTXT\""

    // The archive can return a string or an array for the same metadata field.
    private fun JsonObject.field(key: String): String = when (val node = get(key)) {
        is JsonPrimitive -> node.contentOrNull.orEmpty()
        is JsonArray -> node.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.joinToString(", ")
        else -> ""
    }.trim()

    private fun JsonObject.flag(key: String) = field(key).lowercase() in listOf("true", "1", "yes")

    private suspend fun json(url: String) =
        Json.parseToJsonElement(client.get(requestBuilder(url)).bodyAsText()).jsonObject

    override suspend fun getMangaList(sort: Listing?, page: Int): MangasPageInfo =
        search(if (sort is Scans) scans else gutenberg, page)

    override suspend fun getMangaList(filters: FilterList, page: Int): MangasPageInfo {
        val title = filters.findInstance<Filter.Title>()?.value.orEmpty().trim()
        if (title.isBlank()) return search(gutenberg, page)
        val escaped = title.replace("\\", "\\\\").replace("\"", "\\\"")
        return search("(($gutenberg) OR $scans) AND title:\"$escaped\"", page)
    }

    private suspend fun search(filter: String, page: Int): MangasPageInfo {
        val query = "mediatype:texts AND -access-restricted-item:true AND $filter"
        val response = json(
            "$baseUrl/advancedsearch.php?q=${query.encodeURLParameter()}" +
                "&fl[]=identifier&fl[]=title&fl[]=creator&fl[]=description" +
                "&rows=20&page=${page.coerceAtLeast(1)}&sort[]=downloads%20desc&output=json"
        ).getValue("response").jsonObject
        val docs = response["docs"] as? JsonArray ?: return MangasPageInfo(emptyList(), false)
        val books = docs.filterIsInstance<JsonObject>().mapNotNull { it.book() }.distinctBy { it.key }
        val start = response.field("start").toLongOrNull() ?: 0L
        val count = response.field("numFound").toLongOrNull() ?: 0L
        return MangasPageInfo(books, docs.isNotEmpty() && start + docs.size < count)
    }

    private fun JsonObject.book(): MangaInfo? {
        val id = field("identifier")
        val title = field("title")
        if (title.isEmpty() || !identifier.matches(id) || flag("access-restricted-item")) return null
        return MangaInfo(
            key = "$baseUrl/details/$id",
            title = title,
            author = field("creator"),
            cover = "$baseUrl/services/img/$id",
            description = Ksoup.parse(field("description")).text(),
            status = MangaInfo.COMPLETED,
        )
    }

    private suspend fun metadata(manga: MangaInfo): JsonObject? {
        val id = manga.key.removePrefix("$baseUrl/details/")
        if (!identifier.matches(id)) return null
        val result = json("$baseUrl/metadata/$id")
        val metadata = result["metadata"] as? JsonObject ?: return null
        if (metadata.field("identifier") != id || metadata.flag("access-restricted-item") ||
            metadata.field("mediatype") != "texts" || result.flag("is_dark")
        ) return null
        return result
    }

    override suspend fun getMangaDetails(manga: MangaInfo, commands: List<Command<*>>): MangaInfo =
        metadata(manga)?.get("metadata")?.jsonObject?.book() ?: manga

    override suspend fun getChapterList(manga: MangaInfo, commands: List<Command<*>>): List<ChapterInfo> {
        val files = metadata(manga)?.get("files") as? JsonArray ?: return emptyList()
        // A scan and its alternate encodings represent the same book. Prefer
        // a single complete Gutenberg text to OCR, metadata and older encodings.
        val file = files.filterIsInstance<JsonObject>().filter { entry ->
            val name = entry.field("name")
            val size = entry.field("size").toLongOrNull() ?: return@filter false
            !entry.flag("private") && entry.field("format") in listOf("Text", "DjVuTXT") &&
                size in 1..(12L * 1024 * 1024) && name.endsWith(".txt", ignoreCase = true) &&
                !name.endsWith("_meta.txt") && '/' !in name && '\\' !in name
        }.minByOrNull { entry ->
            val name = entry.field("name")
            when {
                name.startsWith("pg") || name.endsWith("-0.txt") -> 0
                entry.field("format") == "DjVuTXT" -> 2
                name.endsWith("-8.txt") -> 3
                else -> 1
            }
        } ?: return emptyList()
        val id = manga.key.substringAfterLast('/')
        val url = "$baseUrl/download/$id/${file.field("name").encodeURLParameter()}"
        return listOf(ChapterInfo(key = url, name = "Full text", number = 1f))
    }

    override suspend fun getPageList(chapter: ChapterInfo, commands: List<Command<*>>): List<Page> {
        if (!chapter.key.startsWith("$baseUrl/download/") || !chapter.key.endsWith(".txt", true)) {
            return emptyList()
        }
        val response = client.get(requestBuilder(chapter.key))
        if (response.status.value != 200 || response.headers["Content-Type"]?.contains("html", true) == true) {
            return emptyList()
        }
        val text = response.bodyAsText().removePrefix("\uFEFF").trim()
        if (text.startsWith("<!DOCTYPE", true) || text.startsWith("<html", true)) return emptyList()
        return text.replace("\r\n", "\n").replace('\r', '\n')
            .split(Regex("""\n[ \t]*\n+|\f"""))
            .mapNotNull { it.trim().takeIf(String::isNotEmpty)?.let(::Text) }
    }
}
