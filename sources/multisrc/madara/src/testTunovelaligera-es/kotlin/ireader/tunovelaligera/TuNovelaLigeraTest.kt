package ireader.tunovelaligera

import com.fleeksoft.ksoup.Ksoup
import ireader.madara.madaraArchiveListing
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TuNovelaLigeraTest {
    private val site = "https://tunovelaligera.com"
    private val book = "$site/novelas/test/"

    @Test
    fun `catalogue strips chapter pager from book keys and recognizes next metadata`() {
        val doc = Ksoup.parse("""
            <head><link rel="next" href="$site/novelas/page/2/"></head>
            <div class="page-item-detail"><img src="$site/cover.png">
            <div class="post-title"><h3><a href="${book}?lcp_page0=1">Novela</a></h3></div></div>
        """)
        val page = madaraArchiveListing(site, "novelas", doc)
        assertEquals(book, page.mangas.single().key)
        assertTrue(page.hasNextPage)
    }

    private fun page(number: Int, chapter: Int, next: Boolean) = Ksoup.parse("""
        <ul class="lcp_catlist-5" id="lcp_instance_outer">
            <ul class="lco23" id="lcp_instance_inner">
                <li><a href="$site/test/capitulo-$chapter/">Novela – Capítulo $chapter</a></li>
            </ul>
            <ul id="lcp_paginator_1">
                <li class="lcp_currentpage">$number</li>
                <li><a href="${book}?lcp_page0=1">1</a></li>
                ${if (next) """<li><a class="lcp_nextlink" href="${book}?lcp_page0=${number + 1}">&gt;&gt;</a></li>""" else ""}
            </ul>
        </ul>
    """)

    @Test
    fun `nested chapter indexes follow the next page without collecting page numbers`() = runBlocking {
        val chapters = tuNovelaChapters(book, page(1, 2, true)) { url ->
            assertEquals("${book}?lcp_page0=2", url)
            page(2, 1, false)
        }
        assertEquals(listOf(2f, 1f), chapters.map { it.number })
        assertEquals("$site/test/capitulo-1/", chapters.last().key)
    }

    @Test(expected = IllegalStateException::class)
    fun `repeat page cannot erase the rest of an index`() {
        runBlocking { tuNovelaChapters(book, page(1, 2, true)) { page(1, 2, true) } }
    }

    @Test
    fun `reader ignores bookmark controls and nested ads`() {
        val doc = Ksoup.parse("""
            <div class="entry-content_wrap">
                <p class="random-1">Primero</p><div><p>Ad</p></div><p class="random-1">Fin</p>
            </div>
        """)
        assertEquals(listOf("Primero", "Fin"), doc.select(TU_NOVELA_PARAGRAPHS).eachText())
    }
}
