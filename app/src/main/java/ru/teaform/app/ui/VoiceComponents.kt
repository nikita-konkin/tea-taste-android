package ru.teaform.app.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.launch
import ru.teaform.app.R
import ru.teaform.app.data.ExtractPart
import ru.teaform.app.data.ExtractResponse
import ru.teaform.app.data.FieldSuggestion
import ru.teaform.app.data.SpeechEngineBridge
import ru.teaform.app.data.VoiceNoteRow
import ru.teaform.app.data.VoiceNoteStatus
import ru.teaform.app.data.VoiceRecorder
import ru.teaform.app.data.buildFieldSuggestions
import java.util.UUID

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun VoiceNotesSection(
    owner: String,
    sessionId: String,
    notes: List<VoiceNoteRow>,
    brewingNumbers: List<Int>,
    dictionaries: Dictionaries,
    locale: String,
    online: Boolean,
    canExtract: Boolean,
    onSaveNote: (VoiceNoteRow) -> Unit,
    onDeleteNote: (VoiceNoteRow) -> Unit,
    onExtract: suspend (List<ExtractPart>) -> ExtractResponse,
    onApplySuggestions: (List<FieldSuggestion>) -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val recorder = remember { VoiceRecorder(context) }
    var isRecording by remember { mutableStateOf(false) }
    var selectedScope by rememberSaveable { mutableIntStateOf(-1) } // -1 whole, 0 dry leaf, >=1 brewing
    var manualTranscript by rememberSaveable { mutableStateOf("") }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var extracting by remember { mutableStateOf(false) }
    var pendingReview by remember { mutableStateOf<Pair<List<FieldSuggestion>, Int?>?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            if (recorder.isRecording) recorder.stop()
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            val brewNum = if (selectedScope < 0) 0 else selectedScope
            if (recorder.start(sessionId, brewNum)) {
                isRecording = true
                statusMessage = null
            }
        } else {
            statusMessage = resources.getString(R.string.voice_permission_needed)
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            FilterChip(
                selected = selectedScope == -1,
                onClick = { selectedScope = -1 },
                label = { Text(stringResource(R.string.voice_scope_whole)) },
            )
            FilterChip(
                selected = selectedScope == 0,
                onClick = { selectedScope = 0 },
                label = { Text(stringResource(R.string.voice_scope_dry)) },
            )
            val maxBrew = (brewingNumbers.maxOrNull() ?: 0) + 1
            (1..maxBrew.coerceAtLeast(1)).take(6).forEach { n ->
                FilterChip(
                    selected = selectedScope == n,
                    onClick = { selectedScope = n },
                    label = { Text(stringResource(R.string.voice_scope_brew, n)) },
                )
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(
                modifier = Modifier.testTag("voiceRecordButton"),
                onClick = {
                    if (isRecording) {
                        isRecording = false
                        val recorded = recorder.stop()
                        if (recorded != null) {
                            val whole = selectedScope == -1
                            val brewNum = if (whole) 0 else selectedScope
                            scope.launch {
                                val transcript = SpeechEngineBridge.transcribeIfAvailable(context, recorded.file)
                                val row = VoiceNoteRow(
                                    id = UUID.randomUUID().toString(),
                                    owner = owner,
                                    sessionId = sessionId,
                                    brewingNumber = brewNum,
                                    whole = whole,
                                    audioPath = recorded.file.absolutePath,
                                    durationSec = recorded.durationSec,
                                    transcript = transcript,
                                    status = if (transcript != null) VoiceNoteStatus.TRANSCRIBED else VoiceNoteStatus.PENDING_UPLOAD,
                                    engine = if (transcript != null) "device" else "server",
                                )
                                onSaveNote(row)
                                if (transcript == null) {
                                    statusMessage = resources.getString(R.string.voice_saved_offline)
                                }
                            }
                        }
                    } else {
                        val hasPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                            PackageManager.PERMISSION_GRANTED
                        if (hasPerm) {
                            val brewNum = if (selectedScope < 0) 0 else selectedScope
                            if (recorder.start(sessionId, brewNum)) {
                                isRecording = true
                                statusMessage = null
                            }
                        } else {
                            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    }
                },
            ) {
                Icon(
                    if (isRecording) Icons.Rounded.Stop else Icons.Rounded.Mic,
                    contentDescription = null,
                    modifier = Modifier.padding(end = 6.dp),
                )
                Text(stringResource(if (isRecording) R.string.voice_stop else R.string.voice_record))
            }
            if (isRecording) {
                Text(stringResource(R.string.voice_recording), color = MaterialTheme.colorScheme.error)
            }
        }

        notes.forEach { note ->
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val scopeTitle = when {
                            note.whole -> stringResource(R.string.voice_scope_whole)
                            note.brewingNumber == 0 -> stringResource(R.string.voice_scope_dry)
                            else -> stringResource(R.string.voice_scope_brew, note.brewingNumber)
                        }
                        Text("$scopeTitle · ${note.durationSec}s · ${note.status}", style = MaterialTheme.typography.labelLarge)
                        IconButton(onClick = { onDeleteNote(note) }) {
                            Icon(Icons.Rounded.Delete, contentDescription = stringResource(R.string.delete))
                        }
                    }
                    OutlinedTextField(
                        value = note.transcript.orEmpty(),
                        onValueChange = { updated ->
                            onSaveNote(note.copy(
                                transcript = updated,
                                status = if (updated.isNotBlank()) VoiceNoteStatus.TRANSCRIBED else note.status,
                            ))
                        },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.voice_transcript)) },
                        placeholder = { Text(stringResource(R.string.voice_transcript_hint)) },
                        minLines = 2,
                    )
                }
            }
        }

        OutlinedTextField(
            value = manualTranscript,
            onValueChange = { manualTranscript = it },
            modifier = Modifier.fillMaxWidth().testTag("voiceTranscriptInput"),
            label = { Text(stringResource(R.string.voice_transcript)) },
            placeholder = { Text(stringResource(R.string.voice_transcript_hint)) },
            minLines = 2,
        )

        val parts = remember(notes, manualTranscript, selectedScope) {
            buildList {
                notes.filter { !it.transcript.isNullOrBlank() }.forEach {
                    add(ExtractPart(it.brewingNumber, it.whole, it.transcript!!.trim()))
                }
                if (manualTranscript.isNotBlank()) {
                    val whole = selectedScope == -1
                    add(ExtractPart(if (whole) 0 else selectedScope, whole, manualTranscript.trim()))
                }
            }
        }

        OutlinedButton(
            enabled = !extracting && canExtract && online && parts.isNotEmpty(),
            modifier = Modifier.fillMaxWidth().testTag("voiceExtractButton"),
            onClick = {
                extracting = true
                statusMessage = null
                scope.launch {
                    runCatching { onExtract(parts) }
                        .onSuccess { response ->
                            val items = buildFieldSuggestions(response.data)
                            if (items.isEmpty()) {
                                statusMessage = resources.getString(R.string.voice_no_suggestions)
                            } else {
                                pendingReview = items to response.left
                            }
                        }
                        .onFailure { statusMessage = it.message ?: resources.getString(R.string.network_error) }
                    extracting = false
                }
            },
        ) {
            Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.padding(end = 6.dp))
            Text(stringResource(if (extracting) R.string.voice_extracting else R.string.voice_extract))
        }

        statusMessage?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    pendingReview?.let { (suggestions, left) ->
        VoiceReviewDialog(
            suggestions = suggestions,
            quotaLeft = left,
            dictionaries = dictionaries,
            locale = locale,
            onAccept = { accepted ->
                onApplySuggestions(accepted)
                manualTranscript = ""
                pendingReview = null
            },
            onDismiss = { pendingReview = null },
        )
    }
}

