package ru.teaform.app.ui

import android.text.format.DateFormat
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import ru.teaform.app.R
import ru.teaform.app.data.PhotoSyncStatus
import ru.teaform.app.data.PublicTastingRow
import ru.teaform.app.data.SessionContent
import ru.teaform.app.data.SessionPhotoRow
import ru.teaform.app.data.parsePublicSummaryContent
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ExploreScreen(
    items: List<PublicTastingRow>,
    dictionaries: Dictionaries,
    locale: String,
    online: Boolean,
    refreshing: Boolean,
    resolveUrl: (String) -> String,
    onRefresh: (teaType: String?) -> Unit,
    onOpen: (PublicTastingRow) -> Unit,
    modifier: Modifier = Modifier,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var selectedType by rememberSaveable { mutableStateOf<String?>(null) }
    val teaTypes = remember(dictionaries, locale) { dictionaries.choices("type", locale) }
    val visible = remember(items, query, selectedType) {
        val term = query.trim()
        items.filter { row ->
            (selectedType == null || row.teaType == selectedType) &&
                (term.isEmpty() || row.title.contains(term, ignoreCase = true) ||
                    row.teaType.orEmpty().contains(term, ignoreCase = true) ||
                    row.author.orEmpty().contains(term, ignoreCase = true))
        }
    }

    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = { onRefresh(selectedType) },
        modifier = modifier.fillMaxSize(),
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().testTag("exploreList"),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (!online) {
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            shape = MaterialTheme.shapes.medium,
                        ) {
                            Text(
                                stringResource(R.string.explore_offline_cache),
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                            )
                        }
                    }
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier.fillMaxWidth().testTag("searchExplore"),
                        label = { Text(stringResource(R.string.search_tastings)) },
                        singleLine = true,
                        trailingIcon = {
                            if (query.isNotEmpty()) {
                                TextButton(onClick = { query = "" }) { Text(stringResource(R.string.clear)) }
                            }
                        },
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        item {
                            FilterChip(
                                selected = selectedType == null,
                                onClick = {
                                    selectedType = null
                                    onRefresh(null)
                                },
                                label = { Text(stringResource(R.string.explore_all_types)) },
                            )
                        }
                        items(teaTypes) { (raw, label) ->
                            FilterChip(
                                selected = selectedType == raw,
                                onClick = {
                                    val next = if (selectedType == raw) null else raw
                                    selectedType = next
                                    onRefresh(next)
                                },
                                label = { Text(label) },
                            )
                        }
                    }
                }
            }

            if (visible.isEmpty()) {
                item {
                    Text(
                        stringResource(if (items.isEmpty()) R.string.explore_empty else R.string.no_tastings_found),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 24.dp),
                    )
                }
            }

            items(visible, key = { it.sessionId }) { row ->
                PublicTastingCard(row, dictionaries, locale, resolveUrl) { onOpen(row) }
            }
        }
    }
}

