package ru.teaform.app.ui

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import ru.teaform.app.R
import ru.teaform.app.data.Aroma
import ru.teaform.app.data.Brewing
import ru.teaform.app.data.ExtractPart
import ru.teaform.app.data.ExtractResponse
import ru.teaform.app.data.SessionContent
import ru.teaform.app.data.SessionPhotoRow
import ru.teaform.app.data.Taste
import ru.teaform.app.data.VoiceNoteRow
import ru.teaform.app.data.applyFieldSuggestions
import ru.teaform.app.data.format
import java.io.File
import java.math.BigDecimal
import kotlin.math.roundToInt

@Composable
internal fun headerLabel(key: String, dictionaries: Dictionaries, locale: String): String = when (key) {
    "nameRU" -> stringResource(R.string.tea_name)
    "type" -> stringResource(R.string.tea_type)
    "averageRating" -> stringResource(R.string.average_rating)
    else -> {
        val label = dictionaries.label(dictionaries.fieldLabels[key] ?: key, locale)
        val unit = when (key) {
            "weight" -> dictionaries.label("unit.gram", locale)
            "volume" -> dictionaries.label("unit.ml", locale)
            "temperature" -> "°C"
            "price" -> "₽"
            else -> null
        }
        if (unit == null) label else "$label ($unit)"
    }
}

private val entryMaximum = mapOf("weight" to 50, "volume" to 1000, "temperature" to 100, "price" to 150)

