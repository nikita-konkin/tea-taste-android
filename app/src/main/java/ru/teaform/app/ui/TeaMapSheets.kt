package ru.teaform.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import ru.teaform.app.R
import kotlin.math.abs

/** Tells about one tea; a swipe or the arrows lead to its neighbours. */
@Composable
internal fun TeaCard(map: TeaMap, tea: MapTea, locale: String, openSource: (String) -> Unit, walk: (Int) -> Unit, close: () -> Unit) {
    val walked by rememberUpdatedState(walk)
    val story = tea.told(locale)
    Box(Modifier.testTag("teaCard").semantics { paneTitle = story.name }.pointerInput(Unit) {
        var far = 0f
        detectHorizontalDragGestures(
            onDragStart = { far = 0f },
            onDragEnd = { if (abs(far) > THUMB_HEIGHT.toPx()) walked(if (far < 0) 1 else -1) },
        ) { _, step -> far += step }
    }) {
        key(tea.id) {
            Column(
                Modifier.testTag("teaStory").verticalScroll(rememberScrollState())
                    .padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = THUMB_HEIGHT + 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Section(story.name)
                if (locale != "zh") Text(tea.zh.name, style = MaterialTheme.typography.titleMedium)
                Text("${map.type(tea).display(locale)} · ${story.created}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(story.place, style = MaterialTheme.typography.titleSmall)
                BrewingButton(tea.type, map.type(tea).display(locale), locale, openSource)
                Text(story.story, style = MaterialTheme.typography.bodyLarge)
                Row(
                    Modifier.clickable(role = Role.Button) { openSource(tea.source) }.thumb().testTag("teaSource"),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(map.label("map.${tea.certainty}", locale), Modifier.weight(1f, fill = false), color = MaterialTheme.colorScheme.primary)
                    Icon(
                        Icons.AutoMirrored.Rounded.OpenInNew,
                        stringResource(R.string.map_source),
                        Modifier.size(20.dp),
                        MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
        Row(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
            Arrangement.SpaceBetween,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalIconButton({ walk(-1) }, Modifier.size(THUMB_HEIGHT).testTag("previousTea")) {
                    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, stringResource(R.string.map_previous))
                }
                FilledTonalIconButton({ walk(1) }, Modifier.size(THUMB_HEIGHT).testTag("nextTea")) {
                    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, stringResource(R.string.map_next))
                }
            }
            MainButton(MainAction(stringResource(R.string.map_close), "closeTea", run = close))
        }
    }
}

@Composable
internal fun TeaList(teas: List<MapTea>, locale: String, modifier: Modifier = Modifier, find: (MapTea) -> Unit) {
    LazyColumn(modifier.fillMaxWidth().testTag("teaList")) {
        items(teas, key = MapTea::id) { tea ->
            val story = tea.told(locale)
            Column(
                Modifier.clickable(role = Role.Button) { find(tea) }.thumb()
                    .padding(horizontal = 12.dp, vertical = 8.dp).testTag("tea-${tea.id}"),
            ) {
                Text(story.name, style = MaterialTheme.typography.bodyLarge)
                Text(
                    "${story.created} · ${story.place}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            HorizontalDivider()
        }
    }
}

/** Finds a tea by its name, place, type, or country in any of the three languages. */
@Composable
internal fun TeaSearch(map: TeaMap, locale: String, close: () -> Unit, find: (MapTea) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val found = remember(map, query) { map.found(query) }
    PickerSheet(map.label("map.list", locale), close) {
        if (found.isEmpty()) Text(stringResource(R.string.no_options))
        TeaList(found, locale, Modifier.weight(1f, fill = false), find)
        OutlinedTextField(
            query, { query = it }, Modifier.fillMaxWidth().testTag("searchTeas"), singleLine = true,
            label = { Text(stringResource(R.string.map_find_tea)) },
        )
        SheetButtons {
            SideButton(stringResource(R.string.clear), enabled = query.isNotEmpty()) { query = "" }
            SideButton(stringResource(R.string.cancel), run = close)
        }
    }
}

/** Asks which tea was meant when a press falls between several pins. */
@Composable
internal fun NearbyTeas(map: TeaMap, pins: List<MapPin>, locale: String, close: () -> Unit, open: (MapPin) -> Unit) {
    PickerSheet(stringResource(R.string.map_which_tea), close) {
        Column(Modifier.testTag("nearby").verticalScroll(rememberScrollState())) {
            pins.forEach { pin ->
                Row(
                    Modifier.clickable(role = Role.Button) { open(pin) }.thumb().testTag("near-${pin.id}"),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PinDisc(map, pin, 15.dp, Modifier.size(30.dp).clearAndSetSemantics {})
                    Text(pinName(map, pin, locale), style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
    }
}

@Composable
internal fun TypeFilter(map: TeaMap, locale: String, hidden: List<String>, toggle: (String) -> Unit) {
    Column(Modifier.verticalScroll(rememberScrollState())) {
        map.types.forEach { type ->
            val shown = type.slug !in hidden
            Row(
                Modifier.toggleable(shown, role = Role.Checkbox) { toggle(type.slug) }.thumb().testTag("type-${type.slug}"),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Disc(type.glyph, typeColors(type.slug), disputed = false, chosen = false, letter = 15.dp, Modifier.size(30.dp).clearAndSetSemantics {})
                Text(type.display(locale), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                Checkbox(shown, onCheckedChange = null)
            }
        }
        listOf("map.lead", "map.legend", "map.credits").forEach {
            Text(
                map.label(it, locale),
                Modifier.padding(vertical = 6.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
