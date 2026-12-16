package ireader.novelfullme

import io.ktor.client.engine.mock.respond
import ireader.core.source.model.ChapterInfo
import ireader.core.source.model.MangaInfo
import ireader.core.source.model.Text
import ireader.test.withSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NovelFullMeTest {
    private val broken = "https://novelfull.mehttps//novelbuddy.io/novel/mtl-supreme-god-emperor"
    private val path = "/titles/32Z9PL4D-mtl-supreme-god-emperor"

    private fun page(values: String) =
        """<script id="__NEXT_DATA__">{"props":{"pageProps":{$values}}}</script>"""

    @Test
    fun oldDoubleHostKeysResolveExactWorksAndNeverOpenTheWrongChapter() = withSource(
        { deps -> object : NovelFullMe(deps) {} },
        { request ->
            when (val url = request.url.toString()) {
                "https://novelbuddy.me/search?q=supreme%20god%20emperor&page=1" -> respond(
                    page(
                        """"ssrItems":[
                            {"slug":"supreme-god","url":"/titles/Unrelated-supreme-god"},
                            {"slug":"mtl-supreme-god-emperor","url":"$path"}
                        ]"""
                    )
                )
                "https://novelbuddy.me$path" -> respond(
                    page(""""initialManga":{"url":"$path","name":"Supreme God Emperor"}""")
                )
                "https://api.novelbuddy.me/titles/32Z9PL4D/chapters" -> respond(
                    """{"success":true,"data":{"chapters":[
                        {"name":"Vol 4 Chapter 5472","number":5472,"url":"$path/abc-chapter-5472vol-4-title"},
                        {"name":"Chapter 1","number":1,"url":"$path/def-chapter-1"}
                    ]}}"""
                )
                "https://novelbuddy.me$path/abc-chapter-5472vol-4-title" -> respond(
                    page(""""initialChapter":{"content":"<p>Restored chapter</p>"}""")
                )
                else -> error("Unexpected URL: $url")
            }
        }
    ) { source ->
        assertEquals(34L, source.id)
        val manga = MangaInfo(broken, "Old")
        assertEquals("https://novelbuddy.me$path", source.getMangaDetails(manga, emptyList()).key)
        assertEquals(2, source.getChapterList(manga, emptyList()).size)
        val available = ChapterInfo("$broken/v4-chapter-5472-title", "Legacy")
        assertEquals(listOf(Text("Restored chapter")), source.getPageList(available, emptyList()))

        val missing = ChapterInfo("$broken/v4-chapter-5486-are-you-sure-youre-telling-the-truth", "Legacy")
        val failure = runCatching { source.getPageList(missing, emptyList()) }.exceptionOrNull()
        assertTrue(failure?.message?.contains("no longer lists this chapter") == true)
    }
}
