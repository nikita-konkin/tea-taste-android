package ru.teaform.app.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

internal val format = Json { ignoreUnknownKeys = true; encodeDefaults = true }

@Serializable
data class SessionContent(val header: JsonObject = JsonObject(emptyMap()), val brewings: List<Brewing> = emptyList())

@Serializable
data class Brewing(
    val brewingCount: Long,
    val description: String? = null,
    val brewingRating: Long? = null,
    val brewingTime: String? = null,
    val aromas: List<Aroma> = emptyList(),
    val tastes: List<Taste> = emptyList(),
)

@Serializable
data class Aroma(val aromaCount: Long, val aromaStage1: String, val aromaStage2: String? = null, val aromaStage3: String? = null)

@Serializable
data class Taste(val tasteCount: Long, val tasteStage1: String, val tasteStage2: String? = null, val tasteStage3: String? = null)

@Serializable
data class RemoteSession(
    val sessionId: String,
    val seq: Long,
    val revision: Long,
    val deleted: Boolean = false,
    val header: JsonObject = JsonObject(emptyMap()),
    val brewings: List<Brewing> = emptyList(),
    val createdAt: String? = null,
    val updatedAt: String? = null,
) {
    fun content() = if (deleted) null else SessionContent(header, brewings)
}

@Serializable
data class Bootstrap(val sessions: List<RemoteSession>, val cursor: String, val nextPage: String? = null)

@Serializable
data class Changes(val changes: List<RemoteSession>, val cursor: String, val hasMore: Boolean = false)

@Serializable
data class PutBody(val baseRevision: Long, val operationId: String, val session: SessionContent?)

sealed interface PushResult

@Serializable
data class Acknowledgement(val revision: Long) : PushResult

@Serializable
data class Rejected(val revision: Long, val current: RemoteSession?) : PushResult

// Omit optional null properties on each brewing and descriptor. PUT's top-level
// null remains explicit, because that is how the server receives a deletion.
private val sessionFormat = Json(format) { explicitNulls = false }
internal fun encodeContent(content: SessionContent) = sessionFormat.encodeToString(content)
internal fun encodePut(body: PutBody): String {
    val payload = body.session?.let { sessionFormat.encodeToJsonElement(SessionContent.serializer(), it) }
    val envelope = format.encodeToJsonElement(PutBody.serializer(), body) as JsonObject
    return JsonObject(envelope + ("session" to (payload ?: kotlinx.serialization.json.JsonNull))).toString()
}
