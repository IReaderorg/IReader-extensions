package ireader.riwyat

import com.fleeksoft.ksoup.Ksoup
import ireader.core.source.model.ChapterInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RiwyatTest {
    @Test
    fun `WebView previews and blank pages fall through to the chapter request`() {
        val rows = (1..8).joinToString("") {
            """<li class="wp-manga-chapter"><a href="/cont/novel/$it/">الفصل $it</a></li>"""
        }
        val preview = """<section class="nhv-novel-recent"><ul>$rows</ul></section>"""
        assertFalse(hasRiwyatChapterList(Ksoup.parse(preview)))
        assertFalse(hasRiwyatChapterList(Ksoup.parse("<body>Loading</body>")))
        assertTrue(hasRiwyatChapterList(Ksoup.parse("<ul>$rows</ul>")))
    }

    @Test
    fun `Arabic chapter numbers sort across pages without duplicate rows`() {
        val latest = ChapterInfo("new", "الفصل 1354 النهاية")
        val extra = ChapterInfo("extra", "الفصل 1353.5")
        val previous = ChapterInfo("old", "الفصل 1353 اسمي")
        val rows = orderedRiwyatChapters(listOf(latest, extra, extra, previous))
        assertEquals(listOf("old", "extra", "new"), rows.map { it.key })
        assertEquals(listOf(1353f, 1353.5f, 1354f), rows.map { it.number })
    }
}
