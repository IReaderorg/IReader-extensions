package ireader.novelarab

import io.ktor.client.engine.mock.respond
import ireader.core.source.model.ChapterInfo
import ireader.core.source.model.ImageUrl
import ireader.test.checkChapterFetch
import ireader.test.withSource
import org.junit.Assert.assertEquals
import org.junit.Test

class ChapterFetchTest {
    @Test
    fun directAndCapturedChapters() = checkChapterFetch(
        { deps -> object : NovelArab(deps) {} },
        "https://novelarab.com/manga/book/chapter-1/",
        """<div class="reading-content"><p>Chapter text</p></div>""",
    )

    @Test
    fun imagePagesDoNotNeedARenderingRetry() = withSource(
        { deps -> object : NovelArab(deps) {} },
        { respond("""<div class="reading-content"><img class="wp-manga-chapter-img" src="https://novelarab.com/page.png"></div>""") },
    ) { source ->
        val chapter = ChapterInfo("https://novelarab.com/manga/book/chapter-1/", "One")
        assertEquals(listOf(ImageUrl("https://novelarab.com/page.png")), source.getPageList(chapter, emptyList()))
    }
}