@Composable
internal fun SessionEditor(
    initial: SessionContent,
    dictionaries: Dictionaries,
    locale: String,
    save: (SessionContent) -> Unit,
    delete: (() -> Unit)?,
    back: () -> Unit,
    history: List<SessionContent> = emptyList(),
    sessionId: String = "",
    owner: String = "",
    blocked: Boolean = false,
    photos: List<SessionPhotoRow> = emptyList(),
    resolveUrl: (String) -> String = { it },
    onStagePhoto: ((kind: String, file: File) -> Unit)? = null,
    onRemovePhoto: ((kind: String) -> Unit)? = null,
    voiceNotes: List<VoiceNoteRow> = emptyList(),
    online: Boolean = true,
    canExtract: Boolean = false,
    onSaveVoiceNote: ((VoiceNoteRow) -> Unit)? = null,
    onDeleteVoiceNote: ((VoiceNoteRow) -> Unit)? = null,
    onExtractVoice: (suspend (List<ExtractPart>) -> ExtractResponse)? = null,
    onSuggestDescriptor: (() -> Unit)? = null,
    openLink: (String) -> Unit = {},
) {
    val initialJson = remember { format.encodeToString(initial) }
    var draftJson by rememberSaveable { mutableStateOf(initialJson) }
    val draft = remember(draftJson) { format.decodeFromString<SessionContent>(draftJson) }
    val suggestedRating = remember(draft.brewings) { averageRating(draft.brewings) }
    val initiallyAutomatic = initial.header["averageRating"] == null ||
        averageRating(initial.brewings)?.let { calculated ->
            initial.header["averageRating"].fieldText().toBigDecimalOrNull()?.compareTo(calculated.toBigDecimal()) == 0
        } == true
    var automaticRating by rememberSaveable { mutableStateOf(initiallyAutomatic) }
    fun update(content: SessionContent) { draftJson = format.encodeToString(content) }

    val historyBrews = remember(history, draft.brewings) { history.flatMap { it.brewings } + draft.brewings }
    val aromaPicks = remember(historyBrews) { frequentPaths(historyBrews, true) }
    val tastePicks = remember(historyBrews) { frequentPaths(historyBrews, false) }
    var editingBrew by rememberSaveable { mutableStateOf<Long?>(null) }
    var addingBrew by rememberSaveable { mutableStateOf(false) }
    var checkedField by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmation by rememberSaveable { mutableStateOf<String?>(null) }
    var committing by remember { mutableStateOf(false) }
    var oversized by rememberSaveable { mutableStateOf(false) }
    val scroll = rememberScrollState()
    val parts = remember { Parts() }
    val tryBack = { if (draftJson != initialJson || automaticRating != initiallyAutomatic) confirmation = "discard" else back() }
    BackHandler(enabled = editingBrew == null && !addingBrew, onBack = tryBack)
    if (editingBrew != null || addingBrew) {
        val used = draft.brewings.map { it.brewingCount }.toSet()
        val suggested = generateSequence(1L) { it + 1 }.first { it !in used }
        val original = draft.brewings.firstOrNull { it.brewingCount == editingBrew }
        val close = {
            editingBrew = null
            addingBrew = false
        }
        BrewingEditor(original ?: Brewing(suggested, brewingRating = 7), used - listOfNotNull(original?.brewingCount).toSet(),
            dictionaries, locale, aromaPicks, tastePicks, close, save = { brewing ->
                update(draft.copy(brewings = (draft.brewings.filter { it.brewingCount != editingBrew } + brewing)
                    .sortedBy { it.brewingCount }))
                close()
            }, delete = original?.let {
                {
                    update(draft.copy(brewings = draft.brewings.filter { brew -> brew.brewingCount != it.brewingCount }))
                    close()
                }
            })
        return
    }
    val commit = {
        val fields = draft.header.toMutableMap()
        if (automaticRating) {
            if (suggestedRating == null) fields.remove("averageRating")
            else fields["averageRating"] = JsonPrimitive(suggestedRating)
        }
        checkedField = null
        oversized = false
        dictionaries.fields.forEach { (key, rules) ->
            val current = fields[key]
            if (current != initial.header[key]) {
                val entryRules = entryMaximum[key]?.let { rules.copy(min = 0, max = it) } ?: rules
                val value = runCatching { entryRules.parse(current.fieldText()) }.getOrNull()
                if (value == null) {
                    if (checkedField == null) checkedField = key
                } else if (value == JsonNull) fields.remove(key)
                else fields[key] = value
            }
        }
        if (checkedField == null) {
            val content = draft.copy(header = JsonObject(fields))
            oversized = !fitsSyncRequest(content)
            if (!oversized) {
                committing = true
                save(content)
            }
        }
    }
    Page(
        stringResource(if (delete == null) R.string.new_session else R.string.details),
        tryBack,
        action = MainAction(
            stringResource(R.string.save), "saveSession", enabled = !committing,
            error = checkedField?.let { stringResource(R.string.invalid_value, headerLabel(it, dictionaries, locale)) }
                ?: if (oversized) stringResource(R.string.tasting_too_large) else null,
            run = commit,
        ),
        side = { PartsButton(parts, scroll) },
    ) { modifier ->
        ScrollPage(modifier, scroll) {
            if (onStagePhoto != null) {
                parts.Start(R.string.photos_section)
                PhotoSlotStrip(
                    photos = photos,
                    resolveUrl = resolveUrl,
                    editable = true,
                    sessionId = sessionId,
                    onPicked = onStagePhoto,
                    onRemove = onRemovePhoto,
                )
                HorizontalDivider()
            }
            if (onSaveVoiceNote != null && onDeleteVoiceNote != null && onExtractVoice != null) {
                parts.Start(R.string.voice_section)
                VoiceNotesSection(
                    owner = owner,
                    sessionId = sessionId,
                    notes = voiceNotes,
                    brewingNumbers = draft.brewings.filter { it.brewingCount > 0 }.map { it.brewingCount.toInt() },
                    dictionaries = dictionaries,
                    locale = locale,
                    online = online,
                    canExtract = canExtract,
                    onSaveNote = onSaveVoiceNote,
                    onDeleteNote = onDeleteVoiceNote,
                    onExtract = onExtractVoice,
                    onApplySuggestions = { accepted -> update(applyFieldSuggestions(draft, accepted)) },
                )
                HorizontalDivider()
            }
            parts.Start(R.string.tea_section)
            dictionaries.fields.filterKeys { it != "averageRating" }.forEach { (key, rules) ->
                if (key == "dryAromaDescription") {
                    HorizontalDivider()
                    parts.Start(R.string.leaf_section)
                    val dry = draft.brewings.firstOrNull { it.brewingCount == 0L } ?: Brewing(0)
                    DescriptorList(dry, dictionaries, locale, aromas = true, quickPicks = aromaPicks) { next ->
                        val remaining = draft.brewings.filter { it.brewingCount != 0L }
                        val empty = next == Brewing(0)
                        update(draft.copy(brewings = if (empty) remaining else listOf(next) + remaining))
                    }
                }
                if (key == "description") {
                    HorizontalDivider()
                    parts.Start(R.string.overall_section)
                }
                val label = headerLabel(key, dictionaries, locale)
                val value = draft.header[key].fieldText()
                val options = remember(history, key, locale) {
                    val used = frequentValues(history, key).map { it to dictionaries.option(key, it, locale) }
                    dictionaries.choices(key, locale).let { choices -> if (choices.isEmpty()) choices else (used + choices).distinct() }
                }
                val change: (String) -> Unit = { text ->
                    update(draft.copy(header = JsonObject(draft.header + (key to JsonPrimitive(text)))))
                    if (checkedField == key) checkedField = null
                }
                when {
                    key == "nameRU" -> SuggestedField(key, label, value, change, rules, checkedField == key, options)
                    options.isNotEmpty() -> {
                        ChoiceField(key, label, value, change, rules, checkedField == key, options)
                        if (key == "type") dictionaries.teaTypes.firstOrNull { it.value == value }?.let { type ->
                            BrewingButton(type.slug, type.display(locale), locale, openLink)
                        }
                    }
                    else -> {
                        EditorField(key, label, value, change, rules, error = checkedField == key)
                        entryMaximum[key]?.let { maximum ->
                            ValueSlider(
                                key, label, value, 0, maximum, change,
                                increments = if (key == "price") 10 else 1, step = if (key == "volume") "10" else "1",
                            )
                        }
                    }
                }
            }
            val ratingKey = "averageRating"
            val ratingLabel = headerLabel(ratingKey, dictionaries, locale)
            val changeRating: (String) -> Unit = { value ->
                automaticRating = false
                update(draft.copy(header = JsonObject(draft.header + (ratingKey to JsonPrimitive(value)))))
                if (checkedField == ratingKey) checkedField = null
            }
            val rating = if (automaticRating) suggestedRating.orEmpty() else draft.header[ratingKey].fieldText()
            EditorField(ratingKey, ratingLabel, rating, changeRating, dictionaries.fields.getValue(ratingKey),
                error = checkedField == ratingKey)
            ValueSlider(ratingKey, ratingLabel, rating, 1, 10, changeRating, increments = 10, step = "0.5")
            if (suggestedRating != null) {
                val localizedRating = java.text.NumberFormat.getNumberInstance(LocalConfiguration.current.locales[0])
                    .format(suggestedRating.toDouble())
                val suggestion = stringResource(R.string.calculated_average, localizedRating)
                if (automaticRating) Text(suggestion)
                else TextButton(onClick = {
                    automaticRating = true
                    checkedField = null
                }) { Text(suggestion) }
            }
            HorizontalDivider()
            parts.Start(R.string.brewing_section)
            draft.brewings.filter { it.brewingCount != 0L }.sortedBy { it.brewingCount }.forEach { brew ->
                OutlinedButton(onClick = { editingBrew = brew.brewingCount }, modifier = Modifier.thumb()) {
                    Column {
                        Text(dictionaries.label("tasting.steep", locale).replace("{n}", brew.brewingCount.toString()))
                        val summary = listOfNotNull(
                            brew.brewingTime, brew.brewingRating?.let { stringResource(R.string.rating_out_of_ten, it.toString()) },
                        )
                        if (summary.isNotEmpty()) Text(summary.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            Button(onClick = { addingBrew = true }, modifier = Modifier.thumb().testTag("addBrewing")) {
                Text(stringResource(R.string.add_brewing))
            }
            HorizontalDivider()
            parts.Start(R.string.publication_section)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.public_access_label), style = MaterialTheme.typography.bodyLarge)
                    if (blocked) {
                        Text(
                            stringResource(R.string.public_status_blocked),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
                Switch(
                    checked = draft.publicAccess == true && !blocked,
                    enabled = !blocked,
                    modifier = Modifier.testTag("publicAccessSwitch"),
                    onCheckedChange = { enabled -> update(draft.copy(publicAccess = enabled)) },
                )
            }
            if (onSuggestDescriptor != null) {
                TextButton(onClick = onSuggestDescriptor) {
                    Text(stringResource(R.string.suggest_descriptor))
                }
            }
            if (delete != null) {
                TextButton(onClick = { confirmation = "delete" }) {
                    Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
    confirmation?.let { action ->
        val deleting = action == "delete"
        AlertDialog(
            onDismissRequest = { confirmation = null },
            title = { Text(stringResource(if (deleting) R.string.delete_tasting else R.string.discard_title)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmation = null
                    if (deleting) delete?.invoke() else back()
                }) { Text(stringResource(if (deleting) R.string.delete else R.string.discard)) }
            },
            dismissButton = { TextButton(onClick = { confirmation = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun EditorField(
    key: String, label: String, value: String, change: (String) -> Unit,
    rules: FieldRules, modifier: Modifier = Modifier, error: Boolean = false, enabled: Boolean = true,
) {
    OutlinedTextField(
        value, change, modifier.fillMaxWidth().testTag(key), label = { Text(label) }, enabled = enabled,
        singleLine = (rules.max ?: 0) <= 60 || rules.type == "number",
        minLines = if ((rules.max ?: 0) > 60 && rules.type == "string") 3 else 1,
        keyboardOptions = KeyboardOptions(keyboardType = when {
            rules.integer -> KeyboardType.Number
            rules.type == "number" -> KeyboardType.Decimal
            else -> KeyboardType.Text
        }),
        isError = error,
        supportingText = { if (error) Text(stringResource(R.string.invalid_value, label)) },
    )
}

@Composable
private fun SuggestedField(
    key: String, label: String, value: String, change: (String) -> Unit, rules: FieldRules,
    error: Boolean, options: List<Pair<String, String>>,
) {
    var focused by remember { mutableStateOf(false) }
    val shown = if (focused) matching(options, value).filter { it.first != value }.take(4) else emptyList()
    val requester = remember { BringIntoViewRequester() }
    val keyboard = WindowInsets.ime.getBottom(LocalDensity.current)
    LaunchedEffect(shown, keyboard) { if (shown.isNotEmpty()) requester.bringIntoView() }
    Column(Modifier.bringIntoViewRequester(requester)) {
        EditorField(key, label, value, change, rules, Modifier.onFocusChanged { focused = it.isFocused }, error = error)
        shown.forEachIndexed { index, (option, title) ->
            OptionRow(title, Modifier.testTag("suggestion-$index")) { change(option) }
        }
    }
}

@Composable
private fun ValueSlider(
    key: String, label: String, value: String, min: Int, max: Int, change: (String) -> Unit,
    increments: Int = 1, step: String = "1",
) {
    val number = value.replace(',', '.').toFloatOrNull()?.takeIf { it.isFinite() }
    Row(verticalAlignment = Alignment.CenterVertically) {
        StepButton(Icons.Rounded.Remove, stringResource(R.string.decrease_value, label), "$key-minus",
            enabled = number != null && number > min) { change(stepped(value, "-$step", min, max)) }
        Slider(
            value = number?.coerceIn(min.toFloat(), max.toFloat()) ?: min.toFloat(),
            onValueChange = {
                val units = (it * increments).roundToInt()
                change(BigDecimal(units).divide(BigDecimal(increments)).toPlainString())
            },
            valueRange = min.toFloat()..max.toFloat(),
            steps = if (increments == 1 && max - min <= 10) max - min - 1 else 0,
            modifier = Modifier.weight(1f).height(THUMB_HEIGHT).padding(horizontal = 8.dp).semantics { contentDescription = label },
        )
        StepButton(Icons.Rounded.Add, stringResource(R.string.increase_value, label), "$key-plus",
            enabled = number == null || number < max) { change(stepped(value, step, min, max)) }
    }
}

@Composable
private fun StepButton(icon: ImageVector, label: String, tag: String, enabled: Boolean, step: () -> Unit) {
    FilledTonalIconButton(onClick = step, enabled = enabled, modifier = Modifier.size(THUMB_HEIGHT).testTag(tag)) {
        Icon(icon, contentDescription = label)
    }
}

@Composable
private fun ChoiceField(
    key: String, label: String, value: String, change: (String) -> Unit, rules: FieldRules,
    error: Boolean, options: List<Pair<String, String>>,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    val listed = options.firstOrNull { it.first == value }
    Column {
        Text(label, style = MaterialTheme.typography.labelLarge)
        OutlinedButton(onClick = { open = true },
            modifier = Modifier.thumb().testTag(key).semantics { contentDescription = label }) {
            Text(listed?.second ?: value.ifEmpty { stringResource(R.string.select_option) })
        }
        if (error) ErrorText(stringResource(R.string.invalid_value, label))
    }
    if (open) ChoicePicker(label, value, rules, options, { open = false }) {
        change(it)
        open = false
    }
}

@Composable
private fun ChoicePicker(
    label: String, value: String, rules: FieldRules, options: List<Pair<String, String>>,
    close: () -> Unit, choose: (String) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf(value.takeIf { own -> options.none { it.first == own } }.orEmpty()) }
    val found = remember(options, query) { matching(options, query) }
    val own = query.trim()
    val usable = own.isNotEmpty() && runCatching { rules.parse(own) }.isSuccess &&
        options.none { option -> option.toList().any { it.equals(own, ignoreCase = true) } }
    PickerSheet(label, close) {
        if (found.isEmpty() && !usable) Text(stringResource(R.string.no_options))
        LazyColumn(Modifier.weight(1f, fill = false)) {
            items(found) { (raw, title) -> OptionRow(title) { choose(raw) } }
        }
        if (usable) OptionRow(stringResource(R.string.use_own_value, own), Modifier.testTag("ownValue")) { choose(own) }
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().testTag("searchOptions"), singleLine = true,
            label = { Text(stringResource(R.string.search_options)) })
        SheetButtons {
            SideButton(stringResource(R.string.clear), enabled = value.isNotEmpty()) { choose("") }
            SideButton(stringResource(R.string.cancel), run = close)
        }
    }
}

@Composable
private fun BrewingEditor(
    initial: Brewing, taken: Set<Long>, dictionaries: Dictionaries, locale: String,
    aromaPicks: List<List<String>>, tastePicks: List<List<String>>,
    close: () -> Unit, save: (Brewing) -> Unit, delete: (() -> Unit)?,
) {
    var stored by rememberSaveable { mutableStateOf(format.encodeToString(initial)) }
    val brew = remember(stored) { format.decodeFromString<Brewing>(stored) }
    var number by rememberSaveable { mutableStateOf(initial.brewingCount.toString()) }
    var time by rememberSaveable { mutableStateOf(initial.brewingTime.orEmpty()) }
    var rating by rememberSaveable { mutableStateOf(initial.brewingRating?.toString().orEmpty()) }
    var notes by rememberSaveable { mutableStateOf(initial.description.orEmpty()) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }
    var started by rememberSaveable { mutableStateOf<Long?>(null) }
    val numberLabel = stringResource(R.string.brewing_number)
    val timeLabel = stringResource(R.string.brewing_time)
    val ratingLabel = stringResource(R.string.brewing_rating)
    val notesLabel = stringResource(R.string.brewing_description)
    fun timeNow() = started?.let { stopwatchText(brewingSeconds(time) ?: 0L, it, SystemClock.elapsedRealtime()) } ?: time
    val tryBack = {
        if (brew != initial || number != initial.brewingCount.toString() || started != null ||
            time != initial.brewingTime.orEmpty() || notes != initial.description.orEmpty() ||
            rating != initial.brewingRating?.toString().orEmpty()
        ) confirmDiscard = true else close()
    }
    BackHandler(onBack = tryBack)
    Page(
        title = stringResource(if (delete == null) R.string.add_brewing else R.string.brewing_section),
        back = tryBack,
        action = MainAction(
            stringResource(R.string.apply_brewing), "saveBrewing",
            error = error?.let { stringResource(R.string.invalid_value, it) },
            run = {
                val n = number.toLongOrNull()
                val r = rating.toLongOrNull()
                val resultTime = timeNow()
                error = when {
                    !validBrewingNumber(n, initial.brewingCount, taken) -> numberLabel
                    resultTime != initial.brewingTime.orEmpty() && !validBrewField("brewingTime", resultTime, dictionaries) -> timeLabel
                    notes != initial.description.orEmpty() && !validBrewField("description", notes, dictionaries) -> notesLabel
                    rating.isNotEmpty() && (r == null || (r !in 1L..10L && r != initial.brewingRating)) -> ratingLabel
                    else -> null
                }
                if (error == null && n != null) save(brew.copy(
                    brewingCount = n, brewingTime = resultTime.ifEmpty { initial.brewingTime?.takeIf(String::isEmpty) },
                    brewingRating = r, description = notes.ifEmpty { initial.description?.takeIf(String::isEmpty) },
                ))
            },
        ),
    ) { modifier ->
        ScrollPage(modifier) {
            EditorField("brewingCount", numberLabel, number, { number = it }, FieldRules("number", integer = true), error = error == numberLabel)
            val elapsed = rememberStopwatch(time, started) {
                time = it
                started = null
            }
            EditorField("brewingTime", timeLabel, elapsed, { time = it }, dictionaries.brewingFields.getValue("brewingTime"),
                error = error == timeLabel, enabled = started == null)
            OutlinedButton(
                modifier = Modifier.thumb().testTag("stopwatch"),
                enabled = started != null || time.isEmpty() || brewingSeconds(time)?.let { it < MAX_BREWING_SECONDS } == true,
                onClick = {
                    if (started == null) started = SystemClock.elapsedRealtime()
                    else {
                        time = timeNow()
                        started = null
                    }
                },
            ) { Text(stringResource(if (started == null) R.string.start_timer else R.string.stop_timer)) }
            DescriptorList(brew, dictionaries, locale, true, aromaPicks) { stored = format.encodeToString(it) }
            DescriptorList(brew, dictionaries, locale, false, tastePicks) { stored = format.encodeToString(it) }
            EditorField("brewingDescription", notesLabel, notes, { notes = it }, dictionaries.brewingFields.getValue("description"),
                error = error == notesLabel)
            EditorField("brewingRating", ratingLabel, rating, { rating = it }, dictionaries.brewingFields.getValue("brewingRating"),
                error = error == ratingLabel)
            ValueSlider("brewingRating", ratingLabel, rating, 1, 10, { rating = it })
            if (delete != null) TextButton(onClick = delete) { Text(stringResource(R.string.delete)) }
        }
    }
    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text(stringResource(R.string.discard_title)) },
            confirmButton = { TextButton(onClick = close) { Text(stringResource(R.string.discard)) } },
            dismissButton = {
                TextButton(onClick = { confirmDiscard = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}

private fun validBrewField(name: String, text: String, dictionaries: Dictionaries) =
    runCatching { dictionaries.brewingFields.getValue(name).parse(text) }.isSuccess

internal fun Aroma.path() = listOfNotNull(aromaStage1, aromaStage2, aromaStage3)
internal fun Taste.path() = listOfNotNull(tasteStage1, tasteStage2, tasteStage3)

@Composable
private fun DescriptorList(
    brew: Brewing, dictionaries: Dictionaries, locale: String, aromas: Boolean,
    quickPicks: List<List<String>>, update: (Brewing) -> Unit,
) {
    val paths = if (aromas) brew.aromas.map { it.aromaCount to it.path() }
    else brew.tastes.map { it.tasteCount to it.path() }
    var picking by rememberSaveable { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf<Long?>(null) }
    fun remove(count: Long) {
        update(if (aromas) brew.copy(aromas = brew.aromas.filterNot { it.aromaCount == count })
            else brew.copy(tastes = brew.tastes.filterNot { it.tasteCount == count }))
    }
    paths.forEach { (count, path) ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(modifier = Modifier.weight(1f), onClick = { editing = count; picking = true }) {
                Text(dictionaries.descriptor(path, locale))
            }
            val removeLabel = stringResource(R.string.remove_descriptor, dictionaries.descriptor(path, locale))
            TextButton(onClick = { remove(count) }, modifier = Modifier.semantics { contentDescription = removeLabel }) {
                Text(stringResource(R.string.delete))
            }
        }
    }
    OutlinedButton(onClick = { editing = null; picking = true },
        modifier = Modifier.thumb().testTag(if (brew.brewingCount == 0L) "addDryAroma" else if (aromas) "addAroma" else "addTaste")) {
        Text(stringResource(if (aromas) R.string.add_aroma else R.string.add_taste))
    }
    if (picking) {
        DescriptorPicker(
            dictionaries, locale, aromas, paths.firstOrNull { it.first == editing }?.second.orEmpty(), quickPicks, { picking = false },
        ) { path ->
            val taken = paths.map { it.first }.toSet()
            val count = editing ?: generateSequence(1L) { it + 1 }.first { it !in taken }
            if (aromas) {
                val next = Aroma(count, path[0], path.getOrNull(1), path.getOrNull(2))
                update(brew.copy(aromas = (brew.aromas.filterNot { it.aromaCount == count } + next).sortedBy { it.aromaCount }))
            } else {
                val next = Taste(count, path[0], path.getOrNull(1), path.getOrNull(2))
                update(brew.copy(tastes = (brew.tastes.filterNot { it.tasteCount == count } + next).sortedBy { it.tasteCount }))
            }
            picking = false
        }
    }
}

@Composable
private fun DescriptorPicker(
    dictionaries: Dictionaries, locale: String, aromas: Boolean, original: List<String>,
    quickPicks: List<List<String>>,
    close: () -> Unit, select: (List<String>) -> Unit,
) {
    val groups = if (aromas) dictionaries.aromas else dictionaries.tastes
    var stage1 by rememberSaveable { mutableStateOf(original.getOrNull(0)) }
    var stage2 by rememberSaveable { mutableStateOf(original.getOrNull(1)) }
    var stage3 by rememberSaveable { mutableStateOf(original.getOrNull(2)) }
    var query by rememberSaveable { mutableStateOf("") }
    val matches = remember(dictionaries, locale, aromas, query) {
        if (query.isBlank()) emptyList() else dictionaries.searchDescriptors(aromas, locale, query)
    }
    val path = listOfNotNull(stage1, stage2, stage3)
    val group = groups.firstOrNull { it.category == stage1 }
    val branch = group?.subcategories?.firstOrNull { it.name == stage2 }
    val choices = when {
        stage1 == null -> groups.map { it.category }
        stage2 == null -> group?.subcategories.orEmpty().map { it.name }
        stage3 == null -> branch?.descriptors.orEmpty()
        else -> emptyList()
    }
    PickerSheet(stringResource(if (aromas) R.string.choose_aroma else R.string.choose_taste), close) {
        val searching = query.isNotBlank()
        if (searching && matches.isEmpty()) Text(stringResource(R.string.no_options))
        if (!searching && path.isNotEmpty()) Text(dictionaries.descriptor(path, locale), style = MaterialTheme.typography.titleMedium)
        key(path, searching) {
            LazyColumn(Modifier.weight(1f, fill = false)) {
                if (searching) items(matches) { match -> OptionRow(dictionaries.descriptor(match, locale)) { select(match) } }
                else {
                    if (path.isEmpty() && quickPicks.isNotEmpty()) {
                        item { Text(stringResource(R.string.frequent_descriptors), style = MaterialTheme.typography.labelLarge) }
                        items(quickPicks) { pick -> OptionRow(dictionaries.descriptor(pick, locale)) { select(pick) } }
                        item { HorizontalDivider() }
                    }
                    itemsIndexed(choices) { index, value ->
                        OptionRow(dictionaries.descriptor(listOf(value), locale), Modifier.testTag("descriptor-$index")) {
                            when {
                                stage1 == null -> stage1 = value
                                stage2 == null -> stage2 = value
                                else -> stage3 = value
                            }
                        }
                    }
                }
            }
        }
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text(stringResource(R.string.search_descriptors)) })
        SheetButtons {
            if (path.isEmpty()) SideButton(stringResource(R.string.cancel), run = close)
            else SideButton(stringResource(R.string.back)) {
                when {
                    stage3 != null -> stage3 = null
                    stage2 != null -> stage2 = null
                    else -> stage1 = null
                }
            }
            MainButton(MainAction(stringResource(R.string.use_descriptor), "useDescriptor", enabled = path.isNotEmpty()) { select(path) })
        }
    }
}
