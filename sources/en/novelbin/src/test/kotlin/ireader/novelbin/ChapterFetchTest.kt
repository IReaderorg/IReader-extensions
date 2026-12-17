package ireader.novelbin

import ireader.test.checkChapterFetch
import org.junit.Test

class ChapterFetchTest {
    @Test
    fun directAndCapturedChapters() = checkChapterFetch(
        { deps -> object : NovelBin(deps) {} },
        "https://novelbin.com/b/book/chapter-1",
        """<div id="chr-content"><p>Chapter text</p></div>""",
    )
}
