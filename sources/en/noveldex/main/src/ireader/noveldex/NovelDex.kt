package ireader.noveldex

import ireader.core.source.Dependencies
import ireader.noveldex.shared.NovelDexReader
import tachiyomix.annotations.AutoSourceId
import tachiyomix.annotations.Extension

@Extension
@AutoSourceId(seed = "NovelDex")
abstract class NovelDex(deps: Dependencies) : NovelDexReader(deps) {
    override val name = "NovelDex"
}
