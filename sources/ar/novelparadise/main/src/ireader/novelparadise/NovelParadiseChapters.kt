package ireader.novelparadise

import com.fleeksoft.ksoup.nodes.Document
import ireader.core.source.model.ChapterInfo

internal const val PARADISE_CHAPTER_ROWS =
    "section.chapter-list a.chapter-row[href], section.chapter-list a[href*='chapter-'], " +
        ".eplisterfull ul li a[href], .eplister ul li a[href], ul.list-chapters li a[href]"

internal fun novelParadiseChapters(
    document: Document,
    canonical: (String) -> String = { it },
): List<ChapterInfo> {
    // Both the current rows and older lists store href on the anchor, never the li.
    val rows = document.select(PARADISE_CHAPTER_ROWS).ifEmpty {
        document.select("a[href*='/chapter-'], a[href^='chapter-']")
    }
    return rows.mapNotNull { anchor ->
        val raw = anchor.attr("href").trim()
        if (raw.isEmpty() || raw.startsWith('#') || raw.startsWith("javascript:", true)) return@mapNotNull null
        val key = canonical(anchor.absUrl("href").ifBlank { raw }).substringBefore('#')
        if (!key.startsWith("https://") && !key.startsWith("http://")) return@mapNotNull null
        val slug = key.substringBefore('?').trimEnd('/').substringAfterLast('/')
        val title = anchor.text().trim().ifBlank { slug.replace('-', ' ') }
        val number = normalizedDigits(slug.removePrefix("chapter-")).toFloatOrNull()
        ChapterInfo(key = key, name = cleanChapterName(title), number = number ?: -1f)
    }.distinctBy { it.key.trimEnd('/') }
}

/** Map Arabic-Indic (٠-٩) and Persian (۰-۹) digits to ASCII so date regexes match. */
internal fun normalizedDigits(s: String): String = buildString(s.length) {
    s.forEach { c ->
        when (c) {
            in '٠'..'٩' -> append('0' + (c - '٠'))
            in '۰'..'۹' -> append('0' + (c - '۰'))
            else -> append(c)
        }
    }
}

/** Remove dates embedded in chapter titles, including Arabic-Indic dates. */
private fun cleanChapterName(name: String): String {
    var t = normalizedDigits(name).trim()
    t = t.replace(
        Regex("""(?:[\s +·:،,/\-]*)(?:20\d{2}[\-/.]\d{1,2}[\-/.]\d{1,2})(?:\s+\d{1,2}:\d{2}(?::\d{2})?)?\s*$"""),
        ""
    )
    t = t.replace(Regex("""[\s·\-:,/—]+\s*$"""), "").trim()
    t = t.replace(
        Regex("""[\s +]+(?:\d{1,2}[\s .,]+\p{L}+[\s .]+\d{2,4}|\p{L}+[\s ]+\d{1,2}[\s .,]*\d{2,4})(?:\s+\d{1,2}:\d{2})?\s*$"""),
        ""
    ).trim()
    t = t.replace(
        Regex("""^(?:\d{1,2}[\-/.]\d{1,2}[\-/.]\d{2,4}|\d{2,4}[\-/.]\d{1,2}[\-/.]\d{1,2}|\d{1,2}[\s +.,]+\p{L}+[\s .]+\d{2,4}|\p{L}+[\s +]+\d{1,2}[\s +.,]*\d{2,4})(?:\s+\d{1,2}:\d{2})?[\s ·]+\s*"""),
        ""
    ).trim()
    return t.ifBlank { name }
}
