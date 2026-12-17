package ireader.wtrlab

import ireader.test.checkChapterFetch
import org.junit.Test

class ChapterFetchTest {
    @Test
    fun directAndCapturedChapters() = checkChapterFetch(
        { deps -> object : WtrLab(deps) {} },
        "https://wtr-lab.com/en/novel/312/sample/chapter-11?service=web",
        """<div id="chapter-11"><div class="chapter-body" data-chapter-id="7"><p class="wtr-line" data-line="0">Chapter text</p></div></div>""",
    )
}
