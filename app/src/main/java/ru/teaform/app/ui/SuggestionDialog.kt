package ru.teaform.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import ru.teaform.app.R

@Composable
internal fun SuggestionFormContent(
    onSubmit: suspend (String) -> Boolean,
    onDismiss: () -> Unit,
    showButtons: Boolean = true,
) {
    val scope = rememberCoroutineScope()
    var text by rememberSaveable { mutableStateOf("") }
    var busy by rememberSaveable { mutableStateOf(false) }
    var resultMessage by rememberSaveable { mutableStateOf<Int?>(null) }
    val valid = text.trim().length in 5..1000

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(
            value = text,
            onValueChange = {
                text = it
                resultMessage = null
            },
            modifier = Modifier.fillMaxWidth().testTag("suggestionInput"),
            label = { Text(stringResource(R.string.suggestion_hint)) },
            minLines = 3,
            enabled = !busy,
        )
        resultMessage?.let { res ->
            Text(stringResource(res), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        }
        if (showButtons) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    enabled = valid && !busy,
                    modifier = Modifier.testTag("suggestionSubmit"),
                    onClick = {
                        busy = true
                        scope.launch {
                            val sentNow = onSubmit(text.trim())
                            resultMessage = if (sentNow) R.string.suggestion_sent else R.string.suggestion_queued
                            text = ""
                            busy = false
                        }
                    },
                ) { Text(stringResource(R.string.send)) }
                TextButton(enabled = !busy, onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
            }
        }
    }
}

@Composable
internal fun SuggestionDialog(
    onSubmit: suspend (String) -> Boolean,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.suggest_descriptor)) },
        text = { SuggestionFormContent(onSubmit = onSubmit, onDismiss = onDismiss, showButtons = true) },
        confirmButton = {},
    )
}
