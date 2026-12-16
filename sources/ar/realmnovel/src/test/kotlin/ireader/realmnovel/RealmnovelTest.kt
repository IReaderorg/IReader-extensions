package ireader.realmnovel

import com.fleeksoft.ksoup.Ksoup
import org.junit.Assert.assertEquals
import org.junit.Test

class RealmNovelTest {
    @Test
    fun `the downloader only receives the readable chapter rows`() {
        val doc = Ksoup.parse(
            """
            <div class="chapters">
              <a class="chapter-row" href="/novel/book/chapter/1">الفصل 1</a>
              <a class="chapter-row" href="/novel/book/chapter/2/">الفصل 2</a>
              <a class="chapter-row is-locked" href="/novel/book/chapter/1050">الفصل 1050</a>
              <a class="chapter-row" href="/novel/book/chapter/1">الفصل 1</a>
              <a class="chapter-row" href="/novel/book/">تفاصيل</a>
            </div>
            """.trimIndent()
        )
        val chapters = realmNovelChapters(doc) { "https://realmnovel.com$it" }
        assertEquals(listOf(1f, 2f), chapters.map { it.number })
        assertEquals("https://realmnovel.com/novel/book/chapter/1", chapters.first().key)
    }
}
