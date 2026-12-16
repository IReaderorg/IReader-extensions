package ireader.novebo

import com.fleeksoft.ksoup.Ksoup
import ireader.core.source.model.MangaInfo
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NoveboTest {
    private val base = "https://novebo.com"
    private val book = "$base/book/ezeli-tutanak"

    @Test
    fun `catalogue starts at zero and search encodes its own query`() {
        assertEquals("$base/all-books?page=0", noveboListingUrl(1))
        assertEquals("$base/all-books?page=1", noveboListingUrl(2))
        assertEquals("$base/search?result=a%26b&page=1", noveboListingUrl(2, "a&b"))
        val page = noveboListing(Ksoup.parse("""
            <a href="/book/ezeli-tutanak" title="Ezeli Tutanak"><img src="/covers/ezeli.jpg"></a>
            <a href="/book/ezeli-tutanak">Ezeli Tutanak</a>
            <a rel="next" href="/all-books?page=1%2C0">Sonraki sayfa</a>
        """))
        assertEquals(book, page.mangas.single().key)
        assertEquals("$base/covers/ezeli.jpg", page.mangas.single().cover)
        assertTrue(page.hasNextPage)
        assertFalse(noveboListing(Ksoup.parse("<a href='$book' title='Ezeli Tutanak'></a>")).hasNextPage)
    }

    @Test
    fun `details use the book cover and author rather than unrelated images`() {
        val manga = noveboDetails(MangaInfo(book, "Old"), Ksoup.parse("""
            <meta property="og:image" content="/images/book.jpg"><h1>Ezeli Tutanak</h1>
            <img class="uk-border-rounded" src="/avatar.jpg">
            <div class="author"><b>Yazar:</b> <a>BRICKTRADER</a></div>
            <div class="book-status">Devam ediyor</div>
        """))
        assertEquals("$base/images/book.jpg", manga.cover)
        assertEquals("BRICKTRADER", manga.author)
        assertEquals(MangaInfo.ONGOING, manga.status)
    }

    private fun page(first: Int, last: Int, next: Int?) = Ksoup.parse(buildString {
        append("""<a rel="next" href="?page=1%2C0">More comments</a><div class="book-chapters">""")
        for (n in first..last) {
            val access = if (n <= 50) "free" else "purchasable"
            append("""
                <div class="chapters">
                    <div class="cc">$n </div>
                    <div class="ct"><a href="/chapter/ezeli-tutanak/test/bolum-$n">Title</a></div>
                    <div class="$access"></div>
                </div>
            """)
        }
        if (next != null) append("""<a rel="next" href="?page=0%2C$next">Daha Fazla Getir</a>""")
        append("</div>")
    })

    @Test
    fun `chapter pager skips purchased-only entries and unrelated comment pages`() = runBlocking {
        val pages = listOf(page(21, 40, 2), page(41, 60, 3), page(61, 67, null))
        var requests = 0
        val chapters = noveboChapters(book, page(1, 20, 1)) { url ->
            assertEquals("$book?page=0%2C${requests + 1}", url)
            pages[requests++]
        }
        assertEquals(3, requests)
        assertEquals((50 downTo 1).map { "$base/chapter/ezeli-tutanak/test/bolum-$it" }, chapters.map { it.key })
        assertEquals("Bölüm 50: Title", chapters.first().name)
    }

    @Test
    fun `returns only chapter paragraphs and never falls back to comments or the whole page`() {
        val doc = Ksoup.parse("""
            <div class="chapter">
                <p>Start</p><p>Next <em>line</em></p>
                <section class="comments"><div class="ec-content"><p>Unrelated</p></div></section>
            </div>
        """)
        assertEquals(listOf("Start", "Next line"), noveboParagraphs(doc))
        assertTrue(noveboParagraphs(Ksoup.parse("<body>Login required</body>")).isEmpty())
    }
}
