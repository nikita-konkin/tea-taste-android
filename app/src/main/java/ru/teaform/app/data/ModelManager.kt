package ru.teaform.app.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.core.content.edit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

@Serializable
data class ModelManifest(
    val version: Int = 1,
    val runtime: Map<String, String> = emptyMap(),
    val models: List<ModelSpec> = emptyList(),
)

@Serializable
data class ModelSpec(
    val id: String,
    val kind: String, // "speech" or "llm"
    val name: String,
    val license: String = "",
    val minRamGb: Int = 6,
    val sizeBytes: Long = 0L,
    val available: Boolean = false,
    val files: List<ModelFileSpec> = emptyList(),
)

@Serializable
data class ModelFileSpec(
    val name: String,
    val url: String,
    val sha256: String,
    val sizeBytes: Long = 0L,
)

enum class ModelInstallState {
    NOT_INSTALLED,
    DOWNLOADING,
    VERIFYING,
    INSTALLED,
    ERROR,
}

data class ModelStatus(
    val state: ModelInstallState = ModelInstallState.NOT_INSTALLED,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val installedBytes: Long = 0L,
    val error: String? = null,
)

enum class ExtractionEngine(val key: String) {
    SERVER("server"),
    AUTO_OFFLINE("auto"),
    DEVICE_ONLY("device"),
    ;

    companion object {
        fun parse(raw: String?): ExtractionEngine = entries.firstOrNull { it.key == raw } ?: SERVER
    }
}

