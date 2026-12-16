package ireader.novelokur

import com.fleeksoft.ksoup.Ksoup
import ireader.core.source.model.MangaInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NovelOkurTest {
    private val site = "https://novelokur.com.tr"
    private val card = "<a class='novel-card-horizontal' href='$site/novel/test/'>" +
        "<div class='cover'><img src='$site/cover.jpg'><span class='status-badge'>Tamamlandı</span></div>" +
        "<h3 class='title'>Roman</h3></a>"

    @Test
    fun `listing uses the grid page count and excludes related links`() {
        val result = novelOkurListing(Ksoup.parse("""
            <div id="novel-grid" data-max-pages="2">$card</div>
            <a href="$site/novel/other/">Related link</a>
        """))
        val book = result.mangas.single()
        assertEquals("$site/novel/test/", book.key)
        assertEquals("$site/cover.jpg", book.cover)
        assertEquals(MangaInfo.COMPLETED, book.status)
        assertTrue(result.hasNextPage)
        assertFalse(novelOkurListing(Ksoup.parse("<div id='novel-grid' data-max-pages='1'>$card</div>")).hasNextPage)
    }

    @Test
    fun `infinite scroll response uses a fresh form value and stops after the last page`() {
        assertEquals("a123", novelOkurNonce("formData.append('nonce', 'a123')"))
        val result = novelOkurNextPage("""
            {"success":true,"data":{"html":"$card","current_page":2,"max_pages":2,"is_last_page":true}}
        """)
        assertEquals("Roman", result.mangas.single().title)
        assertFalse(result.hasNextPage)
    }

    @Test
    fun `metadata and public chapters are restricted to the current book`() {
        val doc = Ksoup.parse("""
            <h1 class="novel-title">Asi Ölümsüz</h1>
            <div class="novel-info"><span class="author-name">Er Gen</span></div>
            <div class="novel-tags"><a>Fantastik</a></div>
            <div id="novelSynopsis"><p>Özet</p></div>
            <a href="$site/chapter/one/">Read first</a>
            <div class="chapter-list">
                <a class="chapter-item locked" href="$site/chapter/two/"><span class="chapter-title">Bölüm 2</span></a>
                <a class="chapter-item" href="$site/chapter/one/">
                    <span class="chapter-title">Bölüm 1 - İlk</span><span class="chapter-date">Bugün</span>
                </a>
            </div>
        """)
        val book = novelOkurDetails(MangaInfo("$site/novel/asi-olumsuz/", "Old"), doc)
        assertEquals("Asi Ölümsüz", book.title)
        assertEquals("Er Gen", book.author)
        assertEquals(listOf("Fantastik"), book.genres)
        assertEquals("Özet", book.description)
        val chapter = novelOkurChapters(doc).single()
        assertEquals("$site/chapter/one/", chapter.key)
        assertEquals("Bölüm 1 - İlk", chapter.name)
        assertEquals(1f, chapter.number)
    }

    @Test
    fun `text excludes the header and comments`() {
        val doc = Ksoup.parse("""
            <p>Header</p><article id="chapterContent"><p>Başlangıç</p><p>Son</p></article><p>Comment</p>
        """)
        assertEquals(listOf("Başlangıç", "Son"), novelOkurParagraphs(doc))
    }
}
