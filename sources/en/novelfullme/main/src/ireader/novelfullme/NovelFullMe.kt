package ireader.novelfullme

import ireader.core.source.Dependencies
import ireader.novelbuddy.shared.NovelBuddySource
import tachiyomix.annotations.Extension

@Extension
abstract class NovelFullMe(deps: Dependencies) : NovelBuddySource(deps) {
    override val id: Long get() = 34L
    override val name: String get() = "NovelFull.me"
}