class ModelManager(
    private val context: Context,
    private val baseUrl: HttpUrl,
    private val client: OkHttpClient,
    private val rootDir: File = File(context.noBackupFilesDir, "models"),
) {
    private val prefs = context.getSharedPreferences("ai_models", Context.MODE_PRIVATE)
    private val activeJobs = ConcurrentHashMap<String, Job>()

    private val _wifiOnly = MutableStateFlow(prefs.getBoolean("wifi_only", true))
    val wifiOnly = _wifiOnly.asStateFlow()

    private val _engine = MutableStateFlow(ExtractionEngine.parse(prefs.getString("engine", null)))
    val engine = _engine.asStateFlow()

    private val _manifest = MutableStateFlow<ModelManifest?>(null)
    val manifest = _manifest.asStateFlow()

    private val _statuses = MutableStateFlow<Map<String, ModelStatus>>(emptyMap())
    val statuses = _statuses.asStateFlow()

    fun setWifiOnly(enabled: Boolean) {
        prefs.edit { putBoolean("wifi_only", enabled) }
        _wifiOnly.value = enabled
    }

    fun setEngine(next: ExtractionEngine) {
        prefs.edit { putString("engine", next.key) }
        _engine.value = next
    }

    fun modelDir(kind: String): File = File(rootDir, kind)

    fun installedSizeBytes(kind: String): Long {
        val dir = modelDir(kind)
        if (!dir.isDirectory) return 0L
        return dir.walkTopDown().filter { it.isFile && !it.name.endsWith(".part") }.sumOf { it.length() }
    }

    fun isInstalled(spec: ModelSpec): Boolean {
        val dir = modelDir(spec.kind)
        if (!dir.isDirectory) return false
        val marker = File(dir, ".installed-id")
        if (marker.isFile && marker.readText().trim() == spec.id) return true
        return if (spec.kind == "speech") File(dir, "asr.json").isFile && File(dir, "vad.json").isFile
        else dir.listFiles()?.any { it.isFile && it.name.endsWith(".gguf") } == true
    }

    fun refreshLocalStatuses() {
        val list = _manifest.value?.models.orEmpty()
        val updated = _statuses.value.toMutableMap()
        list.forEach { spec ->
            val current = updated[spec.id]
            if (current?.state == ModelInstallState.DOWNLOADING || current?.state == ModelInstallState.VERIFYING) return@forEach
            updated[spec.id] = if (isInstalled(spec)) {
                ModelStatus(state = ModelInstallState.INSTALLED, installedBytes = installedSizeBytes(spec.kind))
            } else {
                ModelStatus(state = ModelInstallState.NOT_INSTALLED)
            }
        }
        _statuses.value = updated
    }

    suspend fun fetchManifest(): ModelManifest = withContext(Dispatchers.IO) {
        val url = baseUrl.newBuilder().addPathSegment("models").addPathSegment("manifest").build()
        val request = Request.Builder().url(url).get().build()
        val body = client.newCall(request).execute().use { res ->
            if (!res.isSuccessful) throw IOException("HTTP ${res.code}")
            res.body.string()
        }
        val parsed = format.decodeFromString<ModelManifest>(body)
        _manifest.value = parsed
        refreshLocalStatuses()
        parsed
    }

    fun isOnUnmeteredWifi(): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return true
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    suspend fun download(spec: ModelSpec, skipWifiCheck: Boolean = false) = withContext(Dispatchers.IO) {
        if (!spec.available || spec.files.isEmpty()) {
            setStatus(spec.id, ModelStatus(state = ModelInstallState.ERROR, error = "Model files are not hosted yet"))
            return@withContext
        }
        if (!skipWifiCheck && _wifiOnly.value && !isOnUnmeteredWifi()) {
            setStatus(spec.id, ModelStatus(state = ModelInstallState.ERROR, error = "wifi_required"))
            return@withContext
        }

        val targetDir = modelDir(spec.kind).apply { mkdirs() }
        val total = spec.files.sumOf { it.sizeBytes }.coerceAtLeast(spec.sizeBytes)
        var completedPrior = 0L

        setStatus(spec.id, ModelStatus(state = ModelInstallState.DOWNLOADING, downloadedBytes = 0L, totalBytes = total))
        try {
            val staged = mutableListOf<Pair<File, File>>()
            for (fileSpec in spec.files) {
                require(!fileSpec.name.contains("..") && !fileSpec.name.contains('/') && !fileSpec.name.contains('\\')) {
                    "Invalid model filename"
                }
                val part = File(targetDir, "${fileSpec.name}.part")
                val dest = File(targetDir, fileSpec.name)
                val existingBytes = if (part.isFile) part.length() else 0L
                val url = resolveUrl(fileSpec.url)

                val reqBuilder = Request.Builder().url(url).get()
                if (existingBytes > 0L) reqBuilder.header("Range", "bytes=$existingBytes-")

                client.newCall(reqBuilder.build()).execute().use { res ->
                    if (!res.isSuccessful && res.code != 206) {
                        throw IOException("HTTP ${res.code}")
                    }
                    val append = res.code == 206 && existingBytes > 0L
                    var written = if (append) existingBytes else 0L
                    val bodyStream = res.body.byteStream()
                    FileOutputStream(part, append).use { out ->
                        val buf = ByteArray(64 * 1024)
                        while (isActive) {
                            val n = bodyStream.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            written += n
                            setStatus(
                                spec.id,
                                ModelStatus(
                                    state = ModelInstallState.DOWNLOADING,
                                    downloadedBytes = completedPrior + written,
                                    totalBytes = total.coerceAtLeast(completedPrior + written),
                                ),
                            )
                        }
                        out.fd.sync()
                    }
                    if (!isActive) throw CancellationException()
                }

                setStatus(spec.id, ModelStatus(state = ModelInstallState.VERIFYING, downloadedBytes = completedPrior + part.length(), totalBytes = total))
                val actualHash = sha256Hex(part)
                if (!actualHash.equals(fileSpec.sha256, ignoreCase = true)) {
                    part.delete()
                    throw IOException("SHA-256 mismatch for ${fileSpec.name}")
                }
                completedPrior += part.length()
                staged += part to dest
            }

            // Atomic switch-over after every file passes SHA-256 verification.
            staged.forEach { (part, dest) ->
                Files.move(part.toPath(), dest.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            }
            File(targetDir, ".installed-id").writeText(spec.id)
            setStatus(spec.id, ModelStatus(state = ModelInstallState.INSTALLED, installedBytes = installedSizeBytes(spec.kind)))
        } catch (cancel: CancellationException) {
            setStatus(spec.id, ModelStatus(state = ModelInstallState.NOT_INSTALLED))
            throw cancel
        } catch (err: Exception) {
            setStatus(spec.id, ModelStatus(state = ModelInstallState.ERROR, error = err.message ?: "Download failed"))
        } finally {
            activeJobs.remove(spec.id)
        }
    }

    fun registerJob(modelId: String, job: Job) {
        activeJobs[modelId]?.cancel()
        activeJobs[modelId] = job
    }

    fun cancel(modelId: String) {
        activeJobs.remove(modelId)?.cancel()
        setStatus(modelId, ModelStatus(state = ModelInstallState.NOT_INSTALLED))
    }

    fun deleteModel(spec: ModelSpec) {
        activeJobs.remove(spec.id)?.cancel()
        modelDir(spec.kind).deleteRecursively()
        setStatus(spec.id, ModelStatus(state = ModelInstallState.NOT_INSTALLED))
    }

    private fun resolveUrl(path: String): String {
        if (path.startsWith("http://") || path.startsWith("https://")) return path
        val root = baseUrl.newBuilder().encodedPath("/").build().toString().trimEnd('/')
        return if (path.startsWith("/")) "$root$path" else "$root/$path"
    }

    private fun setStatus(id: String, status: ModelStatus) {
        _statuses.value = _statuses.value + (id to status)
    }

    internal companion object {
        fun sha256Hex(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    digest.update(buf, 0, n)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
