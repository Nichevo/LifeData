package app.lifedata.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** A stop that became a pause when the trips either side of it were joined. */
@Serializable
data class Pause(
    val startMs: Long, val endMs: Long, val placeId: Long, val categoryId: Long? = null,
    val source: String = "auto", val locked: Boolean = false, val note: String? = null, val fixed: Int = 0, val tags: String? = null,
)

object Pauses {
    private val json = Json { ignoreUnknownKeys = true }
    private val list = ListSerializer(Pause.serializer())

    fun encode(pauses: List<Pause>): String? = if (pauses.isEmpty()) null else json.encodeToString(list, pauses)
    fun decode(text: String?): List<Pause> = text?.let { runCatching { json.decodeFromString(list, it) }.getOrNull() }.orEmpty()
}
