package ireader.galaxynovels

import ireader.test.checkChapterFetch
import org.junit.Test

class ChapterFetchTest {
    @Test
    fun directAndCapturedChapters() = checkChapterFetch(
        { deps -> object : GalaxyNovels(deps) {} },
        "https://galaxynovels.com/novel/book/chapter-1/",
        """<div class="wor-reader-text-surface"><p>Chapter text</p></div>""",
    )
}
