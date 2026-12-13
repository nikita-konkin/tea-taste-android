package ru.teaform.app.data

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.Serializable
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

@Serializable
data class Account(val id: String, val email: String)

@Serializable
private data class SignIn(val email: String, val password: String)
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

    suspend fun signIn(email: String, password: String): Account {
        val answer = send("POST", endpoint("sign-in"), format.encodeToString(SignIn(email, password)))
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

    private fun endpoint(vararg parts: String): HttpUrl = base.newBuilder().apply {
        parts.forEach { addPathSegment(it) }
    }.build()

    private data class Reply(val status: Int, val body: String)

    private suspend fun send(method: String, url: HttpUrl, body: String? = null, allowed: Int? = null): Reply {
        val request = Request.Builder().url(url)
            .header("X-Locale", locale())
            .method(method, body?.toRequestBody("application/json".toMediaType()))
            .build()
        return suspendCancellableCoroutine { continuation ->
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
}
