package ru.teaform.app

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.LocaleList
import androidx.core.content.edit
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkInfo
import androidx.work.WorkerParameters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import ru.teaform.app.data.AccountRepository
import ru.teaform.app.data.EncryptedLoginStorage
import ru.teaform.app.data.ModelManager
import ru.teaform.app.data.ServerLink
import ru.teaform.app.data.SessionStore
import ru.teaform.app.data.SyncResult
import ru.teaform.app.data.TeaDatabase
import ru.teaform.app.data.VkAttempt
import ru.teaform.app.ui.Dictionaries
import ru.teaform.app.ui.TeaMap
import ru.teaform.app.ui.theme.AppAppearance
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Initializes the local account and schedules background sync. */
class TeaApplication : Application() {
    val graph by lazy { AppGraph(this) }
    private val startup = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        startup.launch {
            graph.accounts.recoverDeletion()
            graph.sync.schedule()
            graph.sync.now()
        }
    }
}

/** Owns the database, account, dictionaries, and background work for the app. */
class AppGraph(context: Context) {
    val language = AppLanguage(context)
    val appearance = AppAppearance(context)
    val deviceProfile = DeviceCapabilities.detect(context)
    private val db = TeaDatabase.open(context)
    val store = SessionStore(db)
    private val address = BuildConfig.API_URL.toHttpUrl()
    val server = ServerLink(address.host)
    private val http = OkHttpClient.Builder()
        .eventListenerFactory(server)
        .callTimeout(25, TimeUnit.SECONDS)
        .followRedirects(false)
        .retryOnConnectionFailure(false)
        .build()
    val accounts = AccountRepository(
        address, http, language::apiLanguage,
        EncryptedLoginStorage(File(context.noBackupFilesDir, "login.aes")), store,
        VkAttempt(File(context.noBackupFilesDir, "vk-attempt")),
    )
    val models = ModelManager(context, address, http)
    val dictionaries = Dictionaries.load(context)
    val teaMap by lazy { TeaMap.load(context) }
    val sync = SyncSchedule(context)
    val online = connectivity(context)
}

/** Resolves the app language and applies its resource configuration. */
class AppLanguage(context: Context) {
    private val preferences = context.getSharedPreferences("language", Context.MODE_PRIVATE)
    fun selected(): String = preferences.getString("locale", "").orEmpty()

    fun choose(tag: String) {
        preferences.edit { putString("locale", tag) }
    }

    fun apiLanguage(): String {
        val explicit = selected()
        if (explicit.isNotEmpty()) return explicit
        val locales = Resources.getSystem().configuration.locales
        return (0 until locales.size()).map { locales[it].language }.firstOrNull { it in setOf("ru", "en", "zh") } ?: "ru"
    }

    fun override(base: Context): Context {
        val tag = when (apiLanguage()) {
            "zh" -> "zh-Hans"
            "en" -> "en"
            else -> "ru"
        }
        val config = Configuration(base.resources.configuration)
        config.setLocales(LocaleList(Locale.forLanguageTag(tag)))
        return base.createConfigurationContext(config)
    }
}

/** Queues sync work with the same connectivity requirements for every trigger. */
class SyncSchedule(context: Context) {
    private val work = WorkManager.getInstance(context)
    private val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    fun now() {
        enqueue()
    }

    suspend fun refresh() {
        val request = enqueue()
        withTimeoutOrNull(35_000) {
            work.getWorkInfoByIdFlow(request.id).filterNotNull().first {
                it.state.isFinished || (it.state == WorkInfo.State.ENQUEUED && it.runAttemptCount > 0)
            }
        }
    }

    private fun enqueue(): androidx.work.OneTimeWorkRequest {
        val request = OneTimeWorkRequestBuilder<SyncWorker>().setConstraints(network)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build()
        work.enqueueUniqueWork("teaform-sync", ExistingWorkPolicy.APPEND_OR_REPLACE, request)
        return request
    }

    fun schedule() {
        val request = PeriodicWorkRequestBuilder<SyncWorker>(30, TimeUnit.MINUTES).setConstraints(network)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build()
        work.enqueueUniquePeriodicWork("teaform-periodic-sync", ExistingPeriodicWorkPolicy.KEEP, request)
    }
}

/** Pushes and pulls tastings for the active account. */
class SyncWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val graph = (applicationContext as TeaApplication).graph
        return if (graph.accounts.sync() == SyncResult.RETRY) Result.retry() else Result.success()
    }
}