@Composable
internal fun VoiceReviewDialog(
    suggestions: List<FieldSuggestion>,
    quotaLeft: Int?,
    dictionaries: Dictionaries,
    locale: String,
    onAccept: (List<FieldSuggestion>) -> Unit,
    onDismiss: () -> Unit,
) {
    var remaining by remember(suggestions) { mutableStateOf(suggestions) }
    var accepted by remember(suggestions) { mutableStateOf<List<FieldSuggestion>>(emptyList()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.voice_review_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                quotaLeft?.let {
                    Text(
                        stringResource(R.string.voice_quota_left, it),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                LazyColumn(
                    modifier = Modifier.heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(remaining, key = { it.id }) { item ->
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                when (item) {
                                    is FieldSuggestion.HeaderField -> {
                                        Text(
                                            headerLabel(item.key, dictionaries, locale),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                        Text(dictionaries.option(item.key, item.proposed, locale))
                                    }
                                    is FieldSuggestion.DryAroma -> {
                                        Text(stringResource(R.string.leaf_section), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                        Text(dictionaries.descriptor(item.path, locale))
                                    }
                                    is FieldSuggestion.BrewingEntry -> {
                                        Text(
                                            stringResource(R.string.voice_scope_brew, item.brewing.brewingCount),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                        item.brewing.description?.let { Text(it) }
                                        item.brewing.brewingRating?.let { Text(stringResource(R.string.rating_out_of_ten, it.toString())) }
                                        item.brewing.aromas.map { it.toPath() }.filter { it.isNotEmpty() }.forEach {
                                            Text("${stringResource(R.string.aromas)}: ${dictionaries.descriptor(it, locale)}", style = MaterialTheme.typography.bodySmall)
                                        }
                                        item.brewing.tastes.map { it.toPath() }.filter { it.isNotEmpty() }.forEach {
                                            Text("${stringResource(R.string.tastes)}: ${dictionaries.descriptor(it, locale)}", style = MaterialTheme.typography.bodySmall)
                                        }
                                    }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton(onClick = {
                                        accepted = accepted + item
                                        remaining = remaining.filterNot { it.id == item.id }
                                        if (remaining.isEmpty()) onAccept(accepted)
                                    }) { Text(stringResource(R.string.voice_accept)) }
                                    TextButton(onClick = {
                                        remaining = remaining.filterNot { it.id == item.id }
                                        if (remaining.isEmpty()) {
                                            if (accepted.isNotEmpty()) onAccept(accepted) else onDismiss()
                                        }
                                    }) { Text(stringResource(R.string.voice_reject)) }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onAccept(accepted + remaining) }) {
                Text(stringResource(R.string.voice_accept_all))
            }
        },
        dismissButton = {
            TextButton(onClick = {
                if (accepted.isNotEmpty()) onAccept(accepted) else onDismiss()
            }) { Text(stringResource(R.string.cancel)) }
        },
    )
}
