package ireader.novelbuddy

import ireader.core.source.Dependencies
import ireader.novelbuddy.shared.NovelBuddySource
import tachiyomix.annotations.Extension

@Extension
abstract class NovelBuddy(deps: Dependencies) : NovelBuddySource(deps) {
    override val id: Long get() = 1002L
    override val name: String get() = "NovelBuddy"
}
