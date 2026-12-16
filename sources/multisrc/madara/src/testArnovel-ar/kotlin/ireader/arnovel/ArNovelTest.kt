package ireader.arnovel

import com.fleeksoft.ksoup.Ksoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArNovelTest {
    @Test
    fun `search keeps the page and encodes keyword separators`() {
        assertEquals("https://ar-no.com/?s=A%26B&post_type=wp-manga", arNovelSearchUrl("A&B", 1))
        assertEquals("https://ar-no.com/page/2/?s=A%26B&post_type=wp-manga", arNovelSearchUrl("A&B", 2))
    }

    @Test
    fun `search recognizes native thumbnails and next links`() {
        val doc = Ksoup.parse(
            """
            <div class="c-tabs-item__content">
              <img src="/wp-content/cover.jpg">
              <div class="post-title"><h3 class="h4"><a href="/novel/first/">رواية</a></h3></div>
            </div>
            <div class="nav-previous"><a href="/page/2/?s=first">Next</a></div>
            """,
            "https://ar-no.com/",
        )
        val page = arNovelSearch(doc)
        val book = page.mangas.single()
        assertEquals("https://ar-no.com/novel/first/", book.key)
        assertEquals("https://ar-no.com/wp-content/cover.jpg", book.cover)
        assertTrue(page.hasNextPage)
        doc.select(".nav-previous").remove()
        assertFalse(arNovelSearch(doc).hasNextPage)
    }
}
