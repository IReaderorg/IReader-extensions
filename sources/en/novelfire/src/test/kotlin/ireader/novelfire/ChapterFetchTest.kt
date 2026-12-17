package ireader.novelfire

import ireader.test.checkChapterFetch
import org.junit.Test

class ChapterFetchTest {
    @Test
    fun directAndCapturedChapters() = checkChapterFetch(
        { deps -> object : Novelfire(deps) {} },
        "https://novelfire.net/book/sample/chapter-1",
        """<div id="content"><p>Chapter text</p></div>""",
    )
}
