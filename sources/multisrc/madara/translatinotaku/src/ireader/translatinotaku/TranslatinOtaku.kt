package ireader.translatinotaku

import com.fleeksoft.ksoup.Ksoup
import com.fleeksoft.ksoup.nodes.Document
import io.ktor.client.request.forms.submitForm
import ireader.core.source.Dependencies
import ireader.core.source.asJsoup
import ireader.core.source.findInstance
import ireader.core.source.model.ChapterInfo
import ireader.core.source.model.Command
import ireader.core.source.model.MangaInfo
import ireader.madara.MadaraNovelArchive
import tachiyomix.annotations.AutoSourceId
import tachiyomix.annotations.Extension

private const val SITE = "https://translatinotaku.net"
internal const val TRANSLATIN_PARAGRAPHS = ".reading-content > .text-left > p, .reading-content > p"

@Extension
@AutoSourceId(seed = "TranslatinOtaku")
abstract class TranslatinOtaku(deps: Dependencies) : MadaraNovelArchive(
    deps = deps,
    id = TranslatinOtakuSourceId.ID,
    site = SITE,
    name = "TranslatinOtaku",
    lang = "en",
    archive = "novel",
    paragraphs = TRANSLATIN_PARAGRAPHS,
) {
    override suspend fun getChapterList(manga: MangaInfo, commands: List<Command<*>>): List<ChapterInfo> {
        val book = manga.key.substringBefore('?').substringBefore('#').trimEnd('/') + "/"
        require(book.startsWith("$SITE/novel/")) { "Invalid TranslatinOtaku book" }
        val supplied = commands.findInstance<Command.Chapter.Fetch>()?.html
        if (!supplied.isNullOrBlank()) {
            val chapters = translatinChapters(book, Ksoup.parse(supplied))
            if (chapters.isNotEmpty()) return chapters
        }
        // This theme serves the chapter HTML from the book's own POST endpoint.
        val document = client.submitForm(url = "${book}ajax/chapters/") { headersBuilder() }.asJsoup()
        return translatinChapters(book, document)
    }
}

internal fun translatinChapters(book: String, doc: Document): List<ChapterInfo> =
    doc.select("li.wp-manga-chapter").mapNotNull { row ->
        if (row.hasClass("locked") || row.hasClass("premium") || row.selectFirst(".fa-lock") != null) {
            return@mapNotNull null
        }
        val link = row.selectFirst("a[href]") ?: return@mapNotNull null
        val href = link.attr("href").trim()
        val key = if (href.startsWith('/')) "$SITE$href" else href
        val title = link.text().trim()
        if (!key.startsWith(book) || key == book || title.isEmpty()) return@mapNotNull null
        ChapterInfo(key = key, name = title)
    }.distinctBy { it.key }
