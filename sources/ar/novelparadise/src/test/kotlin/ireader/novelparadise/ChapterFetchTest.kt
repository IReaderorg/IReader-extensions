package ireader.novelparadise

import ireader.core.source.model.ChapterInfo
import ireader.core.source.model.Command
import ireader.test.checkChapterFetch
import ireader.test.withSource
import org.junit.Assert.assertTrue
import org.junit.Test

class ChapterFetchTest {
    private val key = "https://www.novelsparadise.site/np-light/series/book/chapter-1/"

    @Test
    fun directAndCapturedChapters() = checkChapterFetch(
        { deps -> object : NovelParadise(deps) {} },
        key,
        """<section class="chapter-content"><p>Chapter text</p></section>""",
    )

    @Test
    fun manualCaptureIsAvailableAndIgnoresAHeadingAlone() = withSource(
        { deps -> object : NovelParadise(deps) {} },
        { error("Unexpected request") },
    ) { source ->
        assertTrue(source.getCommands().any { it is Command.Content.Fetch })
        val capture = Command.Content.Fetch(key, "<h1>Loading</h1>")
        assertTrue(source.getPageList(ChapterInfo(key, "One"), listOf(capture)).isEmpty())
    }
}
