package ireader.novelfire

import com.fleeksoft.ksoup.Ksoup
import ireader.core.source.model.ChapterInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NovelfireTest {

    @Test
    fun `explore endpoints use placeholders the source factory can replace`() {
        val endpoints = listOf(
            NOVELFIRE_POPULAR_ENDPOINT,
            NOVELFIRE_LATEST_ENDPOINT,
            NOVELFIRE_SEARCH_ENDPOINT,
        )

        endpoints.forEach { endpoint ->
            assertFalse("Double braces are never replaced: $endpoint", endpoint.contains("{{"))
            val resolved = endpoint.replace("{page}", "1").replace("{query}", "shadow")
            assertFalse("Unreplaced placeholder in $resolved", resolved.contains("{"))
        }
    }

    @Test
    fun `chapter pages are requested newest first`() {
        val urls = novelfireChapterPageUrls("https://novelfire.net", "book/shadow-slave", 3256)

        assertEquals(33, urls.size)
        assertEquals("https://novelfire.net/book/shadow-slave/chapters?page=33", urls.first())
        assertEquals("https://novelfire.net/book/shadow-slave/chapters?page=1", urls.last())
    }

    @Test
    fun `growing chapter count moves newest page beyond page one`() {
        val baseUrl = "https://novelfire.net"
        val novelPath = "book/shadow-slave"

        val beforeUrls = novelfireChapterPageUrls(baseUrl, novelPath, 3256)
        val afterUrls = novelfireChapterPageUrls(baseUrl, novelPath, 3301)

        assertEquals(33, novelfireChapterPages(3256))
        assertEquals(34, novelfireChapterPages(3301))
        assertEquals("$baseUrl/$novelPath/chapters?page=33", beforeUrls.first())
        assertEquals("$baseUrl/$novelPath/chapters?page=34", afterUrls.first())
        assertEquals("$baseUrl/$novelPath/chapters?page=1", afterUrls.last())
    }

    @Test
    fun `rate limit delay honors Retry-After and clamps invalid values`() {
        assertEquals(10_000L, novelfireRetryDelayMs("10", 10_000L, 30_000L))
        assertEquals(1_000L, novelfireRetryDelayMs("0", 10_000L, 30_000L))
        assertEquals(30_000L, novelfireRetryDelayMs("600", 10_000L, 30_000L))
        assertEquals(10_000L, novelfireRetryDelayMs(null, 10_000L, 30_000L))
        assertEquals(10_000L, novelfireRetryDelayMs("nope", 10_000L, 30_000L))
    }

    @Test
    fun `chapter count is read from the detail page header`() {
        val html = """
            <div class="header-stats">
                <span><strong><i class="icon-book-open"></i> 1,117</strong><small>Chapters</small></span>
                <span><strong class="ongoing">Ongoing</strong><small>Status</small></span>
            </div>
        """.trimIndent()

        assertEquals(1117, parseNovelfireChapterCount(html))
        assertEquals(0, parseNovelfireChapterCount("<div class=\"novel-title\"></div>"))
    }

    @Test
    fun `last chapter page is discovered from pagination links`() {
        val html = """
            <ul class="pagination">
                <li><a href="/book/shadow-slave/chapters?page=2">2</a></li>
                <li><a href="/book/shadow-slave/chapters?page=12">12</a></li>
            </ul>
        """.trimIndent()

        assertEquals(12, novelfireLastPage(html))
    }

    @Test
    fun `last chapter page falls back to the chapter number input`() {
        val html = """<input id="gotochapno" type="number" max="1117">"""

        assertEquals(12, novelfireLastPage(html))
        assertEquals(1, novelfireLastPage("<div>no pagination</div>"))
    }

    @Test
    fun `last chapter page ignores unrelated page links`() {
        val html = """
            <a href="/latest-release-novels?page=900">Recent updates</a>
            <ul class="pagination">
                <li><a href="/book/shadow-slave/chapters?page=3">3</a></li>
            </ul>
            <input id="gotochapno" type="number" max="1117">
        """.trimIndent()

        assertEquals(12, novelfireLastPage(html))
    }

    @Test
    fun `cloudflare challenge pages are detected`() {
        assertTrue(isNovelfireChallenge("<title>Just a moment...</title>"))
        assertTrue(isNovelfireChallenge("<script src=\"https://challenges.cloudflare.com/turnstile\"></script>"))
        assertTrue(isNovelfireChallenge("<div class=\"cf-challenge\"></div>"))
        assertFalse(isNovelfireChallenge("<div class=\"chapter-list\"><li>Chapter 1</li></div>"))
    }

    @Test
    fun `chapter page url keeps the page query parameter`() {
        assertEquals(
            "https://novelfire.net/book/shadow-slave/chapters?page=7",
            novelfireChapterPageUrl("https://novelfire.net/", "/book/shadow-slave/", 7),
        )
    }

    @Test
    fun `chapter list HTML is parsed with absolute keys`() {
        val html = """
            <ul class="chapter-list">
                <li><a href="/book/shadow-slave/chapter-3255" title="Chapter 3255 - Near the End">3255</a></li>
                <li><a href="https://novelfire.net/book/shadow-slave/chapter-3256" title="Chapter 3256 - Final">3256</a></li>
                <li><a href="#" title=""></a></li>
            </ul>
        """.trimIndent()

        val chapters = parseNovelfireChapters(html, "https://novelfire.net")

        assertEquals(2, chapters.size)
        assertEquals("Chapter 3255 - Near the End", chapters[0].name)
        assertEquals("https://novelfire.net/book/shadow-slave/chapter-3255", chapters[0].key)
        assertEquals("https://novelfire.net/book/shadow-slave/chapter-3256", chapters[1].key)
    }

    @Test
    fun `cover config reads the src attribute rendered pages use`() {
        assertEquals("src", NOVELFIRE_COVER_ATT)
        assertEquals("src", NOVELFIRE_DETAIL_COVER_ATT)

        val listHtml = """
            <div class="novel-item">
                <figure class="novel-cover">
                    <img src="/server-1/demonic-ponstar-system.jpg" alt="Demonic">
                </figure>
            </div>
        """.trimIndent()
        val listCover = Ksoup.parse(listHtml).selectFirst(NOVELFIRE_COVER_SELECTOR)
        assertEquals(
            "/server-1/demonic-ponstar-system.jpg",
            listCover?.attr(NOVELFIRE_COVER_ATT),
        )

        val detailHtml = """
            <div class="fixed-img">
                <figure class="cover">
                    <img src="https://novelfire.net/server-1/demonic-ponstar-system.jpg" alt="Demonic">
                </figure>
            </div>
        """.trimIndent()
        val detailCover = Ksoup.parse(detailHtml).selectFirst(NOVELFIRE_DETAIL_COVER_SELECTOR)
        assertEquals(
            "https://novelfire.net/server-1/demonic-ponstar-system.jpg",
            detailCover?.attr(NOVELFIRE_DETAIL_COVER_ATT),
        )
    }

    @Test
    fun `lazy loaded covers read the real data-src url`() {
        val html = """
            <div class="novel-item">
                <figure class="novel-cover">
                    <img src="data:image/gif;base64,R0lGODlhAQABAAAAACH5BAEKAAEALAAAAAABAAEAAAICTAEAOw=="
                         data-src="/server-1/shadow-slave.jpg" alt="Shadow Slave">
                </figure>
            </div>
        """.trimIndent()

        val element = Ksoup.parse(html).selectFirst(".novel-item")!!
        assertEquals("/server-1/shadow-slave.jpg", novelfireRealCoverUrl(element))
    }

    @Test
    fun `cover url prefers data-src but keeps a real src`() {
        val lazy = Ksoup.parse(
            """
            <div class="novel-item">
                <img src="data:image/gif;base64,R0lGODlhAQABAAAAACH5BAEKAAEALAAAAAABAAEAAAICTAEAOw=="
                     data-src="https://novelfire.net/server-1/demonic-ponstar-system.jpg">
            </div>
            """.trimIndent()
        ).selectFirst(".novel-item")!!
        assertEquals(
            "https://novelfire.net/server-1/demonic-ponstar-system.jpg",
            novelfireRealCoverUrl(lazy),
        )

        val plain = Ksoup.parse(
            """
            <div class="novel-item">
                <img src="/server-1/demonic-ponstar-system.jpg">
            </div>
            """.trimIndent()
        ).selectFirst(".novel-item")!!
        assertEquals("/server-1/demonic-ponstar-system.jpg", novelfireRealCoverUrl(plain))

        val placeholderOnly = Ksoup.parse(
            """
            <div class="novel-item">
                <img src="data:image/gif;base64,R0lGODlhAQABAAAAACH5BAEKAAEALAAAAAABAAEAAAICTAEAOw==">
            </div>
            """.trimIndent()
        ).selectFirst(".novel-item")!!
        assertNull(novelfireRealCoverUrl(placeholderOnly))
    }

    @Test
    fun `chapter cache round trips without losing titles`() {
        val chapters = listOf(
            ChapterInfo(
                key = "https://novelfire.net/book/shadow-slave/chapter-1",
                name = "Chapter 1 - The Beginning",
                dateUpload = 1_700_000_000_000L,
                number = 1f,
            ),
            ChapterInfo(
                key = "https://novelfire.net/book/shadow-slave/chapter-2",
                name = "Chapter 2: A Tab\tand newline\ninside",
                dateUpload = 1_700_000_100_000L,
                number = 2f,
            ),
        )

        val encoded = encodeNovelfireChapterCache(chapters, savedAt = 999L)
        val decoded = decodeNovelfireChapterCache(encoded)

        assertEquals(999L, decoded!!.first)
        assertEquals(chapters[0], decoded.second[0])
        assertEquals("Chapter 2: A Tab and newline inside", decoded.second[1].name)
        assertEquals(2f, decoded.second[1].number)
    }

    @Test
    fun `incremental refresh replaces the overlapping tail and keeps new chapters`() {
        val cached = listOf(chapter(1), chapter(2), chapter(3))
        val fetched = listOf(chapter(3), chapter(4), chapter(5))

        val merged = mergeNovelfireChapters(cached, fetched)

        assertEquals(listOf(1, 2, 3, 4, 5), merged.map { it.number.toInt() })
        assertEquals(5, merged.size)
    }

    @Test
    fun `chapter cache keys are stable and unique per novel`() {
        val first = novelfireCacheKey("book/shadow-slave")
        assertEquals(first, novelfireCacheKey("book/shadow-slave"))
        assertTrue(first != novelfireCacheKey("book/other-novel"))
        assertFalse(first.contains("/"))
    }

    private fun chapter(number: Int) = ChapterInfo(
        key = "https://novelfire.net/book/shadow-slave/chapter-$number",
        name = "Chapter $number",
        number = number.toFloat(),
    )
}
