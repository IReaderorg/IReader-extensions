package ireader.translatinotaku

import com.fleeksoft.ksoup.Ksoup
import ireader.madara.madaraArchiveListing
import ireader.madara.madaraArchiveUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslatinOtakuTest {
    private val site = "https://translatinotaku.net"
    private val book = "$site/novel/helmut/"

    @Test
    fun `archive and search preserve the book link and regular image src`() {
        val doc = Ksoup.parse("""
            <div class="c-tabs-item__content">
                <img src="$site/helmut.jpg">
                <div class="post-title"><h3 class="h4"><a href="$book">Helmut</a></h3></div>
                <a href="${book}chapter-1/">Latest chapter</a>
            </div>
            <div class="nav-previous"><a href="$site/page/2/">Older Posts</a></div>
        """)
        val result = madaraArchiveListing(site, "novel", doc)
        assertTrue(result.hasNextPage)
        assertEquals(book, result.mangas.single().key)
        assertEquals("$site/helmut.jpg", result.mangas.single().cover)
        assertEquals("$site/novel/page/2/", madaraArchiveUrl(site, "novel", "", 2))
        assertEquals("$site/page/2/?s=a%26b&post_type=wp-manga", madaraArchiveUrl(site, "novel", "a&b", 2))
    }

    @Test
    fun `chapter response keeps both parts of a release and excludes unrelated or locked links`() {
        val doc = Ksoup.parse("""
            <ul>
                <li class="wp-manga-chapter locked"><a href="${book}later/">Locked</a></li>
                <li class="wp-manga-chapter"><a href="${book}part-2/">H.F.C Chapter 483 (Part 2)</a></li>
                <li class="wp-manga-chapter"><a href="/novel/helmut/part-1/">H.F.C Chapter 483 (Part 1)</a></li>
                <li class="wp-manga-chapter"><a href="$site/novel/other/1/">Unrelated</a></li>
            </ul>
        """)
        assertEquals(listOf("${book}part-2/", "${book}part-1/"), translatinChapters(book, doc).map { it.key })
    }

    @Test
    fun `content skips the biography and ad blocks`() {
        val doc = Ksoup.parse("""
            <div class="reading-content"><div class="text-left">
                <p>First</p><div class="code-block"><p>Ad</p></div><p>Second</p>
                <div class="wp-biographia-container-around"><p>Bio</p></div>
            </div></div>
        """)
        assertEquals(listOf("First", "Second"), doc.select(TRANSLATIN_PARAGRAPHS).eachText())
    }
}
