package ireader.ranobes

import ireader.test.checkChapterFetch
import org.junit.Test

class ChapterFetchTest {
    @Test
    fun directAndCapturedChapters() = checkChapterFetch(
        { deps -> object : Ranobes(deps) {} },
        "https://ranobes.top/read-4.html",
        """<div class="shortstory"><p>Chapter text</p></div>""",
    )
}
