package ireader.mtlarabic

import ireader.test.checkChapterFetch
import org.junit.Test

class ChapterFetchTest {
    @Test
    fun directAndCapturedChapters() = checkChapterFetch(
        { deps -> object : MtlArabic(deps) {} },
        "https://mtlarabic.com/story/1",
        """<div id="chapterText"><p>Chapter text</p></div>""",
    )
}
