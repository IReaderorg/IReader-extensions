package ireader.syosetu

import com.fleeksoft.ksoup.Ksoup
import ireader.core.source.model.ImageUrl
import ireader.core.source.model.MangaInfo
import ireader.core.source.model.Text
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyosetuTest {
    private val novel = MangaInfo(key = "/n1234ab/", title = "Novel")

    @Test
    fun listingAndSearchUseTheCatalogueAndStopAtTheLastPage() {
        assertEquals(
            "https://yomou.syosetu.com/rank/list/type/weekly_t/?p=2",
            SyosetuParser.listUrl(2, "", 1, 3)
        )
        assertEquals(
            "https://yomou.syosetu.com/search.php?order=hyoka&p=1&word=%E8%BB%A2%E7%94%9F%26A",
            SyosetuParser.listUrl(1, "転生&A", 0, 0)
        )
        val ranking = Ksoup.parse(
            """
            <div class="p-ranklist-item__detail">
              <div class="p-ranklist-item__title"><a href="https://ncode.syosetu.com/n1234ab/">Novel</a></div>
              <div class="p-ranklist-item__author">Author</div>
            </div>
            <div class="c-pager"><a href="?p=5">5</a></div>
            """
        )
        val last = SyosetuParser.list(ranking, 6)
        assertEquals("/n1234ab/", last.mangas.single().key)
        assertEquals("Author", last.mangas.single().author)
        assertEquals("https://sbo.syosetu.com/n1234ab/twitter.png", last.mangas.single().cover)
        assertFalse(last.hasNextPage)

        val search = Ksoup.parse(
            """
            <div class="searchkekka_box"><div class="novel_h"><a href="//ncode.syosetu.com/n1234ab/">Novel</a></div></div>
            <div class="pager"><a href="?word=abc&amp;p=2">2</a></div>
            """
        )
        val first = SyosetuParser.list(search, 1)
        assertEquals("Novel", first.mangas.single().title)
        assertTrue(first.hasNextPage)
    }

    @Test
    fun mobileSearchGetsTheTitleAndWorkLinkFromSeparateElements() {
        val doc = Ksoup.parse(
            """
            <div class="smpnovel_list">
              <div class="accordion_head">
                <span class="novel_h">Mobile title</span>
                <a href="https://ncode.syosetu.com/novelview/infotop/ncode/n0450gm/">作品情報</a>
              </div>
              <div class="hide">
                <div class="smpnovel_ex">Synopsis</div>
                <a class="read_button" href="https://ncode.syosetu.com/n0450gm/">この作品を読む</a>
              </div>
            </div>
            <div class="smpnovel_list"><a class="read_button" href="/n1234ab/">Read</a></div>
            <div class="page_bar"><a class="nextlink" href="/search.php?word=X&amp;p=2">次</a></div>
            """
        )
        val page = SyosetuParser.list(doc, 1)
        val result = page.mangas.single()
        assertEquals("/n0450gm/", result.key)
        assertEquals("Mobile title", result.title)
        assertEquals("Synopsis", result.description)
        assertTrue(page.hasNextPage)
        assertFalse(SyosetuParser.list(doc, 2).hasNextPage)
    }

    @Test
    fun detailsUseWorkMetadataInsteadOfTheLoginNotice() {
        val doc = Ksoup.parse(
            """
            <meta property="og:image" content="https://sbo.syosetu.com/n1234ab/twitter.png">
            <meta property="og:description" content="SF 冒険">
            <div class="c-announce">ログイン</div>
            <h1 class="p-novel__title">Book</h1>
            <div class="p-novel__author">作者：<a>Writer</a></div>
            <div class="p-novel__date-published">最終エピソード掲載日：2026/10/01</div>
            <div id="novel_ex">A &amp; B</div>
            """
        )
        val result = SyosetuParser.details(novel, doc)
        assertEquals("Book", result.title)
        assertEquals("Writer", result.author)
        assertEquals("A & B", result.description)
        assertEquals(listOf("SF", "冒険"), result.genres)
        assertEquals(MangaInfo.COMPLETED, result.status)
        assertEquals("https://sbo.syosetu.com/n1234ab/twitter.png", result.cover)
    }

    @Test
    fun shortStoriesUseTheWorkPageAsOneReadableChapter() = runBlocking {
        val doc = Ksoup.parse(
            """
            <h1 class="p-novel__title">Short</h1>
            <div class="p-novel__body"><div class="p-novel__text"><p>Body</p></div></div>
            """
        )
        val chapter = SyosetuParser.chapters(novel, doc) { error("Unexpected fetch") }.single()
        assertEquals("/n1234ab/", chapter.key)
        assertEquals("Short", chapter.name)
        assertEquals("https://ncode.syosetu.com/n1234ab/", SyosetuParser.url(chapter.key))
        assertEquals(listOf(Text("Short"), Text("Body")), SyosetuParser.pages(chapter.key, doc))
    }

    private fun toc(start: Int, end: Int, next: Int) = Ksoup.parse(
        (start..end).joinToString("") { n ->
            """<div class="p-eplist__sublist"><a href="/n1234ab/$n/">Part $n</a></div>"""
        } + """<a class="c-pager__item--next" href="/n1234ab/?p=$next">次へ</a>"""
    )

    @Test
    fun multiPageListsDeduplicateAndStopOnRepeatedPages() = runBlocking {
        val requested = mutableListOf<String>()
        val chapters = SyosetuParser.chapters(novel, toc(1, 100, 2)) { url ->
            requested.add(url)
            when (requested.size) {
                1 -> toc(100, 199, 3)
                2 -> toc(200, 210, 4)
                3 -> toc(200, 210, 5)
                else -> error("Pagination did not stop")
            }
        }
        assertEquals((2..4).map { "https://ncode.syosetu.com/n1234ab/?p=$it" }, requested)
        assertEquals(210, chapters.size)
        assertEquals("/n1234ab/101/", chapters[100].key)
        assertEquals(210f, chapters.last().number)
    }

    @Test
    fun nestedIllustrationsStayInReadingOrder() {
        val doc = Ksoup.parse(
            """
            <div class="p-novel__body">
              <div class="p-novel__text p-novel__text--preface"><p>Preface</p></div>
              <div class="p-novel__text">
                <p><ruby>漢字<rp>(</rp><rt>かんじ</rt><rp>)</rp></ruby>前<a><img src="//123.mitemin.net/illustration/"></a>後</p>
                <p>A<br>B</p>
              </div>
              <div class="p-novel__text p-novel__text--afterword"><p><img data-src="/end.jpg"></p></div>
            </div>
            <img src="https://example.org/banner.jpg">
            """
        )
        assertEquals(
            listOf(Text("Preface"), Text("漢字前"), ImageUrl("https://123.mitemin.net/illustration/"),
                Text("後"), Text("A"), Text("B"), ImageUrl("https://ncode.syosetu.com/end.jpg")),
            SyosetuParser.pages("/n1234ab/1/", doc)
        )
    }

    @Test
    fun aTitleAloneDoesNotCountAsContent() {
        val doc = Ksoup.parse("""<h1 class="p-novel__title">Missing</h1>""")
        assertTrue(SyosetuParser.pages("/n1234ab/1/", doc).isEmpty())
    }
}
