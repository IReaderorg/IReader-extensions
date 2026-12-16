package ireader.lnmakineceviri

import ireader.blogger.TurkishBlogger
import ireader.core.source.Dependencies
import tachiyomix.annotations.AutoSourceId
import tachiyomix.annotations.Extension

@Extension
@AutoSourceId(seed = "LnMakineCeviri")
abstract class LnMakineCeviri(deps: Dependencies) : TurkishBlogger(
    deps = deps,
    blogId = "1120180805788899618",
    baseUrl = "https://lnmakineceviri.blogspot.com",
    name = "Türkçe Novel Oku Makine Çeviri",
) {
    override val id: Long get() = LnMakineCeviriSourceId.ID
}
