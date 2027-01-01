package ru.teaform.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ru.teaform.app.R

internal val THUMB_HEIGHT = 56.dp

/** The main step of a page, shown where the right thumb rests. */
internal data class MainAction(
    val label: String,
    val tag: String,
    val enabled: Boolean = true,
    val error: String? = null,
    val run: () -> Unit,
)

internal fun Modifier.thumb() = fillMaxWidth().heightIn(min = THUMB_HEIGHT)

@Composable
internal fun MainButton(action: MainAction) {
    Button(
        onClick = action.run,
        enabled = action.enabled,
        modifier = Modifier.heightIn(min = THUMB_HEIGHT).widthIn(min = 160.dp).testTag(action.tag),
    ) { Text(action.label, style = MaterialTheme.typography.titleMedium) }
}

@Composable
internal fun SideButton(label: String, enabled: Boolean = true, run: () -> Unit) {
    TextButton(onClick = run, enabled = enabled, modifier = Modifier.heightIn(min = THUMB_HEIGHT)) {
        Text(label, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
internal fun ActionBar(action: MainAction, side: @Composable () -> Unit = {}) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(
            Modifier.fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                .padding(horizontal = 20.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ErrorText(action.error)
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { side() }
                MainButton(action)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PickerSheet(title: String, close: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val focus = LocalFocusManager.current
    LaunchedEffect(Unit) { focus.clearFocus() }
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().imePadding().padding(horizontal = 20.dp).padding(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            content()
        }
    }
}

@Composable
internal fun SheetButtons(content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

@Composable
internal fun OptionRow(text: String, modifier: Modifier = Modifier, choose: () -> Unit) {
    Box(
        modifier.clickable(role = Role.Button, onClick = choose).thumb().padding(horizontal = 12.dp),
        contentAlignment = Alignment.CenterStart,
    ) { Text(text, style = MaterialTheme.typography.bodyLarge) }
}

/** Keeps a search field at the bottom edge, above the keyboard. */
@Composable
internal fun SearchBar(
    query: String,
    change: (String) -> Unit,
    tag: String,
    above: @Composable () -> Unit = {},
    beside: @Composable () -> Unit = {},
) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            above()
            Row(
                Modifier.padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    query, change, Modifier.weight(1f).testTag(tag), singleLine = true,
                    placeholder = { Text(stringResource(R.string.search_tastings), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    leadingIcon = { Icon(Icons.Rounded.Search, null) },
                    trailingIcon = {
                        if (query.isNotEmpty()) IconButton({ change("") }) { Icon(Icons.Rounded.Close, stringResource(R.string.clear)) }
                    },
                )
                beside()
            }
        }
    }
}

/** Shows one setting on one line and opens its options as a list. */
@Composable
internal fun Choice(title: String, options: List<Pair<String, String>>, selected: String, tag: String, choose: (String) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    Row(
        Modifier.clickable(role = Role.Button) { open = true }.thumb().testTag(tag),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(options.first { it.first == selected }.second, color = MaterialTheme.colorScheme.primary)
        }
        Icon(Icons.Rounded.ArrowDropDown, null, tint = MaterialTheme.colorScheme.primary)
    }
    if (open) {
        PickerSheet(title, { open = false }) {
            Column(Modifier.selectableGroup().verticalScroll(rememberScrollState())) {
                options.forEach { (option, label) ->
                    Row(
                        Modifier.selectable(option == selected, role = Role.RadioButton) {
                            open = false
                            choose(option)
                        }.thumb().testTag("$tag-$option"),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(option == selected, onClick = null)
                        Text(label, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        }
    }
}
