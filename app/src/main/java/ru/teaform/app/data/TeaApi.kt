package ru.teaform.app.data

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import ru.teaform.app.BuildConfig
import java.io.File
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

@Serializable
data class Account(val id: String, val email: String)

@Serializable
private data class SignIn(val email: String, val password: String)
@Serializable
private data class SignUpBody(val name: String, val email: String, val password: String)
@Serializable
private data class ResetRequestBody(val email: String)
@Serializable
private data class ResetConfirmBody(val token: String, val newPassword: String)
@Serializable
private data class MessageAnswer(val ok: Boolean = false, val message: String = "")
@Serializable
private data class PublicSettingsEnvelope(val data: PublicSettings = PublicSettings())
@Serializable
private data class PublicSettings(val registrationOpen: Boolean = true)
@Serializable
private data class Confirmation(val password: String)
@Serializable
private data class Answer(val ok: Boolean)
@Serializable
private data class Profile(val data: User)
@Serializable
private data class User(val _id: String, val email: String)
@Serializable
private data class Problem(val message: String? = null, val code: String? = null, val validation: Map<String, Validation> = emptyMap())
@Serializable
private data class Validation(val message: String? = null)

class TeaApi(private val base: HttpUrl, private val client: OkHttpClient, private val locale: () -> String) : SyncApi {
    override suspend fun put(id: String, body: String): PushResult {
        val result = send("PUT", endpoint("sync", "session", id), body, allowed = 409)
        return if (result.status == 409) format.decodeFromString<Rejected>(result.body)
        else format.decodeFromString<Acknowledgement>(result.body)
    }

    override suspend fun bootstrap(page: String?): Bootstrap {
        val url = endpoint("sync", "bootstrap").newBuilder().apply { if (page != null) addQueryParameter("page", page) }.build()
        return format.decodeFromString(send("GET", url).body)
    }

    override suspend fun changes(cursor: String): Changes {
        val url = endpoint("sync", "changes").newBuilder().addQueryParameter("cursor", cursor).build()
        return format.decodeFromString(send("GET", url).body)
    }

    override suspend fun uploadPhoto(file: File): UploadedPhoto {
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("photo", file.name, file.asRequestBody("image/jpeg".toMediaType()))
            .build()
        val reply = sendMultipart("POST", endpoint("upload", "tea-photo"), body)
        return format.decodeFromString<PhotoUploadEnvelope>(reply.body).data
    }

    override suspend fun deletePhoto(filename: String) {
        send("DELETE", endpoint("upload", "tea-photo", filename), allowed = 204)
    }

    override suspend fun uploadVoice(file: File): UploadedVoice {
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("audio", file.name, file.asRequestBody("audio/wav".toMediaType()))
            .build()
        val reply = sendMultipart("POST", endpoint("upload", "voice"), body)
        return format.decodeFromString<VoiceUploadEnvelope>(reply.body).data
    }

    override suspend fun submitSuggestion(text: String) {
        send("POST", endpoint("suggestions"), format.encodeToString(SuggestionRequest(text)))
    }

    suspend fun extract(parts: List<ExtractPart>): ExtractResponse {
        val reply = send("POST", endpoint("extract"), format.encodeToString(ExtractRequest(parts)))
        return format.decodeFromString(reply.body)
    }

    suspend fun publicForms(page: Int = 1, limit: Int = 20, teaType: String? = null): PublicFeedResponse {
        val url = endpoint("public-forms").newBuilder()
            .addQueryParameter("page", page.toString())
            .addQueryParameter("limit", limit.toString())
            .apply { if (!teaType.isNullOrBlank()) addQueryParameter("type", teaType) }
            .build()
        return format.decodeFromString(send("GET", url).body)
    }

