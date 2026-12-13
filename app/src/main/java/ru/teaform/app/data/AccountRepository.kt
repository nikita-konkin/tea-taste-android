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
    private fun api(jar: JwtJar) = TeaApi(base, http.newBuilder().cookieJar(jar).build(), locale)

    suspend fun signIn(email: String, password: String) = serialized {
        completeErasure()
        var candidate: String? = null
        val account = api(JwtJar(base, persist = { candidate = it })).signIn(email, password)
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

    private suspend fun <T> serialized(block: suspend () -> T): T =
        withContext(Dispatchers.IO) { gate.withLock { block() } }
}