@Composable
private fun PublicTastingCard(
    row: PublicTastingRow,
    dictionaries: Dictionaries,
    locale: String,
    resolveUrl: (String) -> String,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    val summary = remember(row.payload) { parsePublicSummaryContent(row.payload) }
    ElevatedCard(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            row.thumbUrl?.let { url ->
                AsyncImage(
                    model = resolveUrl(url),
                    contentDescription = row.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(72.dp).clip(MaterialTheme.shapes.small),
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(row.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val meta = buildList {
                    row.teaType?.takeIf(String::isNotBlank)?.let { add(dictionaries.option("type", it, locale)) }
                    row.averageRating?.let { add(stringResource(R.string.rating_out_of_ten, formatCompactNumber(it))) }
                }
                if (meta.isNotEmpty()) {
                    Text(
                        meta.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                summary?.let { content ->
                    val prep = sessionPrepSummary(content, dictionaries, locale)
                    if (prep.isNotEmpty()) {
                        Text(
                            prep,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    val note = content.header["description"].fieldText().ifBlank {
                        content.header["dryAromaDescription"].fieldText()
                    }
                    if (note.isNotBlank()) {
                        Text(
                            note,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                val sub = buildList {
                    row.author?.let { add(stringResource(R.string.explore_author, it)) }
                    row.createdAt?.let { add(DateFormat.getDateFormat(context).format(Date(it))) }
                }
                if (sub.isNotEmpty()) {
                    Text(
                        sub.joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
internal fun PublicTastingDetailScreen(
    summary: PublicTastingRow,
    detail: SessionContent?,
    loading: Boolean,
    dictionaries: Dictionaries,
    locale: String,
    resolveUrl: (String) -> String,
    onShare: () -> Unit,
    onBack: () -> Unit,
) {
    val shown = detail ?: remember(summary.payload) { parsePublicSummaryContent(summary.payload) }
    Page(
        title = stringResource(R.string.explore),
        back = onBack,
        actions = {
            IconButton(onClick = onShare) {
                Icon(Icons.Rounded.Share, contentDescription = stringResource(R.string.share_tasting))
            }
        },
    ) { modifier ->
        ScrollPage(modifier) {
            Section(summary.title)
            summary.author?.let {
                Text(
                    stringResource(R.string.explore_author, it),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (loading) {
                CircularProgressIndicator(Modifier.padding(vertical = 8.dp))
            }
            if (shown != null) {
                val photoRows = shown.photos.orEmpty().map {
                    SessionPhotoRow(
                        owner = "public",
                        sessionId = summary.sessionId,
                        kind = it.kind,
                        remoteUrl = it.url,
                        thumbUrl = it.thumb,
                        status = PhotoSyncStatus.SYNCED,
                    )
                }
                if (photoRows.isNotEmpty()) {
                    PhotoSlotStrip(photos = photoRows, resolveUrl = resolveUrl, editable = false)
                }
                val headerKeys = dictionaries.fields.keys.filterNot { it in setOf("nameRU", "dryAromaDescription", "description") }
                headerKeys.forEach { key ->
                    val value = shown.header[key].fieldText()
                    if (value.isNotBlank()) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(Modifier.padding(12.dp)) {
                                Text(
                                    headerLabel(key, dictionaries, locale),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(dictionaries.option(key, value, locale), style = MaterialTheme.typography.bodyLarge)
                            }
                        }
                    }
                }
                val dryNotes = shown.header["dryAromaDescription"].fieldText()
                val dry = shown.brewings.firstOrNull { it.brewingCount == 0L }
                if (dry != null || dryNotes.isNotBlank()) {
                    HorizontalDivider()
                    Section(stringResource(R.string.leaf_section))
                    if (dryNotes.isNotBlank()) Text(dryNotes)
                    dry?.aromas?.forEach { Text(dictionaries.descriptor(it.path(), locale)) }
                }
                val overallNotes = shown.header["description"].fieldText()
                if (overallNotes.isNotBlank()) {
                    HorizontalDivider()
                    Section(stringResource(R.string.overall_section))
                    Text(overallNotes)
                }
                shown.brewings.filter { it.brewingCount != 0L }.sortedBy { it.brewingCount }.forEach { brew ->
                    HorizontalDivider()
                    Section(dictionaries.label("tasting.steep", locale).replace("{n}", brew.brewingCount.toString()))
                    brew.brewingTime?.let { Text("${stringResource(R.string.brewing_time)}: $it", style = MaterialTheme.typography.bodyMedium) }
                    brew.brewingRating?.let { Text(stringResource(R.string.rating_out_of_ten, it.toString()), color = MaterialTheme.colorScheme.primary) }
                    brew.description?.let { Text(it) }
                    if (brew.aromas.isNotEmpty()) {
                        Text(
                            "${stringResource(R.string.aromas)}: " + brew.aromas.joinToString(", ") { dictionaries.descriptor(it.path(), locale) },
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    if (brew.tastes.isNotEmpty()) {
                        Text(
                            "${stringResource(R.string.tastes)}: " + brew.tastes.joinToString(", ") { dictionaries.descriptor(it.path(), locale) },
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        }
    }
}

private fun formatCompactNumber(value: Double): String =
    if (value % 1.0 == 0.0) value.toInt().toString() else value.toString()
