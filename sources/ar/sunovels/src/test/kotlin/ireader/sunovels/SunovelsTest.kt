package ireader.sunovels

import com.fleeksoft.ksoup.Ksoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SunovelsTest {
    @Test
    fun `lazy cover data is matched by novel URL and search stops on the last page`() {
        val doc = Ksoup.parse(
            """
            <script>self.__next_f.push([1,"{\"href\":\"/novel/b\",\"children\":[{\"src\":\"/uploads/b.jpg\"}]}"])</script>
            <ul>
              <li class="list-item"><a href="/novel/a"><img src="/placeholder.gif"><h4>A</h4></a></li>
              <li class="list-item"><a href="/novel/b"><img src="/placeholder.gif"><h4>B</h4></a></li>
              <li class="list-item"><a href="/novel/c"><img data-src="/c.jpg"><h3>C</h3></a></li>
            </ul>
            """.trimIndent()
        )
        val result = parseSunovelsList(doc)
        assertEquals(
            listOf("", "https://sunovels.com/uploads/b.jpg", "https://sunovels.com/c.jpg"),
            result.mangas.map { it.cover }
        )
        assertFalse(result.hasNextPage)
    }

    @Test
    fun `the library follows the next button only when enabled`() {
        val doc = Ksoup.parse(
            """
            <li class="list-item"><a href="/novel/a"><h4>A</h4></a></li>
            <ul class="pagination"><li class="next"><a aria-disabled="false">&gt;</a></li></ul>
            """.trimIndent()
        )
        assertTrue(parseSunovelsList(doc).hasNextPage)
        doc.select("li.next a").attr("aria-disabled", "true")
        assertFalse(parseSunovelsList(doc).hasNextPage)
    }

    @Test
    fun `chapter lists include pages beyond fifty and ignore the navigation buttons`() {
        val doc = Ksoup.parse(
            """
            <a href="/novel/a/3000">Latest</a>
            <ul class="chaptersList">
              <li><a href="/novel/a/0" title="0 الفصل">Prologue</a></li>
              <li><a href="/novel/a/1"><strong class="chapter-title">الفصل 1</strong></a></li>
            </ul>
            <ul class="pagination">
              <li><a aria-label="Page 1 is your current page">1</a></li>
              <li><a aria-label="Page 61">61</a></li>
            </ul>
            """.trimIndent()
        )
        assertEquals(61, sunovelsChapterPages(doc))
        assertEquals(listOf(0f, 1f), parseSunovelsChapters(doc, "a").map { it.number })
    }
}
