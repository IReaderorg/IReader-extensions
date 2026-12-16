package ireader.wtrlab

import com.fleeksoft.ksoup.Ksoup
import ireader.core.source.model.MangaInfo
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WtrLabTest {
    private val key = "https://wtr-lab.com/en/novel/312/sample"
    private val row = """
        {"id":42,"raw_id":312,"slug":"sample","status":1,
         "data":{"title":"Sample","author":"Writer","image":"https://img.wtr-lab.com/cover.png","description":"Story"}}
    """.trimIndent()

    private fun page(props: String) = Ksoup.parse(
        """<script id="__NEXT_DATA__" type="application/json">{"props":{"pageProps":$props}}</script>""",
    )

    @Test
    fun `catalogue uses the public raw ID and total count`() {
        val doc = page("""{"series":[$row],"count":11}""")
        assertTrue(wtrCatalogue(doc, 1).hasNextPage)
        val last = wtrCatalogue(doc, 2)
        assertFalse(last.hasNextPage)
        assertEquals(key, last.mangas.single().key)
        assertEquals("https://img.wtr-lab.com/cover.png", last.mangas.single().cover)
    }

    @Test
    fun `search suggestions are a single result set`() {
        val response = Json.parseToJsonElement("""{"success":true,"data":[$row]}""").jsonObject
        val results = wtrSearch(response)
        assertEquals("Sample", results.mangas.single().title)
        assertEquals(key, results.mangas.single().key)
        assertFalse(results.hasNextPage)
    }

    @Test
    fun `details read nested series data and genre links`() {
        val doc = page("""{"serie":{"serie_data":$row}}""")
        doc.body().append("""<a href="/en/novel-list?genre=9">fantasy</a><a href="/en/tags/1">tag</a>""")
        val result = wtrDetails(doc, MangaInfo(key = key, title = "Old"))
        assertEquals("Writer", result.author)
        assertEquals("Story", result.description)
        assertEquals(listOf("fantasy"), result.genres)
        assertEquals(MangaInfo.COMPLETED, result.status)
    }

    @Test
    fun `chapter eleven uses guest web translation and only explicit free chapters are listed`() {
        val response = Json.parseToJsonElement(
            """{"chapters":[
                {"order":12,"locked":true,"title":"Locked"},
                {"order":13,"title":"Unknown"},
                {"order":11,"locked":false,"title":"Eleven"},
                {"order":10,"locked":false,"title":"Ten"},
                {"order":10,"locked":false,"title":"Duplicate"}
            ]}""",
        ).jsonObject
        val chapters = wtrChapters(key, response)
        assertEquals(listOf("Ten", "Eleven"), chapters.map { it.name })
        assertEquals("$key/chapter-11?service=web", chapters.last().key)
    }

    @Test
    fun `rendered reader excludes ads and adjacent preloaded chapters`() {
        val doc = Ksoup.parse(
            """
            <div id="chapter-11"><div class="chapter-body" data-chapter-id="7">
                <div class="wtr-line pr-line-text" data-line="0">First <b>line</b>.</div>
                <div>Advertisement</div>
                <div class="wtr-line" data-line="1"> </div>
                <div class="wtr-line" data-line="2">Last.</div>
            </div></div>
            <div id="chapter-12"><div class="chapter-body" data-chapter-id="8">
                <div class="wtr-line" data-line="0">Next chapter</div>
            </div></div>
            """,
        )
        assertEquals(listOf("First line.", "Last."), wtrContent(doc, 11))
    }

    @Test
    fun `AI preview notices do not become chapter text`() {
        val doc = Ksoup.parse(
            """<div id="chapter-11"><div class="chapter-body">Sign in or choose Web Translation</div></div>""",
        )
        assertTrue(wtrContent(doc, 11).isEmpty())
    }
}