    suspend fun publicFormDetail(sessionId: String): SessionContent {
        val form = format.decodeFromString<PublicSingleResponse>(send("GET", endpoint("public-form", sessionId)).body).data
        val brews = runCatching {
            format.decodeFromString<PublicBrewingsResponse>(send("GET", endpoint("public-brewings", sessionId)).body).data
        }.getOrDefault(emptyList())
        val aromas = runCatching {
            format.decodeFromString<PublicAromasResponse>(send("GET", endpoint("public-aromas", sessionId)).body).data
        }.getOrDefault(emptyList())
        val tastes = runCatching {
            format.decodeFromString<PublicTastesResponse>(send("GET", endpoint("public-tastes", sessionId)).body).data
        }.getOrDefault(emptyList())

        val baseContent = parsePublicFormObject(form)
        val grouped = linkedMapOf<Long, Brewing>()
        brews.forEach { grouped[it.brewingCount] = it.copy(aromas = emptyList(), tastes = emptyList()) }
        aromas.forEach { a ->
            val s1 = cleanStage(a.aromaStage1) ?: return@forEach
            val current = grouped[a.brewingCount] ?: Brewing(a.brewingCount)
            grouped[a.brewingCount] = current.copy(
                aromas = current.aromas + Aroma(a.aromaCount, s1, cleanStage(a.aromaStage2), cleanStage(a.aromaStage3)),
            )
        }
        tastes.forEach { t ->
            val s1 = cleanStage(t.tasteStage1) ?: return@forEach
            val current = grouped[t.brewingCount] ?: Brewing(t.brewingCount)
            grouped[t.brewingCount] = current.copy(
                tastes = current.tastes + Taste(t.tasteCount, s1, cleanStage(t.tasteStage2), cleanStage(t.tasteStage3)),
            )
        }
        return baseContent.copy(brewings = grouped.values.sortedBy { it.brewingCount })
    }

    suspend fun signIn(email: String, password: String): Account {
        val answer = send("POST", endpoint("sign-in"), format.encodeToString(SignIn(email, password)))
        if (!format.decodeFromString<Answer>(answer.body).ok) throw HttpFailure(400, "invalid_response")
        val profile = format.decodeFromString<Profile>(send("GET", endpoint("profile", "me")).body).data
        return Account(profile._id, profile.email)
    }

    suspend fun isRegistrationOpen(): Boolean {
        val reply = send("GET", endpoint("settings"))
        return format.decodeFromString<PublicSettingsEnvelope>(reply.body).data.registrationOpen
    }

    suspend fun signUp(name: String, email: String, password: String) {
        send("POST", endpoint("sign-up"), format.encodeToString(SignUpBody(name, email, password)))
    }

    suspend fun requestPasswordReset(email: String): String {
        val reply = send("POST", endpoint("password-reset", "request"), format.encodeToString(ResetRequestBody(email)))
        return format.decodeFromString<MessageAnswer>(reply.body).message
    }

    suspend fun confirmPasswordReset(token: String, newPassword: String): String {
        val reply = send("POST", endpoint("password-reset", "confirm"), format.encodeToString(ResetConfirmBody(token, newPassword)))
        return format.decodeFromString<MessageAnswer>(reply.body).message
    }

    suspend fun exchangeVkCode(code: String, verifier: String): Account {
        val answer = send("POST", endpoint("auth", "vk", "exchange"), format.encodeToString(VkExchangeRequest(code, verifier)))
        if (!format.decodeFromString<Answer>(answer.body).ok) throw HttpFailure(400, "invalid_response")
        val profile = format.decodeFromString<Profile>(send("GET", endpoint("profile", "me")).body).data
        return Account(profile._id, profile.email)
    }

    suspend fun signOut() {
        send("POST", endpoint("sign-out"), "{}")
    }

    suspend fun deleteAccount(password: String) {
        val reply = send("DELETE", endpoint("profile", "me"), format.encodeToString(Confirmation(password)))
        if (!format.decodeFromString<Answer>(reply.body).ok) throw HttpFailure(400, "invalid_response")
    }

    fun vkStartUrl(challenge: String): String = endpoint("auth", "vk").newBuilder()
        .addQueryParameter("locale", locale())
        .addQueryParameter("returnTo", "app")
        .addQueryParameter("challenge", challenge)
        .build()
        .toString()

    fun resolveMediaUrl(path: String): String {
        if (path.startsWith("http://") || path.startsWith("https://")) return path
        val root = base.newBuilder().encodedPath("/").build().toString().trimEnd('/')
        return if (path.startsWith("/")) "$root$path" else "$root/$path"
    }

    private fun endpoint(vararg parts: String): HttpUrl = base.newBuilder().apply {
        parts.forEach { addPathSegment(it) }
    }.build()

    private data class Reply(val status: Int, val body: String)

