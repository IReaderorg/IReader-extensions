package ireader.pandanovel

import ireader.test.checkChapterFetch
import org.junit.Test

class ChapterFetchTest {
    @Test
    fun directAndCapturedChapters() = checkChapterFetch(
        { deps -> object : PandaNovel(deps) {} },
        "https://www.panda-novel.com/chapter/1",
        """<div id="novelArticle2"><p>Chapter text</p></div>""",
    )
}
