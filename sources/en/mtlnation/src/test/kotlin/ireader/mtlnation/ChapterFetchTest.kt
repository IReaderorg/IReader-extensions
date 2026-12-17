package ireader.mtlnation

import ireader.test.checkChapterFetch
import org.junit.Test

class ChapterFetchTest {
    @Test
    fun directAndCapturedChapters() = checkChapterFetch(
        { deps -> object : MtlNation(deps) {} },
        "https://reader-hub.com/book/chapter-1",
        """<div class="font-poppins"><p>Chapter text</p></div>""",
    )
}
