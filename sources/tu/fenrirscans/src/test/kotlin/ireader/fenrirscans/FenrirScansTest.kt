package ireader.fenrirscans

import com.fleeksoft.ksoup.Ksoup
import ireader.core.source.model.MangaInfo
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FenrirScansTest {
    private val site = "https://fenrirscans.com"
    private val book = "$site/novel/test/"
    private val card = "<div class='novel-card-dark'>" +
        "<div class='novel-card-cover-dark'><img src='$site/book.jpg'></div>" +
        "<h3 class='novel-card-title-dark'><a href='$book'>Test</a></h3></div>"
    private val detail = """
        <script>var starlab_ajax = {"ajax_url":"$site/wp-admin/admin-ajax.php","nonce":"abc123"};</script>
        <div class="chapters-list"><a class="chapter-title-link" href="$site/chapter/preview/">Preview</a></div>
        <div class="chapters-pagination-nav" data-novel-id="42" data-total="250" data-per-page="50"></div>
    """

    @Test
    fun `browse and archive search parse the same cards but different pagination`() {
        val browse = fenrirListing(Ksoup.parse("$card<a class='next-page' href='/novel/page/2/'>Sonraki</a>"))
        assertTrue(browse.hasNextPage)
        assertEquals(book, browse.mangas.single().key)
        assertEquals("$site/book.jpg", browse.mangas.single().cover)
        val search = fenrirSearch("""
            {"success":true,"data":{"html":"$card","current_page":1,"max_pages":1}}
        """)
        assertFalse(search.hasNextPage)
        assertEquals("Test", search.mangas.single().title)
    }

    @Test
    fun `detail parsing prefers the full description and series author`() {
        val doc = Ksoup.parse("""
            <h1 class="novel-title-main">Roman</h1>
            <p class="novel-author"><a class="author-link">Yazar</a></p>
            <a class="status-badge">Tamamlandı</a>
            <div class="description-short">Özet...</div><div class="description-full">Özet metni</div>
            <div class="novel-genres-main"><a class="genre-tag-main">Oyun</a></div>
        """)
        val info = fenrirDetails(MangaInfo(book, "Old"), doc)
        assertEquals("Yazar", info.author)
        assertEquals("Roman", info.title)
        assertEquals(MangaInfo.COMPLETED, info.status)
        assertEquals("Özet metni", info.description)
        assertEquals(listOf("Oyun"), info.genres)
    }

    @Test
    fun `dropdown pages replace the preview and retain canonical chapter links`() = runBlocking {
        var requests = 0
        val chapters = fenrirChapters(detail) { form ->
            assertEquals("get_all_novel_chapters", form["action"])
            assertEquals("abc123", form["nonce"])
            assertEquals("42", form["novel_id"])
            val page = ++requests
            assertEquals(page.toString(), form["page"])
            val range = if (page == 1) 1..200 else 201..250
            val rows = range.joinToString(",") {
                """{"value":"$site/chapter/part-$it/","text":"Bölüm $it"}"""
            }
            """{"success":true,"data":{"chapters":[$rows],"current_page":$page,"total_pages":2}}"""
        }
        assertEquals(2, requests)
        assertEquals((250 downTo 1).map { "$site/chapter/part-$it/" }, chapters.map { it.key })
        assertEquals(1f, chapters.last().number)
    }

    @Test(expected = IllegalStateException::class)
    fun `server errors cannot replace chapter history with the preview`() {
        runBlocking {
            fenrirChapters(detail) { """{"success":false,"data":"Unavailable"}""" }
        }
    }

    @Test
    fun `reader text is isolated from related material`() {
        val doc = Ksoup.parse("""
            <p>Header</p>
            <div id="htmlContent"><p>Başlangıç</p><p> </p><p>Son</p></div>
            <p>Unrelated</p>
        """)
        assertEquals(listOf("Başlangıç", "Son"), fenrirParagraphs(doc))
    }
}
