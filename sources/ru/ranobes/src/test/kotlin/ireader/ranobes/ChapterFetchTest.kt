package ireader.ranobes

import ireader.test.checkChapterFetch
import org.junit.Test

class ChapterFetchTest {
    @Test
    fun directAndCapturedChapters() = checkChapterFetch(
        { deps -> object : Ranobes(deps) {} },
        "https://ranobes.com/chapters/book/123-1.html",
        """<div class="text"><p>Chapter text</p></div>""",
    )
}
