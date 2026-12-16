package ireader.novelshub

import ireader.core.source.Dependencies
import ireader.noveldex.shared.NovelDexReader
import tachiyomix.annotations.AutoSourceId
import tachiyomix.annotations.Extension

@Extension
@AutoSourceId(seed = "Novelshub")
abstract class Novelshub(deps: Dependencies) : NovelDexReader(deps) {
    override val name = "Novelshub"
}
