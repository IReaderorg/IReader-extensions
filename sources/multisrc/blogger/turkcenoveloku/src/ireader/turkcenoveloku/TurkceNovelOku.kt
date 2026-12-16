package ireader.turkcenoveloku

import ireader.blogger.TurkishBlogger
import ireader.core.source.Dependencies
import tachiyomix.annotations.AutoSourceId
import tachiyomix.annotations.Extension

@Extension
@AutoSourceId(seed = "TurkceNovelOku")
abstract class TurkceNovelOku(deps: Dependencies) : TurkishBlogger(
    deps = deps,
    blogId = "5769962210106779661",
    baseUrl = "https://turkcenoveloku.blogspot.com",
    name = "Türkçe Novel Oku",
) {
    override val id: Long get() = TurkceNovelOkuSourceId.ID
}
