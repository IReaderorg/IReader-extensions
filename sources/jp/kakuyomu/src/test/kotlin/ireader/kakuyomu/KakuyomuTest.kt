package ireader.kakuyomu

import com.fleeksoft.ksoup.Ksoup
import ireader.core.source.model.ImageUrl
import ireader.core.source.model.MangaInfo
import ireader.core.source.model.Text
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KakuyomuTest {
    private fun document(state: String) = Ksoup.parse(
        """<script id="__NEXT_DATA__" type="application/json">
        {"props":{"pageProps":{"__APOLLO_STATE__":{$state}}}}
        </script>"""
    )

    @Test
    fun rankingAndSearchRequestTheSelectedPage() {
        assertEquals(
            "https://kakuyomu.jp/rankings/fantasy/monthly?work_variation=all&page=2",
            KakuyomuParser.listUrl(2, "", 1, 3)
        )
        assertEquals(
            "https://kakuyomu.jp/search?q=%E8%BB%A2%E7%94%9F%26A&page=3",
            KakuyomuParser.listUrl(3, "転生&A", 0, 0)
        )
    }

    @Test
    fun rankingUsesConnectionOrderAndSkipsPromotions() {
        val doc = document(
            """
            "Work:10":{"id":"10","title":"Ten"},
            "Work:11":{"id":"11","title":"Sponsored"},
            "Work:12":{"id":"12","title":"Twelve","author":{"__ref":"UserAccount:1"}},
            "UserAccount:1":{"activityName":"A"},
            "ROOT_QUERY":{"rankedWorks({})":{
                "nodes":[{"__ref":"Work:12"},{"__ref":"Work:10"},{"__ref":"Work:12"}],
                "pageInfo":{"hasNextPage":true}
            }}
            """
        )
        val result = KakuyomuParser.list(doc, 1)
        assertEquals(listOf("/works/12", "/works/10"), result.mangas.map { it.key })
        assertEquals("A", result.mangas.first().author)
        assertEquals("https://cdn-static.kakuyomu.jp/works/12/ogimage.png", result.mangas.first().cover)
        assertTrue(result.hasNextPage)
    }

    @Test
    fun searchRespectsLastPageEvenWhenResultsRemain() {
        val doc = document(
            """
            "Work:10":{"id":"10","title":"Ten"},
            "ROOT_QUERY":{"searchWorks({})":{
                "nodes":[{"__ref":"Work:10"}],
                "pageInfo":{"hasNextPage":false}
            }}
            """
        )
        val result = KakuyomuParser.list(doc, 2)
        assertEquals("Ten", result.mangas.single().title)
        assertFalse(result.hasNextPage)
    }

    @Test
    fun detailsAndEpisodesAreScopedToTheSelectedWorkAndItsToc() {
        val doc = document(
            """
            "Work:1":{"id":"1","title":"Other work"},
            "Work:2":{
                "id":"2","title":"Second work","serialStatus":"COMPLETED",
                "adminCoverImageUrl":null,"ogImageUrl":"https://img.example/book.png",
                "introduction":"A story","tagLabels":["SF"],"author":{"__ref":"UserAccount:3"},
                "tableOfContentsV2":[{"__ref":"Toc:1"},{"__ref":"Toc:2"}]
            },
            "UserAccount:3":{"activityName":"Author"},
            "Episode:99":{"__typename":"Episode","id":"99","title":"Unrelated"},
            "Episode:20":{"__typename":"Episode","id":"20","title":"Part 2"},
            "Episode:10":{"__typename":"Episode","id":"10","title":"Part 1"},
            "Reservation:9":{"__typename":"EpisodeReservation","id":"9","title":"Future"},
            "Toc:1":{"chapter":null,"episodeUnions":[{"__ref":"Episode:10"},{"__ref":"Reservation:9"}]},
            "Toc:2":{"chapter":{"__ref":"Chapter:2"},"episodeUnions":[{"__ref":"Episode:20"},{"__ref":"Episode:10"}]},
            "Chapter:2":{"title":"Volume II"}
            """
        )
        val manga = MangaInfo(key = "https://kakuyomu.jp/works/2/?ref=top", title = "Old")
        val details = KakuyomuParser.details(manga, doc)
        assertEquals("Second work", details.title)
        assertEquals("Author", details.author)
        assertEquals("A story", details.description)
        assertEquals(listOf("SF"), details.genres)
        assertEquals("https://img.example/book.png", details.cover)
        assertEquals(MangaInfo.COMPLETED, details.status)

        val chapters = KakuyomuParser.chapters(manga.key, doc)
        assertEquals(listOf("Part 1", "Volume II - Part 2"), chapters.map { it.name })
        assertEquals(listOf("/works/2/episodes/10", "/works/2/episodes/20"), chapters.map { it.key })
        assertEquals(listOf(1f, 2f), chapters.map { it.number })
    }

    @Test
    fun inlineIllustrationsStayBetweenTextAndRubyReadingsAreNotDuplicated() {
        val doc = Ksoup.parse(
            """
            <p class="widget-episodeTitle">Title</p>
            <div class="widget-episodeBody">
              <p><ruby><rb>漢字</rb><rp>(</rp><rt>かんじ</rt><rp>)</rp></ruby><strong>&amp;A</strong><img src="/page.jpg">B</p>
              <p><img data-src="//cdn.example/end.png" src="data:image/png;base64,AA"></p>
            </div>
            <img src="https://example.org/ad.png">
            """
        )
        assertEquals(
            listOf(Text("Title"), Text("漢字&A"), ImageUrl("https://kakuyomu.jp/page.jpg"),
                Text("B"), ImageUrl("https://cdn.example/end.png")),
            KakuyomuParser.pages("/works/2/episodes/10", doc)
        )
    }

    @Test
    fun invalidDataDoesNotTurnAnErrorPageIntoAChapter() {
        val doc = Ksoup.parse("""<script id="__NEXT_DATA__">{bad</script><p class="widget-episodeTitle">Oops</p>""")
        assertTrue(KakuyomuParser.list(doc, 1).mangas.isEmpty())
        assertTrue(KakuyomuParser.chapters("/works/2", doc).isEmpty())
        assertTrue(KakuyomuParser.pages("/works/2/episodes/1", doc).isEmpty())
    }
}
