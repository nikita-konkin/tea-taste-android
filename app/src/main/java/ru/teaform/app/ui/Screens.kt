package ru.teaform.app.ui

import android.os.Build
import android.text.format.DateFormat
import android.util.Patterns
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import ru.teaform.app.BuildConfig
import ru.teaform.app.DeviceProfile
import ru.teaform.app.DeviceTier
import ru.teaform.app.R
import ru.teaform.app.data.LoginView
import ru.teaform.app.data.ModelManager
import ru.teaform.app.data.SessionContent
import ru.teaform.app.data.SessionItem
import ru.teaform.app.data.SessionPhotoRow
import ru.teaform.app.data.SyncState
import ru.teaform.app.ui.theme.AppearanceState
import ru.teaform.app.ui.theme.ThemeMode
import ru.teaform.app.ui.theme.isLowWindow
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun Page(
    title: String,
    back: (() -> Unit)? = null,
    actions: @Composable () -> Unit = {},
    action: MainAction? = null,
    side: @Composable () -> Unit = {},
    content: @Composable (Modifier) -> Unit,
) {
    val low = isLowWindow()
    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    navigationIcon = { if (back != null) TextButton(onClick = back) { Text(stringResource(R.string.back)) } },
                    actions = {
                        actions()
                        if (low && action != null) {
                            side()
                            MainButton(action)
                        }
                    },
                )
                if (low && action?.error != null) Box(Modifier.padding(horizontal = 20.dp)) { ErrorText(action.error) }
            }
        },
        bottomBar = { if (!low && action != null) ActionBar(action, side) },
    ) { insets ->
        Box(
            Modifier.padding(insets).consumeWindowInsets(insets).fillMaxSize().imePadding(),
            contentAlignment = Alignment.TopCenter,
        ) {
            content(Modifier.widthIn(max = 840.dp).fillMaxWidth())
        }
    }
}

@Composable
internal fun ScrollPage(modifier: Modifier, scroll: ScrollState = rememberScrollState(), content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.verticalScroll(scroll).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        content = content,
    )
}

@Composable
internal fun Section(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier = modifier.semantics { heading() },
        style = MaterialTheme.typography.titleLarge,
        color = MaterialTheme.colorScheme.primary,
    )
}

@Composable
internal fun ErrorText(error: String?) {
    if (error == null) return
    val text = when (error) {
        "network_error" -> stringResource(R.string.network_error)
        "invalid_response" -> stringResource(R.string.invalid_response)
        "vk_failed" -> stringResource(R.string.vk_auth_failed)
        else -> error.trim().removeSuffix(".")
    }
    Text(text, color = MaterialTheme.colorScheme.error)
}

