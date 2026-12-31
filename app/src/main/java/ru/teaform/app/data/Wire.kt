package ru.teaform.app.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

internal val format = Json { ignoreUnknownKeys = true; encodeDefaults = true }

@Serializable
data class TeaPhoto(
    val url: String,
    val kind: String,
    val thumb: String? = null,
)

@Serializable
data class SessionContent(
    val header: JsonObject = JsonObject(emptyMap()),
    val brewings: List<Brewing> = emptyList(),
    val photos: List<TeaPhoto>? = null,
    val publicAccess: Boolean? = null,
)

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
    val publicAccess: Boolean = false,
    val blocked: Boolean = false,
    val slug: String? = null,
    val photos: List<TeaPhoto> = emptyList(),
) {
    fun content() = if (deleted) null else SessionContent(
        header = header,
        brewings = brewings,
        photos = photos.takeIf { it.isNotEmpty() },
        publicAccess = publicAccess.takeIf { it },
    )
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

@Serializable
data class PhotoUploadEnvelope(val data: UploadedPhoto)

@Serializable
data class UploadedPhoto(val url: String, val thumb: String? = null)

@Serializable
data class VoiceUploadEnvelope(val data: UploadedVoice)

@Serializable
data class UploadedVoice(val url: String, val duration: Double = 0.0)

@Serializable
data class SuggestionRequest(val text: String)

@Serializable
data class VkExchangeRequest(val code: String, val verifier: String)

@Serializable
data class ExtractPart(val brewingNumber: Int, val whole: Boolean = false, val transcript: String)

@Serializable
data class ExtractRequest(val parts: List<ExtractPart>)

@Serializable
data class ExtractResponse(
    val data: ExtractedForm = ExtractedForm(),
    val droppedPaths: List<String> = emptyList(),
    val offTopic: Boolean = false,
    val topic: String = "",
    val left: Int? = null,
)

@Serializable
data class ExtractedForm(
    val teaForm: Map<String, JsonElement> = emptyMap(),
    val dryAromas: List<ExtractedDescriptor> = emptyList(),
    val brewings: List<ExtractedBrewing> = emptyList(),
)

@Serializable
data class ExtractedBrewing(
    val brewingCount: Int,
    val description: String? = null,
    val brewingRating: Int? = null,
    val brewingTime: String? = null,
    val aromas: List<ExtractedDescriptor> = emptyList(),
    val tastes: List<ExtractedDescriptor> = emptyList(),
)

@Serializable
data class ExtractedDescriptor(
    val stage1: String? = null,
    val stage2: String? = null,
    val stage3: String? = null,
    val aromaStage1: String? = null,
    val aromaStage2: String? = null,
    val aromaStage3: String? = null,
    val tasteStage1: String? = null,
    val tasteStage2: String? = null,
    val tasteStage3: String? = null,
) {
    fun toPath(): List<String> {
        val s1 = stage1 ?: aromaStage1 ?: tasteStage1 ?: return emptyList()
        val s2 = stage2 ?: aromaStage2 ?: tasteStage2
        val s3 = stage3 ?: aromaStage3 ?: tasteStage3
        return listOfNotNull(s1.takeIf(String::isNotBlank), s2?.takeIf(String::isNotBlank), s3?.takeIf(String::isNotBlank))
    }
}

@Serializable
data class PublicOwnerDto(
    val name: String? = null,
    val nickname: String? = null,
    val avatar: String? = null,
) {
    fun displayName(): String = nickname?.takeIf(String::isNotBlank) ?: name?.takeIf(String::isNotBlank) ?: ""
}

@Serializable
data class PublicFeedResponse(
    val data: List<JsonObject> = emptyList(),
    val total: Int = 0,
    val page: Int = 1,
    val pages: Int = 1,
)

@Serializable
data class PublicSingleResponse(val data: JsonObject)

@Serializable
data class PublicBrewingsResponse(val data: List<Brewing> = emptyList())

@Serializable
data class PublicAromasResponse(val data: List<PublicAromaItem> = emptyList())

@Serializable
data class PublicAromaItem(
    val brewingCount: Long = 0,
    val aromaCount: Long = 1,
    val aromaStage1: String,
    val aromaStage2: String? = null,
    val aromaStage3: String? = null,
)

@Serializable
data class PublicTastesResponse(val data: List<PublicTasteItem> = emptyList())

@Serializable
data class PublicTasteItem(
    val brewingCount: Long = 0,
    val tasteCount: Long = 1,
    val tasteStage1: String,
    val tasteStage2: String? = null,
    val tasteStage3: String? = null,
)

// Omit optional null properties on each brewing and descriptor. PUT's top-level
// null remains explicit, because that is how the server receives a deletion.
private val sessionFormat = Json(format) { explicitNulls = false }
internal fun encodeContent(content: SessionContent) = sessionFormat.encodeToString(content)
internal fun encodePut(body: PutBody): String {
    val payload = body.session?.let { sessionFormat.encodeToJsonElement(SessionContent.serializer(), it) }
    val envelope = format.encodeToJsonElement(PutBody.serializer(), body) as JsonObject
    return JsonObject(envelope + ("session" to (payload ?: kotlinx.serialization.json.JsonNull))).toString()
}
