package ireader.blogger

import ireader.core.source.model.MangaInfo
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TurkishBloggerTest {
    private val site = "https://example.blogspot.com"
    private val value = "\$t"

    private fun feed(start: Int, total: Int, entries: String) = """
        {"feed":{
            "openSearch${'$'}startIndex":{"$value":"$start"},
            "openSearch${'$'}totalResults":{"$value":"$total"},
            "openSearch${'$'}itemsPerPage":{"$value":"150"},
            "entry":[$entries]
        }}
    """

    private fun chapter(n: Int) = """
        {"title":{"$value":"XN Bölüm $n - Başlık"},
         "link":[{"rel":"self","href":"https://www.blogger.com/feeds/42/posts/$n"},
                 {"rel":"alternate","href":"$site/2025/02/part-$n.html"}]}
    """

    @Test
    fun `series use the label spelling and ignore unrelated metadata`() = runBlocking {
        val entries = """
            {"title":{"$value":"The King’s Avatar"},
             "category":[{"term":"Seri"},{"term":"The Kings Avatar"},{"term":"Tamamlandı"},{"term":"Spor"}],
             "content":{"$value":"<img src='https://example.org/cover.jpg'><p id='syn_bod'>Synopsis</p><span id='tauther'>Author</span>"},
             "link":[{"rel":"alternate","href":"$site/2025/02/the-kings-avatar.html"}]},
            {"title":{"$value":"Xian Ni - Tanıtım"},
             "category":[{"term":"Xian Ni"},{"term":"Devam Ediyor"}],
             "summary":{"$value":"<!-- Thumbnail -->A short summary"},
             "media${'$'}thumbnail":{"url":"https://example.org/xian.jpg"},
             "link":[{"rel":"alternate","href":"$site/2024/08/xian-ni-tantm.html"}]}
        """
        val books = bloggerSeries("42", site) { url ->
            assertTrue(url.startsWith("https://www.blogger.com/feeds/42/posts/default/-/Seri?alt=json"))
            feed(1, 2, entries)
        }
        assertEquals("The Kings Avatar", books.first().label)
        assertEquals(listOf("Spor"), books.first().book.genres)
        assertEquals(MangaInfo.COMPLETED, books.first().book.status)
        assertEquals("Synopsis", books.first().book.description)
        assertEquals("Author", books.first().book.author)
        assertEquals("Xian Ni", books.last().book.title)
        assertEquals("A short summary", books.last().book.description)
        assertEquals("https://example.org/xian.jpg", books.last().book.cover)
    }

    @Test
    fun `short pages advance by the number received and preserve the complete chapter index`() = runBlocking {
        var requests = 0
        val chapters = bloggerChapters("42", site, "Xian Ni") { url ->
            requests++
            assertTrue(url.contains("/Xian%20Ni/B%C3%B6l%C3%BCm?"))
            when (val start = url.substringAfter("start-index=").toInt()) {
                1 -> feed(start, 153, (153 downTo 67).joinToString(",") { chapter(it) })
                88 -> feed(start, 153, (66 downTo 1).joinToString(",") { chapter(it) })
                else -> error("Unexpected start index $start")
            }
        }
        assertEquals(2, requests)
        assertEquals((153 downTo 1).map { "$site/2025/02/part-$it.html" }, chapters.map { it.key })
        assertEquals(1f, chapters.last().number)
    }

    @Test(expected = IllegalStateException::class)
    fun `unexpectedly empty pages stop the refresh`() {
        runBlocking { bloggerChapters("42", site, "Xian Ni") { feed(1, 87, "") } }
    }

    @Test
    fun `both themes isolate chapter text from hidden teasers navigation and comments`() {
        val chapter = "<div id='ceviri'>Başlangıç<br><br><b>Son</b><ins>Ad</ins></div>"
        val first = "<div class='post-body'><select><option>Chapter</option></select><div id='ceviri1'>$chapter</div></div>"
        val second = "<div class='text-content'><div style='display:none'>Preview</div>$chapter</div>"
        for (html in listOf(first, second)) {
            assertEquals(listOf("Başlangıç", "Son"), bloggerParagraphs(html))
        }
        assertTrue(bloggerParagraphs("<body>Preview alone</body>").isEmpty())
    }
}
