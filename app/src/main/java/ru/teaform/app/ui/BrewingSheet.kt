package ru.teaform.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.EmojiFoodBeverage
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import ru.teaform.app.R

/** Opens the brewing advice for a tea type; shows nothing for a type without advice. */
@Composable
internal fun BrewingButton(slug: String, name: String, locale: String, openSource: (String) -> Unit) {
    val context = LocalContext.current
    val guide = remember { BrewingGuide.load(context) }
    val advice = guide.advice(slug) ?: return
    var open by rememberSaveable(slug) { mutableStateOf(false) }
    FilledTonalButton({ open = true }, Modifier.heightIn(min = 48.dp).testTag("howToBrew")) {
        Icon(Icons.Rounded.EmojiFoodBeverage, null, Modifier.size(20.dp))
        Spacer(Modifier.size(8.dp))
        Text(stringResource(R.string.brewing_open))
    }
    if (open) {
        PickerSheet(stringResource(R.string.brewing_title, name), { open = false }) {
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).testTag("brewing"),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                advice.ways.forEachIndexed { index, way ->
                    if (index == 1) Heading(R.string.brewing_other)
                    Way(way, guide.sources.getValue(way.source), locale)
                }
                Heading(R.string.brewing_tips)
                advice.tips.forEach { Text(it.text.display(locale), style = MaterialTheme.typography.bodyLarge) }
                Heading(R.string.brewing_sources)
                advice.quotes.forEach { (id, quotes) ->
                    val source = guide.sources.getValue(id)
                    Source(source.name.display(locale), quotes, Modifier.testTag("source-$id")) { openSource(source.url) }
                }
            }
            SheetButtons {
                Spacer(Modifier.weight(1f))
                MainButton(MainAction(stringResource(R.string.map_close), "closeBrewing") { open = false })
            }
        }
    }
}

@Composable
private fun Heading(text: Int) {
    Text(stringResource(text), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
}

@Composable
private fun Way(way: BrewingWay, source: BrewingSource, locale: String) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = MaterialTheme.shapes.medium) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(if (way.ware == "cup") R.string.brewing_cup else R.string.brewing_gaiwan),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            way.note?.let { Text(it.display(locale), style = MaterialTheme.typography.bodyMedium) }
            Fact(R.string.brewing_leaf, stringResource(R.string.brewing_leaf_value, span(way.grams), way.ml))
            Fact(R.string.brewing_heat, "${span(way.heat)}\u00A0°C")
            Fact(R.string.brewing_times, times(way))
            Text(
                source.name.display(locale),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun Fact(name: Int, value: String) {
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
        Text(stringResource(name), Modifier.weight(0.4f), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, Modifier.weight(0.6f), style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun Source(name: String, quotes: List<String>, modifier: Modifier, open: () -> Unit) {
    Row(
        modifier.clickable(role = Role.Button, onClick = open).thumb().padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(name, color = MaterialTheme.colorScheme.primary)
            quotes.forEach {
                Text("«$it»", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Icon(Icons.AutoMirrored.Rounded.OpenInNew, null, Modifier.size(20.dp), MaterialTheme.colorScheme.primary)
    }
}

private fun span(range: List<Int>) = range.distinct().joinToString("–")

@Composable
private fun times(way: BrewingWay): String {
    val long = way.times.all { it.first() >= 120 }
    val steps = way.times.joinToString(", ") { time -> span(time.map { if (long) it / 60 else it }) }
    val told = stringResource(if (long) R.string.brewing_minutes else R.string.brewing_seconds, steps)
    return when (way.more) {
        null -> told
        0 -> stringResource(R.string.brewing_longer, told)
        else -> stringResource(R.string.brewing_more, told, way.more)
    }
}
