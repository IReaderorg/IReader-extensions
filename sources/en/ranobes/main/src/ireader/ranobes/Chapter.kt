package ireader.ranobes

import kotlinx.serialization.Serializable

@Serializable
data class Chapter(
    val id: String,
    val title: String,
)
