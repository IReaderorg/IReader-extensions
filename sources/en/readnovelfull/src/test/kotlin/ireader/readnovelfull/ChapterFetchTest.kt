package ireader.readnovelfull

import ireader.test.checkChapterFetch
import org.junit.Test

class ChapterFetchTest {
    @Test
    fun directAndCapturedChapters() = checkChapterFetch(
        { deps -> object : ReadNovelFull(deps) {} },
        "https://readnovelfull.com/book/chapter-1-test.html",
        """<div id="chr-content"><p>Chapter text</p></div>""",
    )
}
