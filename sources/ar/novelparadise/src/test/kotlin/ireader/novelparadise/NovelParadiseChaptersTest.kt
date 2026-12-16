package ireader.novelparadise

import com.fleeksoft.ksoup.Ksoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NovelParadiseChaptersTest {
    private val book = "https://novelsparadise.site/np-light/series/story/"

    @Test
    fun `current and older rows both contribute URLs and dates stay out of titles`() {
        val doc = Ksoup.parse(
            """
            <section class="chapter-list">
              <a class="chapter-row" href="chapter-12/"><span>١٢ - البداية</span><time>+٢٠٢٦-١٠-٢٥ ١٦:١٤:٥٥</time></a>
            </section>
            <div class="eplisterfull"><ul>
              <li><a href="/np-light/series/story/chapter-11/"><span class="epl-num">١١</span></a></li>
              <li><a href="chapter-11/#reader">duplicate</a></li>
            </ul></div>
            """,
            book,
        )
        val chapters = novelParadiseChapters(doc)
        assertEquals(listOf(book + "chapter-12/", book + "chapter-11/"), chapters.map { it.key })
        assertEquals(listOf("12 - البداية", "11"), chapters.map { it.name })
        assertEquals(listOf(12f, 11f), chapters.map { it.number })
    }

    @Test
    fun `unclassified links work with relative href and empty captions`() {
        val doc = Ksoup.parse("""<a href="chapter-5/"></a><a href="/np-light/">Home</a>""", book)
        val chapter = novelParadiseChapters(doc).single()
        assertEquals(book + "chapter-5/", chapter.key)
        assertEquals("chapter 5", chapter.name)
    }

    @Test
    fun `a verification page and disabled controls are not chapters`() {
        val doc = Ksoup.parse(
            """<title>Just a moment...</title><ul class="list-chapters"><li><a href="#">Wait</a></li></ul>""",
            book,
        )
        assertTrue(novelParadiseChapters(doc).isEmpty())
    }
}