    private suspend fun send(method: String, url: HttpUrl, body: String? = null, allowed: Int? = null): Reply {
        val request = Request.Builder().url(url)
            .header("X-Locale", locale())
            .header("X-App-Version", BuildConfig.VERSION_CODE.toString())
            .method(method, body?.toRequestBody("application/json".toMediaType()))
            .build()
        return execute(request, allowed)
    }

    private suspend fun sendMultipart(method: String, url: HttpUrl, body: MultipartBody, allowed: Int? = null): Reply {
        val request = Request.Builder().url(url)
            .header("X-Locale", locale())
            .header("X-App-Version", BuildConfig.VERSION_CODE.toString())
            .method(method, body)
            .build()
        return execute(request, allowed)
    }

    private suspend fun execute(request: Request, allowed: Int?): Reply = suspendCancellableCoroutine { continuation ->
        val call = client.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)
            override fun onResponse(call: Call, response: Response) {
                try {
                    val reply = response.use {
                        val text = it.body.string()
                        if (!it.isSuccessful && it.code != allowed) {
                            val problem = runCatching { format.decodeFromString<Problem>(text) }.getOrNull()
                            val message = problem?.validation?.values?.firstNotNullOfOrNull { entry -> entry.message }
                                ?: problem?.message ?: "HTTP ${it.code}"
                            throw HttpFailure(it.code, message, problem?.code)
                        }
                        Reply(it.code, text)
                    }
                    continuation.resume(reply)
                } catch (failure: IOException) {
                    continuation.resumeWithException(failure)
                }
            }
        })
    }
}

private val publicHeaderKeys = setOf(
    "nameRU", "country", "shop", "type", "weight", "water", "volume",
    "temperature", "price", "teaware", "brewingtype", "averageRating",
    "description", "dryAromaDescription",
)

private fun cleanStage(value: String?): String? {
    val trimmed = value?.trim().orEmpty()
    return trimmed.takeIf { it.isNotEmpty() && !it.equals("none", ignoreCase = true) }
}

internal fun parsePublicFormObject(form: JsonObject): SessionContent {
    val header = JsonObject(form.filterKeys { it in publicHeaderKeys })
    val photos = (form["photos"] as? JsonArray)?.mapNotNull { el ->
        runCatching { format.decodeFromString<TeaPhoto>(el.toString()) }.getOrNull()
    }
    return SessionContent(
        header = header,
        brewings = emptyList(),
        photos = photos?.takeIf { it.isNotEmpty() },
        publicAccess = true,
    )
}

internal fun parsePublicSummaryContent(payload: String): SessionContent? = runCatching {
    parsePublicFormObject(format.parseToJsonElement(payload).jsonObject)
}.getOrNull()

internal fun parsePublicFeedRow(obj: JsonObject, now: Long = System.currentTimeMillis()): PublicTastingRow? {
    val sessionId = obj["sessionId"]?.jsonPrimitive?.contentOrNull ?: return null
    val title = obj["nameRU"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank) ?: return null
    val slug = obj["slug"]?.jsonPrimitive?.contentOrNull
    val teaType = obj["type"]?.jsonPrimitive?.contentOrNull
    val ownerObj = obj["owner"] as? JsonObject
    val author = ownerObj?.let {
        runCatching { format.decodeFromString<PublicOwnerDto>(it.toString()).displayName() }.getOrNull()
    }?.takeIf(String::isNotBlank)
    val rating = (obj["averageRating"] as? JsonPrimitive)?.doubleOrNull
    val createdAt = obj["createdAt"]?.jsonPrimitive?.contentOrNull?.let {
        runCatching { java.time.Instant.parse(it).toEpochMilli() }.getOrNull()
    }
    val photos = obj["photos"] as? JsonArray
    val firstPhoto = photos?.firstOrNull()?.let { runCatching { it.jsonObject }.getOrNull() }
    val thumbUrl = firstPhoto?.get("thumb")?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank)
        ?: firstPhoto?.get("url")?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank)
    return PublicTastingRow(
        sessionId = sessionId,
        slug = slug,
        title = title,
        teaType = teaType,
        author = author,
        averageRating = rating,
        createdAt = createdAt,
        thumbUrl = thumbUrl,
        payload = obj.toString(),
        fetchedAt = now,
    )
}
