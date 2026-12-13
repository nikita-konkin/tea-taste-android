package ru.teaform.bench

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import ru.teaform.llm.Llama
import ru.teaform.llm.sha256
import ru.teaform.speech.Speech
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

internal object BenchState {
    val worker = Executors.newSingleThreadExecutor { task -> Thread(task, "bench-run") }
    val main = Handler(Looper.getMainLooper())
    val stop = AtomicBoolean()
    var running by mutableStateOf(false)
    var progress by mutableStateOf("")
    var summary by mutableStateOf<String?>(null)
}

class BenchService : Service() {
    private var executing = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            BenchState.stop.set(true)
            BenchState.progress = "Stopping…"
            if (!executing) stopSelf(startId)
            return START_NOT_STICKY
        }
        if (executing) return START_NOT_STICKY

        val reps = intent?.getIntExtra(REPS, 0) ?: 0
        if (reps <= 0) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val notification = notification()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION, notification)
        }
        executing = true
        BenchState.running = true
        BenchState.worker.execute {
            val summary = try {
                runWithWakeLock(reps)
            } catch (failure: Exception) {
                failure.message ?: failure.javaClass.simpleName
            }
            BenchState.main.post {
                BenchState.summary = summary
                BenchState.progress = ""
                executing = false
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                BenchState.running = false
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        if (executing) BenchState.stop.set(true)
        super.onDestroy()
    }

    private fun notification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.app_name),
            NotificationManager.IMPORTANCE_LOW))
        val launch = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 0, Intent(this, BenchService::class.java).setAction(STOP),
            PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(getString(R.string.app_name))
            .setContentText("Running offline inference")
            .setContentIntent(launch)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .build()
    }

    // Released in finally when the user stops or the run ends. A fixed timeout would interrupt
    // the long runs that this service is intended to measure.
    @Suppress("WakelockTimeout")
    private fun runWithWakeLock(reps: Int): String {
        val lock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TeaForm:Benchmark")
        lock.acquire()
        try {
            return benchmark(reps)
        } finally {
            lock.release()
        }
    }

    private fun benchmark(reps: Int): String {
        val root = benchDir()
        val results = File(root, "results")
        check(results.isDirectory || results.mkdirs()) { "Could not create results folder" }
        lastRun(results, recover = true)
        val bundle = BenchBundle.read(File(root, "bundle"))
        val startedAt = System.currentTimeMillis()
        val started = System.nanoTime()
        val runId = "$startedAt-${UUID.randomUUID()}"
        val resultFile = File(results, "$runId.jsonl")
        val identity = RunIdentity(runId, Build.MODEL, Build.VERSION.RELEASE)
        val device = Device(this)
        val stop = BenchState.stop
        val stepsPerRep = bundle.tastings.sumOf { tasting ->
            1L + tasting.notes.sumOf { note -> if (note.kind == "about") 1L else 2L }
        }
        val total = stepsPerRep * reps * bundle.models.size
        var completed = 0L
        var errors = 0L
        var message: String? = null
        Results(resultFile, identity).use { resultsWriter ->
            resultsWriter.event("run-start", "deviceModel" to Build.MODEL, "ramKb" to device.ramKb,
                "soc" to device.soc, "androidSdk" to Build.VERSION.SDK_INT, "bundleSha256" to bundle.sha256,
                "repetitions" to reps, "timestamp" to startedAt, "pid" to Process.myPid())
            try {
                Llama().use { llama ->
                    val speechFactory = {
                        object : SpeechEngine {
                            private var engine: Speech? = null
                            override fun load() { engine = Speech.load(bundle.speech) }
                            override fun recognize(wav: File) = checkNotNull(engine).recognize(wav, stop::get)
                            override fun close() { engine?.close() }
                        }
                    }
                    val textEngine = object : TextEngine {
                        override fun load(model: Model) = llama.load(model.file, model.contextSize, model.threads)
                        override fun extract(model: Model, system: String, user: String, grammar: String, limit: Int) =
                            llama.extract(model.sha256, model.contextSize, model.threads, system, user, grammar,
                                limit, File(filesDir, "prefix"), stop)
                        override fun unload() = llama.unload()
                    }
                    val simulation = Simulation(speechFactory, textEngine, stop)
                    for (model in bundle.models) {
                        if (stop.get()) break
                        progress("Checking SHA-256 for ${model.id}")
                        val hash = sha256(model.file) { check(!stop.get()) { "Stopped" } }
                        require(hash == model.sha256) { "SHA-256 mismatch for ${model.id}" }
                        for (rep in 1..reps) {
                            for (tasting in bundle.tastings) {
                                if (stop.get()) break
                                progress("$completed / $total · ${model.id} · repeat $rep · ${tasting.id}")
                                simulation.run(bundle, model, tasting) { measurement ->
                                    resultsWriter.step(model.id, rep, tasting.id, measurement, device.sample())
                                    completed++
                                    if (measurement.error != null) errors++
                                    progress("$completed / $total · ${model.id} · repeat $rep · ${tasting.id} · ${measurement.step.wire}")
                                }
                            }
                            if (stop.get()) break
                        }
                    }
                }
            } catch (failure: Exception) {
                message = failure.message ?: failure.javaClass.simpleName
            } catch (failure: LinkageError) {
                message = failure.message ?: failure.javaClass.simpleName
            }
            val status = when {
                stop.get() -> "Stopped"
                message != null -> "Failed"
                errors > 0 -> "Completed with errors"
                else -> "Completed"
            }
            resultsWriter.event("run-end", "status" to status, "steps" to completed, "errors" to errors,
                "totalMs" to msSince(started), "message" to message, "timestamp" to System.currentTimeMillis())
        }
        return requireNotNull(lastRun(results, recover = false))
    }

    private fun progress(text: String) {
        BenchState.main.post { if (!BenchState.stop.get()) BenchState.progress = text }
    }

    companion object {
        const val REPS = "repetitions"
        private const val STOP = "ru.teaform.bench.STOP"
        private const val CHANNEL = "benchmark"
        private const val NOTIFICATION = 1
    }
}