@Composable
internal fun SignInScreen(
    busy: Boolean,
    error: String?,
    signIn: (String, String) -> Unit,
    signUp: () -> Unit,
    reset: () -> Unit,
    settings: () -> Unit,
    privacy: () -> Unit,
    back: (() -> Unit)? = null,
    signInWithVk: (() -> Unit)? = null,
) {
    var email by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var attempted by rememberSaveable { mutableStateOf(false) }
    val invalidEmail = !Patterns.EMAIL_ADDRESS.matcher(email.trim()).matches()
    val missingPassword = password.isEmpty()
    Page(stringResource(R.string.app_name), back, actions = {
        TextButton(onClick = settings) { Text(stringResource(R.string.settings)) }
    }) { modifier ->
        ScrollPage(modifier) {
            Section(stringResource(R.string.sign_in))
            OutlinedTextField(
                email, { email = it }, Modifier.fillMaxWidth().testTag("email"),
                label = { Text(stringResource(R.string.email)) }, singleLine = true,
                isError = attempted && invalidEmail,
                supportingText = { if (attempted && invalidEmail) Text(stringResource(R.string.invalid_email)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            )
            PasswordField(password, { password = it }, attempted && missingPassword)
            ErrorText(error)
            Button(enabled = !busy, modifier = Modifier.thumb().testTag("signIn"), onClick = {
                attempted = true
                if (!invalidEmail && !missingPassword) signIn(email.trim(), password)
            }) { Text(stringResource(R.string.sign_in)) }
            if (signInWithVk != null) {
                OutlinedButton(
                    enabled = !busy,
                    modifier = Modifier.thumb().testTag("signInVk"),
                    onClick = signInWithVk,
                ) { Text(stringResource(R.string.sign_in_vk)) }
            }
            TextButton(onClick = reset, modifier = Modifier.testTag("openResetPassword")) { Text(stringResource(R.string.reset_password)) }
            TextButton(onClick = signUp, modifier = Modifier.testTag("openSignUp")) { Text(stringResource(R.string.sign_up)) }
            TextButton(onClick = privacy) { Text(stringResource(R.string.privacy_policy)) }
        }
    }
}

@Composable
private fun PasswordField(password: String, onChange: (String) -> Unit, error: Boolean = false) {
    OutlinedTextField(
        password, onChange, Modifier.fillMaxWidth().testTag("password"),
        label = { Text(stringResource(R.string.password)) }, singleLine = true,
        isError = error, supportingText = { if (error) Text(stringResource(R.string.empty_password)) },
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
    )
}

internal fun sessionPrepSummary(content: SessionContent, dictionaries: Dictionaries?, locale: String): String {
    val header = content.header
    val gram = dictionaries?.label("unit.gram", locale) ?: "g"
    val ml = dictionaries?.label("unit.ml", locale) ?: "ml"
    val parts = buildList {
        header["country"].fieldText().takeIf(String::isNotBlank)?.let {
            add(dictionaries?.option("country", it, locale) ?: it)
        }
        header["shop"].fieldText().takeIf(String::isNotBlank)?.let { add(it) }
        header["weight"].fieldText().takeIf(String::isNotBlank)?.let { add("$it $gram") }
        header["volume"].fieldText().takeIf(String::isNotBlank)?.let { add("$it $ml") }
        header["temperature"].fieldText().takeIf(String::isNotBlank)?.let { add("$it°C") }
        header["teaware"].fieldText().takeIf(String::isNotBlank)?.let {
            add(dictionaries?.option("teaware", it, locale) ?: it)
        }
    }
    return parts.joinToString(" · ")
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun SessionsScreen(
    items: List<SessionItem>,
    needsSignIn: Boolean,
    signIn: () -> Unit,
    newSession: () -> Unit,
    open: (SessionItem) -> Unit,
    settings: () -> Unit,
    online: Boolean,
    syncError: String?,
    refreshing: Boolean,
    refresh: () -> Unit,
    embedded: Boolean = false,
    resolveUrl: ((String) -> String)? = null,
    dictionaries: Dictionaries? = null,
    locale: String = "en",
) {
    var query by rememberSaveable { mutableStateOf("") }
    var newestFirst by rememberSaveable { mutableStateOf(true) }
    val filtered = remember(items, query, newestFirst, dictionaries, locale) {
        visibleSessions(items, query, newestFirst) { key, value -> dictionaries?.option(key, value, locale) ?: value }
    }

    val body: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier.fillMaxSize().imePadding()) {
            PullToRefreshBox(refreshing, refresh, Modifier.weight(1f)) {
                LazyColumn(
                    Modifier.fillMaxSize().padding(horizontal = 20.dp),
                    contentPadding = PaddingValues(bottom = 96.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item {
                        Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!online || syncError != null) {
                                Surface(color = MaterialTheme.colorScheme.errorContainer, shape = MaterialTheme.shapes.medium) {
                                    Column(Modifier.fillMaxWidth().padding(12.dp)) {
                                        Text(
                                            stringResource(if (online) R.string.sync_problem else R.string.offline),
                                            style = MaterialTheme.typography.titleSmall,
                                        )
                                        if (online) ErrorText(syncError)
                                    }
                                }
                            }
                            if (needsSignIn) {
                                OutlinedButton(onClick = signIn, modifier = Modifier.thumb()) {
                                    Text(stringResource(R.string.sign_in_again))
                                }
                            }
                        }
                    }
                    if (items.isEmpty()) item { Text(stringResource(R.string.empty_sessions), Modifier.padding(vertical = 24.dp)) }
                    else if (filtered.isEmpty()) item {
                        Text(stringResource(R.string.no_tastings_found), Modifier.padding(vertical = 24.dp))
                    }
                    items(filtered, key = { it.id }) { item ->
                        val content = item.content() ?: item.siteVersion()
                        val header = content?.header
                        val fallback = if (item.payload == null) R.string.local_deletion else R.string.untitled
                        val title = header?.get("nameRU").fieldText().ifBlank { stringResource(fallback) }
                        val thumb = item.photos().firstOrNull()?.let { it.thumb ?: it.url }?.let { path -> resolveUrl?.invoke(path) }
                        val teaType = header?.get("type").fieldText().takeIf(String::isNotBlank)?.let {
                            dictionaries?.option("type", it, locale) ?: it
                        }
                        val rating = header?.get("averageRating").fieldText().takeIf(String::isNotBlank)
                            ?: content?.let { averageRating(it.brewings) }
                        val steepCount = content?.brewings?.count { it.brewingCount > 0L } ?: 0
                        val prep = content?.let { sessionPrepSummary(it, dictionaries, locale) }.orEmpty()
                        val note = header?.get("description").fieldText().ifBlank {
                            header?.get("dryAromaDescription").fieldText()
                        }
                        ElevatedCard(onClick = { open(item) }, modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.padding(16.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.Top,
                            ) {
                                if (thumb != null) {
                                    AsyncImage(
                                        model = thumb,
                                        contentDescription = title,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.size(64.dp).clip(MaterialTheme.shapes.small),
                                    )
                                }
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    val headlineMeta = buildList {
                                        teaType?.let { add(it) }
                                        rating?.let { add(stringResource(R.string.rating_out_of_ten, it)) }
                                        if (steepCount > 0) add("${stringResource(R.string.brewing_section)}: $steepCount")
                                    }
                                    if (headlineMeta.isNotEmpty()) {
                                        Text(
                                            headlineMeta.joinToString(" · "),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                    if (prep.isNotEmpty()) {
                                        Text(
                                            prep,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    if (note.isNotBlank()) {
                                        Text(
                                            note,
                                            style = MaterialTheme.typography.bodySmall,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    item.createdAt?.let { createdAt ->
                                        val dateFormat = DateFormat.getDateFormat(LocalContext.current)
                                        Text(
                                            dateFormat.format(Date(createdAt)),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        SessionBadge(item)
                                        if (item.publicAccess || item.blocked) {
                                            PublicStatusBadge(item.publicAccess, item.blocked)
                                        }
                                    }
                                    ErrorText(item.error)
                                }
                            }
                        }
                    }
                }
                ExtendedFloatingActionButton(
                    onClick = newSession,
                    icon = { Icon(Icons.Rounded.Add, contentDescription = stringResource(R.string.new_session)) },
                    text = { Text(stringResource(R.string.new_session), style = MaterialTheme.typography.titleMedium) },
                    modifier = Modifier.align(Alignment.BottomEnd).padding(20.dp).testTag("newSession"),
                )
            }
            if (items.isNotEmpty()) {
                SearchBar(query, { query = it }, "searchSessions") {
                    FilledTonalIconButton({ newestFirst = !newestFirst }, Modifier.size(THUMB_HEIGHT).testTag("sortSessions")) {
                        Icon(
                            if (newestFirst) Icons.Rounded.ArrowDownward else Icons.Rounded.ArrowUpward,
                            stringResource(if (newestFirst) R.string.newest_first else R.string.oldest_first),
                        )
                    }
                }
            }
        }
    }

    if (embedded) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            body(Modifier.widthIn(max = 840.dp).fillMaxWidth())
        }
    } else {
        Page(stringResource(R.string.sessions), actions = {
            TextButton(onClick = settings) { Text(stringResource(R.string.settings)) }
        }, content = body)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SessionDetails(
    session: SessionContent,
    dictionaries: Dictionaries,
    locale: String,
    edit: () -> Unit,
    delete: () -> Unit,
    back: () -> Unit,
    item: SessionItem? = null,
    photos: List<SessionPhotoRow> = emptyList(),
    resolveUrl: (String) -> String = { it },
    onShare: (() -> Unit)? = null,
) {
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    Page(stringResource(R.string.details), back, actions = {
        if (onShare != null && (item?.publicAccess == true || session.publicAccess == true) && item?.blocked != true) {
            IconButton(onClick = onShare) {
                Icon(Icons.Rounded.Share, contentDescription = stringResource(R.string.share_tasting))
            }
        }
    }, action = MainAction(stringResource(R.string.edit), "editSession", run = edit)) { modifier ->
        ScrollPage(modifier) {
            Section(session.header["nameRU"].fieldText().ifBlank { stringResource(R.string.untitled) })
            if (item != null) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    SessionBadge(item)
                    if (item.publicAccess || item.blocked) {
                        PublicStatusBadge(item.publicAccess, item.blocked)
                    }
                }
                ErrorText(item.error)
            }
            if (photos.isNotEmpty()) {
                PhotoSlotStrip(photos = photos, resolveUrl = resolveUrl, editable = false)
            }
            val header = dictionaries.fields.keys.filterNot { it in setOf("nameRU", "dryAromaDescription", "description") }
            header.forEach { key ->
                val value = session.header[key].fieldText()
                if (value.isNotBlank()) DetailField(headerLabel(key, dictionaries, locale), dictionaries.option(key, value, locale))
            }
            val dryNotes = session.header["dryAromaDescription"].fieldText()
            val dry = session.brewings.firstOrNull { it.brewingCount == 0L }
            if (dry != null || dryNotes.isNotBlank()) {
                HorizontalDivider()
                Section(stringResource(R.string.leaf_section))
                if (dryNotes.isNotBlank()) Text(dryNotes)
                dry?.aromas?.forEach { Text(dictionaries.descriptor(it.path(), locale)) }
            }
            val overallNotes = session.header["description"].fieldText()
            if (overallNotes.isNotBlank()) {
                HorizontalDivider()
                Section(stringResource(R.string.overall_section))
                Text(overallNotes)
            }
            session.brewings.filter { it.brewingCount != 0L }.sortedBy { it.brewingCount }.forEach { brew ->
                HorizontalDivider()
                Section(dictionaries.label("tasting.steep", locale).replace("{n}", brew.brewingCount.toString()))
                brew.brewingTime?.let { DetailField(stringResource(R.string.brewing_time), it) }
                brew.brewingRating?.let {
                    DetailField(stringResource(R.string.brewing_rating), stringResource(R.string.rating_out_of_ten, it.toString()))
                }
                brew.description?.let { Text(it) }
                if (brew.aromas.isNotEmpty()) DetailField(
                    stringResource(R.string.aromas),
                    brew.aromas.joinToString("\n") { dictionaries.descriptor(it.path(), locale) },
                )
                if (brew.tastes.isNotEmpty()) DetailField(
                    stringResource(R.string.tastes),
                    brew.tastes.joinToString("\n") { dictionaries.descriptor(it.path(), locale) },
                )
            }
            TextButton(onClick = { confirmDelete = true }, modifier = Modifier.testTag("deleteSession")) {
                Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
            }
        }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.delete_tasting)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    delete()
                }) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun DetailField(label: String, value: String) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shape = MaterialTheme.shapes.small,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

@Composable
internal fun SessionBadge(item: SessionItem) {
    val palette = MaterialTheme.colorScheme
    val (label, color, foreground) = when {
        item.conflict != null -> Triple(R.string.conflict, palette.tertiaryContainer, palette.onTertiaryContainer)
        item.error != null -> Triple(R.string.error, palette.errorContainer, palette.onErrorContainer)
        item.queued -> Triple(R.string.waiting, palette.secondaryContainer, palette.onSecondaryContainer)
        else -> Triple(R.string.synced, palette.primaryContainer, palette.onPrimaryContainer)
    }
    Surface(color = color, contentColor = foreground, shape = MaterialTheme.shapes.extraLarge) {
        Text(
            stringResource(label),
            Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelMedium,
        )
    }
}

@Composable
internal fun PublicStatusBadge(publicAccess: Boolean, blocked: Boolean) {
    val palette = MaterialTheme.colorScheme
    val (label, color, fg) = when {
        blocked -> Triple(R.string.public_status_blocked, palette.errorContainer, palette.onErrorContainer)
        publicAccess -> Triple(R.string.public_status_published, palette.primaryContainer, palette.onPrimaryContainer)
        else -> Triple(R.string.public_status_private, palette.surfaceVariant, palette.onSurfaceVariant)
    }
    Surface(color = color, contentColor = fg, shape = MaterialTheme.shapes.extraLarge) {
        Text(
            stringResource(label),
            Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelMedium,
        )
    }
}

@Composable
internal fun SettingsScreen(
    selectedLanguage: String,
    login: LoginView,
    status: SyncState?,
    busy: Boolean,
    error: String?,
    choose: (String) -> Unit,
    signOut: () -> Unit,
    syncNow: () -> Unit,
    delete: (String) -> Unit,
    webDeletion: () -> Unit,
    signInAgain: () -> Unit,
    back: () -> Unit,
    privacy: () -> Unit,
    embedded: Boolean = false,
    appearance: AppearanceState = AppearanceState(),
    onThemeMode: (ThemeMode) -> Unit = {},
    onDynamicColor: (Boolean) -> Unit = {},
    deviceProfile: DeviceProfile? = null,
    pendingSuggestionsCount: Int = 0,
    onOpenSuggestion: (() -> Unit)? = null,
    report: (() -> Unit)? = null,
    modelManager: ModelManager? = null,
) {
    var confirm by rememberSaveable { mutableStateOf(false) }

    val body: @Composable (Modifier) -> Unit = { modifier ->
        ScrollPage(modifier) {
            Section(stringResource(R.string.appearance))
            Choice(
                stringResource(R.string.theme),
                listOf(
                    ThemeMode.SYSTEM.name to stringResource(R.string.theme_system),
                    ThemeMode.LIGHT.name to stringResource(R.string.theme_light),
                    ThemeMode.DARK.name to stringResource(R.string.theme_dark),
                ),
                appearance.mode.name, "theme",
            ) { onThemeMode(ThemeMode.valueOf(it)) }
            Choice(
                stringResource(R.string.language),
                listOf("" to stringResource(R.string.system_language), "ru" to "Русский", "en" to "English", "zh" to "简体中文"),
                selectedLanguage, "language", choose,
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.dynamic_color), modifier = Modifier.weight(1f))
                    Switch(checked = appearance.dynamicColor, onCheckedChange = onDynamicColor)
                }
            }
            if (login.account != null) {
                HorizontalDivider()
                Section(stringResource(R.string.account))
                Text(login.account.email)
                if (!login.canSync) {
                    OutlinedButton(onClick = signInAgain) { Text(stringResource(R.string.sign_in_again)) }
                }
                OutlinedButton(enabled = !busy, onClick = signOut) { Text(stringResource(R.string.sign_out)) }
                HorizontalDivider()
                Section(stringResource(R.string.sync))
                Text(lastSync(status))
                ErrorText(status?.error)
                Button(enabled = login.canSync, onClick = syncNow) { Text(stringResource(R.string.sync_now)) }
                if (onOpenSuggestion != null) {
                    HorizontalDivider()
                    OutlinedButton(onClick = onOpenSuggestion, modifier = Modifier.testTag("openSuggestion")) {
                        Text(stringResource(R.string.suggest_descriptor))
                    }
                    if (pendingSuggestionsCount > 0) {
                        Text(
                            stringResource(R.string.pending_suggestions_count, pendingSuggestionsCount),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                HorizontalDivider()
                OutlinedButton(enabled = !busy && login.canSync, onClick = { confirm = true }) {
                    Text(stringResource(R.string.delete_account), color = MaterialTheme.colorScheme.error)
                }
                ErrorText(error)
                TextButton(onClick = webDeletion) { Text(stringResource(R.string.deletion_web)) }
            }
            if (deviceProfile != null) Advanced(deviceProfile, modelManager)
            if (report != null) {
                TextButton(onClick = report) { Text(stringResource(R.string.report_problem)) }
            }
            TextButton(onClick = privacy) { Text(stringResource(R.string.privacy_policy)) }
            Text(stringResource(R.string.version, BuildConfig.VERSION_NAME), style = MaterialTheme.typography.bodySmall)
        }
    }

    if (embedded) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            body(Modifier.widthIn(max = 840.dp).fillMaxWidth())
        }
    } else {
        Page(stringResource(R.string.settings), back, content = body)
    }

    if (confirm) {
        var password by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { if (!busy) confirm = false },
            title = { Text(stringResource(R.string.delete_account)) },
            text = {
                Column {
                    Text(stringResource(R.string.delete_account_confirmation))
                    PasswordField(password, { password = it })
                    ErrorText(error)
                }
            },
            confirmButton = {
                TextButton(enabled = password.isNotEmpty() && !busy, onClick = { delete(password) }) {
                    Text(stringResource(R.string.delete_account))
                }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = { confirm = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun Advanced(profile: DeviceProfile, manager: ModelManager?) {
    var open by rememberSaveable { mutableStateOf(false) }
    val downloads = rememberCoroutineScope()
    HorizontalDivider()
    Row(
        Modifier.toggleable(open, role = Role.Switch) { open = it }.thumb().testTag("advanced"),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Section(stringResource(R.string.advanced))
        Icon(if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null)
    }
    if (open) {
        Text(stringResource(R.string.voice_tier_section), style = MaterialTheme.typography.titleMedium)
        Text(
            stringResource(
                when (profile.tier) {
                    DeviceTier.SERVER_ONLY -> R.string.voice_tier_server
                    DeviceTier.HYBRID_ARM64 -> R.string.voice_tier_hybrid
                    DeviceTier.FLAGSHIP_ARM64 -> R.string.voice_tier_local
                },
            ),
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            stringResource(if (profile.speechModelReady) R.string.voice_model_status_ready else R.string.voice_model_status_missing),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (manager != null) ModelManagerSection(manager, profile, downloads)
    }
}

@Composable
internal fun lastSync(status: SyncState?): String {
    val context = LocalContext.current
    val date = Date(status?.lastSync ?: return stringResource(R.string.never_synced))
    val time = DateFormat.getDateFormat(context).format(date) + " " + DateFormat.getTimeFormat(context).format(date)
    return stringResource(R.string.last_sync, time)
}

@Composable
internal fun ConflictScreen(
    mine: SessionContent?,
    site: SessionContent?,
    dictionaries: Dictionaries,
    locale: String,
    choose: (Boolean) -> Unit,
    back: () -> Unit,
) {
    Page(stringResource(R.string.conflict), back, actions = {}) { modifier ->
        Column(modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(Modifier.weight(1f).verticalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Comparison(Modifier.weight(1f), stringResource(R.string.my_version), mine, dictionaries, locale)
                Comparison(Modifier.weight(1f), stringResource(R.string.site_version), site, dictionaries, locale)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = { choose(true) }, modifier = Modifier.weight(1f).heightIn(min = THUMB_HEIGHT).testTag("keepMine")) {
                    Text(stringResource(R.string.keep_mine))
                }
                OutlinedButton(onClick = { choose(false) }, modifier = Modifier.weight(1f).heightIn(min = THUMB_HEIGHT).testTag("keepSite")) {
                    Text(stringResource(R.string.keep_site))
                }
            }
        }
    }
}

@Composable
private fun Comparison(modifier: Modifier, title: String, session: SessionContent?, dictionaries: Dictionaries, locale: String) {
    ElevatedCard(modifier) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Section(title)
            if (session == null) Text(stringResource(R.string.deleted_tasting))
            else {
                if (session.header.isEmpty() && session.brewings.isEmpty()) Text(stringResource(R.string.untitled))
                dictionaries.fields.keys.forEach { key ->
                    val value = session.header[key].fieldText()
                    if (value.isNotEmpty()) {
                        Text(headerLabel(key, dictionaries, locale), style = MaterialTheme.typography.labelMedium)
                        Text(dictionaries.option(key, value, locale))
                    }
                }
                session.brewings.sortedBy { it.brewingCount }.forEach { brew ->
                    HorizontalDivider()
                    val label = if (brew.brewingCount == 0L) dictionaries.label("tasting.dryAroma", locale)
                    else dictionaries.label("tasting.steep", locale).replace("{n}", brew.brewingCount.toString())
                    Text(label, style = MaterialTheme.typography.titleSmall)
                    brew.brewingTime?.let { Text(it) }
                    brew.brewingRating?.let { Text("$it/10") }
                    brew.description?.let { Text(it) }
                    brew.aromas.forEach { Text(dictionaries.descriptor(it.path(), locale)) }
                    brew.tastes.forEach { Text(dictionaries.descriptor(it.path(), locale)) }
                }
            }
        }
    }
}
