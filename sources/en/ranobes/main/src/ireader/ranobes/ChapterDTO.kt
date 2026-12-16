package ireader.ranobes

import kotlinx.serialization.Serializable

@Serializable
data class ChapterDTO(
    val book_id: Int? = null,
    val chapters: List<Chapter>,
    val pages_count: Int = 1,
)
