package ru.teaform.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.OkHttpClient

data class LoginView(val account: Account?, val canSync: Boolean)

class AccountRepository(
    private val base: HttpUrl,
    private val http: OkHttpClient,
    private val locale: () -> String,
    private val storage: LoginStorage,
    private val store: SessionStore,
    private val vk: VkAttempt,
) {
    private val gate = Mutex()
    @Volatile private var stored = storage.read()
    private val _login = MutableStateFlow(stored.view())
    val login = _login.asStateFlow()

    private fun StoredLogin.view() = LoginView(account, JwtJar(base, cookie).loadForRequest(base).isNotEmpty())

    private fun set(login: StoredLogin) {
        storage.write(login)
        stored = login
        _login.value = login.view()
    }

    private fun activeApi() = api(JwtJar(base, stored.cookie) { cookie -> set(stored.copy(cookie = cookie)) })
    private fun publicApi() = TeaApi(base, http, locale)
    private fun api(jar: JwtJar) = TeaApi(base, http.newBuilder().cookieJar(jar).build(), locale)

    suspend fun vkStartUrl(): String = withContext(Dispatchers.IO) { publicApi().vkStartUrl(vk.challenge()) }
    fun resolveMediaUrl(path: String): String = publicApi().resolveMediaUrl(path)

    suspend fun signIn(email: String, password: String) = serialized {
        completeErasure()
        var candidate: String? = null
        val account = api(JwtJar(base, persist = { candidate = it })).signIn(email, password)
        checkNotNull(candidate)
        set(StoredLogin(account, candidate))
        account
    }

    suspend fun isRegistrationOpen(): Boolean = withContext(Dispatchers.IO) {
        runCatching { publicApi().isRegistrationOpen() }.getOrDefault(true)
    }

    suspend fun signUp(name: String, email: String, password: String): Account = serialized {
        completeErasure()
        var candidate: String? = null
        val client = api(JwtJar(base, persist = { candidate = it }))
        client.signUp(name, email, password)
        val account = client.signIn(email, password)
        checkNotNull(candidate)
        set(StoredLogin(account, candidate))
        account
    }

    suspend fun requestPasswordReset(email: String): String = withContext(Dispatchers.IO) {
        publicApi().requestPasswordReset(email)
    }

    suspend fun confirmPasswordReset(token: String, newPassword: String): String = withContext(Dispatchers.IO) {
        publicApi().confirmPasswordReset(token, newPassword)
    }

    suspend fun signInWithVkCode(code: String) = serialized {
        val verifier = vk.verifier() ?: throw HttpFailure(401, "vk_failed")
        completeErasure()
        var candidate: String? = null
        val account = api(JwtJar(base, persist = { candidate = it })).exchangeVkCode(code, verifier)
        checkNotNull(candidate)
        set(StoredLogin(account, candidate))
        account
    }

    suspend fun signOut() = serialized {
        activeApi().signOut()
        set(StoredLogin())
    }

    suspend fun delete(password: String) = serialized {
        val owner = checkNotNull(stored.account).id
        // The cookie-clearing response and account wipe are committed together
        // via a durable marker, which is completed next time if the process stops.
        api(JwtJar(base, stored.cookie)).deleteAccount(password)
        withContext(NonCancellable) {
            set(StoredLogin(eraseOwner = owner))
            completeErasure()
        }
    }

    suspend fun recoverDeletion() = serialized { completeErasure() }

    private suspend fun completeErasure() {
        val owner = stored.eraseOwner ?: return
        store.erase(owner)
        set(StoredLogin())
    }

    suspend fun sync(): SyncResult = serialized {
        val account = stored.account ?: return@serialized SyncResult.DONE
        if (stored.cookie == null) return@serialized SyncResult.AUTH_REQUIRED
        val result = SyncEngine(store, activeApi()).run(account.id)
        if (result == SyncResult.AUTH_REQUIRED && stored.cookie != null) set(stored.copy(cookie = null))
        result
    }

    suspend fun submitSuggestion(text: String): Boolean = withContext(Dispatchers.IO) {
        val owner = stored.account?.id ?: return@withContext false
        val trimmed = text.trim()
        if (stored.cookie != null) {
            try {
                activeApi().submitSuggestion(trimmed)
                return@withContext true
            } catch (_: Exception) {
                // Offline or transient failure: fall through to local outbox.
            }
        }
        store.queueSuggestion(owner, trimmed)
        false
    }

    suspend fun extract(parts: List<ExtractPart>): ExtractResponse = withContext(Dispatchers.IO) {
        if (stored.cookie == null) throw HttpFailure(401, "Sign in required")
        activeApi().extract(parts)
    }

    suspend fun refreshPublicFeed(teaType: String? = null): Boolean = withContext(Dispatchers.IO) {
        try {
            val response = publicApi().publicForms(page = 1, limit = 30, teaType = teaType)
            val rows = response.data.mapNotNull { parsePublicFeedRow(it) }
            if (rows.isNotEmpty()) store.cachePublicFeed(rows)
            true
        } catch (_: Exception) {
            false
        }
    }

    suspend fun loadPublicDetail(sessionId: String): SessionContent? = withContext(Dispatchers.IO) {
        try {
            val content = publicApi().publicFormDetail(sessionId)
            store.cachePublicDetail(sessionId, content)
            content
        } catch (_: Exception) {
            store.publicTasting(sessionId)?.detailPayload?.let {
                runCatching { format.decodeFromString<SessionContent>(it) }.getOrNull()
            }
        }
    }

    private suspend fun <T> serialized(block: suspend () -> T): T =
        withContext(Dispatchers.IO) { gate.withLock { block() } }
}
