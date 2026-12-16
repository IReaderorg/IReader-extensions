package ireader.tunovelaligera

import com.fleeksoft.ksoup.Ksoup
import com.fleeksoft.ksoup.nodes.Document
import io.ktor.client.request.get
import ireader.core.source.Dependencies
import ireader.core.source.asJsoup
import ireader.core.source.findInstance
import ireader.core.source.model.ChapterInfo
import ireader.core.source.model.Command
import ireader.core.source.model.MangaInfo
import ireader.madara.MadaraNovelArchive
import tachiyomix.annotations.AutoSourceId
import tachiyomix.annotations.Extension

private const val SITE = "https://tunovelaligera.com"
internal const val TU_NOVELA_PARAGRAPHS = ".entry-content_wrap > p, .reading-content > .text-left > p"

@Extension
@AutoSourceId(seed = "TuNovelaLigera")
abstract class TuNovelaLigera(deps: Dependencies) : MadaraNovelArchive(
    deps = deps,
    id = TuNovelaLigeraSourceId.ID,
    site = SITE,
    name = "Tu Novela Ligera",
    lang = "es",
    archive = "novelas",
    paragraphs = TU_NOVELA_PARAGRAPHS,
) {
    override suspend fun getChapterList(manga: MangaInfo, commands: List<Command<*>>): List<ChapterInfo> {
        val book = manga.key.substringBefore('?').substringBefore('#').trimEnd('/') + "/"
        require(book.startsWith("$SITE/novelas/")) { "Invalid Tu Novela Ligera book" }
        val supplied = commands.findInstance<Command.Chapter.Fetch>()?.html?.takeIf { it.isNotBlank() }
        val first = supplied?.let { Ksoup.parse(it) }
            ?: client.get(requestBuilder("${book}?lcp_page0=1")).asJsoup()
        return tuNovelaChapters(book, first) { url -> client.get(requestBuilder(url)).asJsoup() }
    }
}

private val chapterNumber = Regex("""cap[ií]tulo\s+(\d+(?:[.,]\d+)?)""", RegexOption.IGNORE_CASE)

internal suspend fun tuNovelaChapters(
    book: String,
    first: Document,
    fetch: suspend (String) -> Document
): List<ChapterInfo> {
    val chapters = linkedMapOf<String, ChapterInfo>()
    var page = 1
    var doc = first
    while (true) {
        val previousSize = chapters.size
        // The numeric page links are siblings of the chapter list in a separate lcp_paginator.
        for (link in doc.select("ul[id^=lcp_instance_] > li > a[href]")) {
            val href = link.attr("href").trim()
            val key = if (href.startsWith('/')) "$SITE$href" else href
            val title = link.text().trim()
            if (!key.startsWith("$SITE/") || key.startsWith(book) || title.isEmpty()) continue
            val number = chapterNumber.find(title)?.groupValues?.get(1)?.replace(',', '.')?.toFloatOrNull()
            chapters[key] = ChapterInfo(key = key, name = title, number = number ?: -1f)
        }
        check(page == 1 || chapters.size > previousSize) { "Missing chapter index page $page" }
        val next = doc.selectFirst("a.lcp_nextlink[href]")?.attr("href") ?: break
        page++
        check(next.substringAfter("lcp_page0=").substringBefore('&').toIntOrNull() == page) {
            "Unexpected chapter index page"
        }
        doc = fetch("${book}?lcp_page0=$page")
    }
    return chapters.values.toList()
}
