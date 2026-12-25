package ru.teaform.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import ru.teaform.app.DeviceProfile
import ru.teaform.app.DeviceTier
import ru.teaform.app.R
import ru.teaform.app.data.ExtractionEngine
import ru.teaform.app.data.ModelInstallState
import ru.teaform.app.data.ModelManager
import ru.teaform.app.data.ModelSpec
import ru.teaform.app.data.ModelStatus

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ModelManagerSection(
    manager: ModelManager,
    deviceProfile: DeviceProfile,
) {
    val scope = rememberCoroutineScope()
    val manifest by manager.manifest.collectAsState()
    val statuses by manager.statuses.collectAsState()
    val wifiOnly by manager.wifiOnly.collectAsState()
    val engine by manager.engine.collectAsState()
    var loading by remember { mutableStateOf(false) }
    var fetchError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        if (manifest == null) {
            loading = true
            runCatching { manager.fetchManifest() }
                .onFailure { fetchError = it.message }
            loading = false
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(R.string.ai_engine_title), style = MaterialTheme.typography.titleMedium)
        listOf(
            ExtractionEngine.SERVER to stringResource(R.string.ai_engine_server),
            ExtractionEngine.AUTO_OFFLINE to stringResource(R.string.ai_engine_auto),
            ExtractionEngine.DEVICE_ONLY to stringResource(R.string.ai_engine_device),
        ).forEach { (choice, label) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = choice == engine, onClick = { manager.setEngine(choice) })
                TextButton(onClick = { manager.setEngine(choice) }) { Text(label) }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.models_wifi_only), modifier = Modifier.weight(1f))
            Switch(
                checked = wifiOnly,
                onCheckedChange = { manager.setWifiOnly(it) },
                modifier = Modifier.testTag("modelsWifiOnlySwitch"),
            )
        }

        OutlinedButton(
            enabled = !loading,
            onClick = {
                loading = true
                fetchError = null
                scope.launch {
                    runCatching { manager.fetchManifest() }
                        .onFailure { fetchError = it.message }
                    loading = false
                }
            },
        ) {
            Text(stringResource(R.string.models_refresh))
        }

        ErrorText(fetchError)

        manifest?.models.orEmpty().forEach { spec ->
            val status = statuses[spec.id] ?: ModelStatus()
            val supported = deviceProfile.tier != DeviceTier.SERVER_ONLY && deviceProfile.totalRamGb + 0.5 >= spec.minRamGb
            ModelCard(
                spec = spec,
                status = status,
                supported = supported,
                onDownload = {
                    val job = scope.launch { manager.download(spec) }
                    manager.registerJob(spec.id, job)
                },
                onCancel = { manager.cancel(spec.id) },
                onDelete = { manager.deleteModel(spec) },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModelCard(
    spec: ModelSpec,
    status: ModelStatus,
    supported: Boolean,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth().testTag("modelCard-${spec.id}"),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(spec.name, style = MaterialTheme.typography.titleSmall)
            val meta = buildList {
                if (spec.license.isNotBlank()) add(spec.license)
                if (spec.sizeBytes > 0) add(formatSizeMb(spec.sizeBytes))
                add("${spec.minRamGb} GB+ RAM")
            }
            Text(meta.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            when (status.state) {
                ModelInstallState.DOWNLOADING -> {
                    val fraction = if (status.totalBytes > 0) (status.downloadedBytes.toFloat() / status.totalBytes).coerceIn(0f, 1f) else 0f
                    LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                    Text(
                        "${formatSizeMb(status.downloadedBytes)} / ${formatSizeMb(status.totalBytes)}",
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
                ModelInstallState.VERIFYING -> {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text(stringResource(R.string.models_verifying), style = MaterialTheme.typography.labelSmall)
                }
                ModelInstallState.INSTALLED -> {
                    Text(
                        stringResource(R.string.models_installed, formatSizeMb(status.installedBytes)),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                ModelInstallState.ERROR -> {
                    val msg = if (status.error == "wifi_required") stringResource(R.string.models_wifi_required) else status.error
                    ErrorText(msg)
                }
                ModelInstallState.NOT_INSTALLED -> Unit
            }

            if (!supported) {
                Text(
                    stringResource(R.string.models_device_unsupported),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else if (!spec.available) {
                Text(
                    stringResource(R.string.models_not_hosted_yet),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    when (status.state) {
                        ModelInstallState.DOWNLOADING, ModelInstallState.VERIFYING -> {
                            OutlinedButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) }
                        }
                        ModelInstallState.INSTALLED -> {
                            OutlinedButton(onClick = onDelete) { Text(stringResource(R.string.delete)) }
                        }
                        else -> {
                            Button(onClick = onDownload) { Text(stringResource(R.string.models_download)) }
                        }
                    }
                }
            }
        }
    }
}

private fun formatSizeMb(bytes: Long): String {
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1024.0) String.format(java.util.Locale.US, "%.1f GB", mb / 1024.0)
    else String.format(java.util.Locale.US, "%.0f MB", mb.coerceAtLeast(1.0))
}
