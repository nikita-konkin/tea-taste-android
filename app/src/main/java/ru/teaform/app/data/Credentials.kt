package ru.teaform.app.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import kotlinx.serialization.Serializable
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.StandardCopyOption
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

@Serializable
data class StoredLogin(
    val account: Account? = null,
    val cookie: String? = null,
    val eraseOwner: String? = null,
)

interface LoginStorage {
    fun read(): StoredLogin
    fun write(login: StoredLogin)
}

class EncryptedLoginStorage(private val file: File, private val key: () -> SecretKey = ::androidKey) : LoginStorage {

    @Synchronized
    override fun read(): StoredLogin {
        val bytes = try {
            Files.readAllBytes(file.toPath())
        } catch (_: NoSuchFileException) {
            return StoredLogin()
        }
        check(bytes.size > NONCE_BYTES)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOf(NONCE_BYTES)))
        val plain = cipher.doFinal(bytes, NONCE_BYTES, bytes.size - NONCE_BYTES)
        return format.decodeFromString(plain.decodeToString())
    }

    @Synchronized
    override fun write(login: StoredLogin) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        check(cipher.iv.size == NONCE_BYTES)
        val bytes = cipher.iv + cipher.doFinal(format.encodeToString(login).encodeToByteArray())
        val parent = checkNotNull(file.parentFile).toPath()
        val temporary = Files.createTempFile(parent, "login-", ".tmp")
        try {
            FileOutputStream(temporary.toFile()).use {
                it.write(bytes)
                it.fd.sync()
            }
            Files.move(temporary, file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    private companion object {
        const val ALIAS = "teaform-login-v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val NONCE_BYTES = 12

        fun androidKey(): SecretKey {
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            return (store.getKey(ALIAS, null) as? SecretKey) ?: KeyGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore",
            ).apply {
                init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build())
            }.generateKey()
        }
    }
}

/** Keeps the secret of one VK sign-in so only the phone that started it can finish it. */
class VkAttempt(private val file: File) {

    @Synchronized
    fun challenge(): String {
        val verifier = encoded(ByteArray(32).also(SecureRandom()::nextBytes))
        file.writeText(verifier)
        return encoded(MessageDigest.getInstance("SHA-256").digest(verifier.encodeToByteArray()))
    }

    @Synchronized
    fun verifier(): String? = file.takeIf(File::isFile)?.readText()?.also { check(file.delete()) }

    private fun encoded(bytes: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
}

class JwtJar(
    private val origin: HttpUrl,
    encoded: String? = null,
    private val persist: (String?) -> Unit = {},
) : CookieJar {
    private var jwt = encoded?.let { Cookie.parse(origin, it) }

    @Synchronized
    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (!sameOrigin(url)) return
        val next = cookies.lastOrNull { it.name == "jwt" } ?: return
        val active = next.takeIf { it.expiresAt > System.currentTimeMillis() }
        persist(active?.toString())
        jwt = active
    }

    @Synchronized
    override fun loadForRequest(url: HttpUrl): List<Cookie> =
        listOfNotNull(jwt?.takeIf { sameOrigin(url) && it.expiresAt > System.currentTimeMillis() && it.matches(url) })

    private fun sameOrigin(url: HttpUrl) = url.host == origin.host && url.port == origin.port && url.scheme == origin.scheme
}
