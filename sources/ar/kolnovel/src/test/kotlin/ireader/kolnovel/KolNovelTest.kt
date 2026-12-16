package ireader.kolnovel

import com.fleeksoft.ksoup.Ksoup
import org.junit.Assert.assertEquals
import org.junit.Test

class KolNovelTest {
    private val book = "https://kolnovel.com/series/a-book/"

    @Test
    fun `the dossier cover wins over the site logo in the head`() {
        val doc = Ksoup.parse(
            """
            <meta property="og:image" content="https://kolnovel.com/logo.png">
            <div class="kol-ui-cover kol-series-dossier__cover">
              <img src="/wp-content/uploads/cover.png">
            </div>
            """.trimIndent(), book
        )
        assertEquals("https://kolnovel.com/wp-content/uploads/cover.png", kolNovelCover(doc, ""))
    }

    @Test
    fun `legacy lazy covers resolve before inline placeholders`() {
        val doc = Ksoup.parse(
            """<figure class="kol-series-editorial__cover">
              <img src="data:image/gif;base64,AAAA" data-src="//cdn.example.com/book.webp">
            </figure>""", book
        )
        assertEquals("https://cdn.example.com/book.webp", kolNovelCover(doc, ""))
    }

    @Test
    fun `a partial detail page keeps the archive artwork`() {
        val doc = Ksoup.parse("""<meta property="og:image" content="/logo.png">""", book)
        val archiveArt = "https://kolnovel.com/book-thumb.jpg"
        assertEquals(archiveArt, kolNovelCover(doc, archiveArt))
    }
}
