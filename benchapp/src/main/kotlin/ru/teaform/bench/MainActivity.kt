package ru.teaform.bench

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.io.File

class MainActivity : ComponentActivity() {
    private var models by mutableStateOf<List<String>>(emptyList())
    private var repetitions by mutableStateOf("")
    private var bundleMessage by mutableStateOf("Reading bundle…")
    private var refreshing by mutableStateOf(false)
    private var bundleHash: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repetitions = savedInstanceState?.getString(BenchService.REPS).orEmpty()
        bundleHash = savedInstanceState?.getString("bundleHash")
        enableEdgeToEdge()
        setContent {
            val running = BenchState.running
            SideEffect {
                if (running) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) {
                    Column(
                        Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Text(getString(R.string.app_name), style = MaterialTheme.typography.headlineMedium)
                        Text("Bundle models", style = MaterialTheme.typography.titleMedium)
                        if (models.isEmpty()) Text(bundleMessage)
                        for (model in models) Text(model)
                        OutlinedTextField(
                            value = repetitions,
                            onValueChange = { repetitions = it.filter(Char::isDigit) },
                            enabled = !running,
                            label = { Text("Repetitions") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        val reps = repetitions.toIntOrNull() ?: 0
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { start(reps) }, enabled = !running && !refreshing && models.isNotEmpty() && reps > 0) {
                                Text("Start")
                            }
                            OutlinedButton(onClick = {
                                BenchState.stop.set(true)
                                BenchState.progress = "Stopping…"
                            }, enabled = running && BenchState.progress != "Stopping…") { Text("Stop") }
                            OutlinedButton(onClick = { refresh() }, enabled = !running && !refreshing) { Text("Reload bundle") }
                        }
                        if (BenchState.progress.isNotEmpty()) Text(BenchState.progress)
                        Text("Last run", style = MaterialTheme.typography.titleMedium)
                        Text(BenchState.summary ?: "No results yet")
                    }
                }
            }
        }
        refresh()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(BenchService.REPS, repetitions)
        outState.putString("bundleHash", bundleHash)
        super.onSaveInstanceState(outState)
    }

    private fun refresh() {
        refreshing = true
        BenchState.worker.execute {
            val summary = runCatching { lastRun(File(benchDir(), "results"), recover = true) }
            val bundle = runCatching { BenchBundle.read(File(benchDir(), "bundle")) }
            BenchState.main.post {
                if (isDestroyed) return@post
                if (!BenchState.running) summary.getOrNull()?.let { BenchState.summary = it }
                bundle.onSuccess {
                    models = it.models.map { item -> "${item.id} · ${item.contextSize} context · ${item.threads} threads" }
                    if (bundleHash != it.sha256) repetitions = it.repetitions.toString()
                    bundleHash = it.sha256
                }.onFailure {
                    models = emptyList()
                    bundleMessage = it.message ?: "Could not read bundle"
                }
                refreshing = false
            }
        }
    }

    private fun start(reps: Int) {
        BenchState.stop.set(false)
        BenchState.running = true
        BenchState.progress = "Starting…"
        try {
            startForegroundService(Intent(this, BenchService::class.java).putExtra(BenchService.REPS, reps))
        } catch (failure: Exception) {
            BenchState.running = false
            BenchState.progress = ""
            BenchState.summary = failure.message ?: "Could not start benchmark"
        }
    }
}
