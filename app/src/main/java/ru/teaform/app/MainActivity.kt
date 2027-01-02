package ru.teaform.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import ru.teaform.app.data.HttpFailure
import ru.teaform.app.data.LoginView
import ru.teaform.app.data.PublicTastingRow
import ru.teaform.app.data.SessionContent
import ru.teaform.app.data.SessionItem
import ru.teaform.app.data.SessionRow
import ru.teaform.app.data.format
import ru.teaform.app.ui.LinkStatus
import ru.teaform.app.ui.link
import ru.teaform.app.ui.ConflictScreen
import ru.teaform.app.ui.ExploreScreen
import ru.teaform.app.ui.Page
import ru.teaform.app.ui.PublicTastingDetailScreen
import ru.teaform.app.ui.RegisterScreen
import ru.teaform.app.ui.ResetPasswordScreen
import ru.teaform.app.ui.ScrollPage
import ru.teaform.app.ui.SessionDetails
import ru.teaform.app.ui.SessionEditor
import ru.teaform.app.ui.SessionsScreen
import ru.teaform.app.ui.SettingsScreen
import ru.teaform.app.ui.SignInScreen
import ru.teaform.app.ui.SuggestionDialog
import ru.teaform.app.ui.TeaMap
import ru.teaform.app.ui.TeaMapScreen
import ru.teaform.app.ui.rememberMapPlace
import ru.teaform.app.ui.theme.MainTab
import ru.teaform.app.ui.theme.TeaAdaptiveShell
import ru.teaform.app.ui.theme.TeaTheme
import ru.teaform.app.ui.theme.isExpandedWidth
import java.io.IOException
import java.util.UUID

sealed interface DeepLink {
    data class VkCode(val code: String) : DeepLink
    data class VkError(val code: String) : DeepLink
    data class ResetToken(val token: String) : DeepLink
}

/** Hosts the adaptive account, tasting, explore, and settings navigation. */
class MainActivity : ComponentActivity() {
    private val deepLinks = MutableStateFlow<DeepLink?>(null)

    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(AppLanguage(newBase).override(newBase))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) parseDeepLink(intent)?.let { deepLinks.value = it }
        val graph = (application as TeaApplication).graph
        setContent {
            val appearance by graph.appearance.state.collectAsState()
            TeaTheme(appearance) {
                val login by graph.accounts.login.collectAsState()
                val pendingLink by deepLinks.collectAsState()
                key(login.account?.id) {
                    Navigation(
                        graph = graph,
                        login = login,
                        pendingLink = pendingLink,
                        consumeDeepLink = { deepLinks.value = null },
                        openBrowser = { url -> openInCustomTab(this, url) },
                        shareText = { text -> shareLink(this, text) },
                        chooseLanguage = { tag ->
                            if (tag != graph.language.selected()) {
                                graph.language.choose(tag)
                                recreate()
                            }
                        },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        parseDeepLink(intent)?.let { deepLinks.value = it }
    }

    private fun parseDeepLink(intent: Intent?): DeepLink? {
        val data: Uri = intent?.data ?: return null
        if (data.scheme == "teaform" && data.host == "oauth" && data.path?.startsWith("/vk") == true) {
            val code = data.getQueryParameter("code")
            val err = data.getQueryParameter("error")
            return when {
                !code.isNullOrBlank() -> DeepLink.VkCode(code)
                !err.isNullOrBlank() -> DeepLink.VkError(err)
                else -> null
            }
        }
        if (data.scheme == "https" && data.host == "teaform.ru" && data.path?.contains("reset-password") == true) {
            val token = data.getQueryParameter("token")
            if (!token.isNullOrBlank()) return DeepLink.ResetToken(token)
        }
        return null
    }
}

private fun openInCustomTab(context: Context, url: String) {
    val uri = url.toUri()
    try {
        CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(context, uri)
    } catch (_: Exception) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, uri))
        } catch (_: Exception) {
            // No browser installed
        }
    }
}

private fun shareLink(context: Context, url: String) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, url)
    }
    context.startActivity(Intent.createChooser(send, null))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Navigation(
    graph: AppGraph,
    login: LoginView,
    pendingLink: DeepLink?,
    consumeDeepLink: () -> Unit,
    openBrowser: (String) -> Unit,
    shareText: (String) -> Unit,
    chooseLanguage: (String) -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val nav = rememberNavController()
    val scope = rememberCoroutineScope()
    val locale = graph.language.apiLanguage()
    val prefix = if (locale == "ru") "" else "/$locale"
    fun siteUrl(path: String) = "https://teaform.ru$prefix/$path"
    val owner = login.account?.id
    val sessions = if (owner == null) null else
        remember(owner) { graph.store.sessions(owner) }.collectAsState(emptyList<SessionItem>())
    val suggestions = if (owner == null) null else
        remember(owner) { graph.store.suggestions(owner) }.collectAsState(emptyList())
    val publicFeed by remember { graph.store.publicFeed() }.collectAsState(emptyList())
    val appearance by graph.appearance.state.collectAsState()
    val online by graph.online.collectAsState(true)
    val answering by graph.server.answering.collectAsState()
    val lifecycle = LocalLifecycleOwner.current
    LaunchedEffect(lifecycle, online) {
        if (online) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { graph.server.watch { graph.accounts.isRegistrationOpen() } }
    }

    fun rows() = sessions?.value.orEmpty()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var infoMessage by remember { mutableStateOf<String?>(null) }
    var registrationOpen by remember { mutableStateOf(true) }
    var showSuggestionDialog by remember { mutableStateOf(false) }
    var selectedTab by rememberSaveable { mutableStateOf(MainTab.SESSIONS) }
    var selectedWideSessionId by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedWidePublicId by rememberSaveable { mutableStateOf<String?>(null) }
    var resetTokenArg by rememberSaveable { mutableStateOf<String?>(null) }

    fun request(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        infoMessage = null
        scope.launch {
            try {
                action()
            } catch (failure: HttpFailure) {
                error = failure.message
            } catch (_: IOException) {
                error = "network_error"
            } catch (_: SerializationException) {
                error = "invalid_response"
            } finally {
                busy = false
            }
        }
    }

    fun open(route: String) {
        error = null
        infoMessage = null
        nav.navigate(route) { launchSingleTop = true }
    }

    val back: () -> Unit = {
        error = null
        infoMessage = null
        nav.popBackStack()
    }

    LaunchedEffect(pendingLink) {
        when (pendingLink) {
            is DeepLink.VkCode -> {
                consumeDeepLink()
                request {
                    val signedIn = graph.accounts.signInWithVkCode(pendingLink.code)
                    graph.sync.now()
                    if (signedIn.id == owner) back()
                }
            }
            is DeepLink.VkError -> {
                consumeDeepLink()
                error = resources.getString(
                    if (pendingLink.code == "closed") R.string.vk_auth_closed else R.string.vk_auth_failed,
                )
            }
            is DeepLink.ResetToken -> {
                consumeDeepLink()
                resetTokenArg = pendingLink.token
                open("resetPassword")
            }
            null -> Unit
        }
    }

    val startDestination = if (owner == null) "signIn" else "main"
    NavHost(nav, startDestination = startDestination) {
        composable("signIn") {
            SignInScreen(
                busy = busy,
                error = error,
                signIn = { email, password ->
                    request {
                        val signedIn = graph.accounts.signIn(email, password)
                        graph.sync.now()
                        if (signedIn.id == owner) back()
                    }
                },
                signUp = { open("register") },
                reset = {
                    resetTokenArg = null
                    open("resetPassword")
                },
                settings = { open("settingsStandalone") },
                privacy = { openBrowser(siteUrl("privacy")) },
                back = back.takeIf { owner != null },
                signInWithVk = { request { openBrowser(graph.accounts.vkStartUrl()) } },
            )
        }
        composable("register") {
            RegisterScreen(
                busy = busy,
                error = error,
                registrationOpen = registrationOpen,
                onCheckOpen = {
                    scope.launch { registrationOpen = graph.accounts.isRegistrationOpen() }
                },
                onRegister = { name, email, password ->
                    request {
                        graph.accounts.signUp(name, email, password)
                        graph.sync.now()
                    }
                },
                onSignInWithVk = { request { openBrowser(graph.accounts.vkStartUrl()) } },
                onPrivacy = { openBrowser(siteUrl("privacy")) },
                onBack = back,
            )
        }
        composable("resetPassword") {
            ResetPasswordScreen(
                initialToken = resetTokenArg,
                busy = busy,
                error = error,
                statusMessage = infoMessage,
                onRequestReset = { email ->
                    request {
                        infoMessage = graph.accounts.requestPasswordReset(email)
                    }
                },
                onConfirmReset = { token, newPassword ->
                    request {
                        infoMessage = graph.accounts.confirmPasswordReset(token, newPassword)
                        resetTokenArg = null
                    }
                },
                onBackToSignIn = back,
            )
        }
        composable("settingsStandalone") {
            val status = if (owner == null) null else {
                val value by remember(owner) { graph.store.status(owner) }.collectAsState(null)
                value
            }
            SettingsScreen(
                selectedLanguage = graph.language.selected(),
                login = login,
                status = status,
                busy = busy,
                error = error,
                choose = chooseLanguage,
                signOut = { request { graph.accounts.signOut() } },
                syncNow = { graph.sync.now() },
                delete = { password -> request { graph.accounts.delete(password) } },
                webDeletion = { openBrowser(siteUrl("account-delete")) },
                signInAgain = { open("signIn") },
                back = back,
                privacy = { openBrowser(siteUrl("privacy")) },
                appearance = appearance,
                onThemeMode = { graph.appearance.setMode(it) },
                onDynamicColor = { graph.appearance.setDynamicColor(it) },
                deviceProfile = graph.deviceProfile,
                pendingSuggestionsCount = suggestions?.value?.size ?: 0,
                onOpenSuggestion = if (owner != null) ({ showSuggestionDialog = true }) else null,
                report = { reportProblem(context) },
                modelManager = graph.models,
            )
        }
        composable("main") {
            val currentOwner = owner ?: return@composable
            val status by remember(currentOwner) { graph.store.status(currentOwner) }.collectAsState(null)
            var refreshingSessions by remember { mutableStateOf(false) }
            var refreshingExplore by remember { mutableStateOf(false) }
            val wide = isExpandedWidth()
            val map = produceState<TeaMap?>(null, selectedTab) {
                if (selectedTab == MainTab.MAP) value = withContext(Dispatchers.Default) { graph.teaMap.also { it.land } }
            }.value
            val mapPlace = map?.let { rememberMapPlace(it) }

            LaunchedEffect(selectedTab) {
                if (selectedTab == MainTab.EXPLORE && publicFeed.isEmpty()) {
                    refreshingExplore = true
                    graph.accounts.refreshPublicFeed()
                    refreshingExplore = false
                }
            }

            TeaAdaptiveShell(
                selectedTab = selectedTab,
                onSelectTab = { selectedTab = it },
                topBar = {
                    TopAppBar(
                        title = {
                            Text(
                                stringResource(selectedTab.labelRes),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                        actions = {
                            LinkStatus(link(online, answering), status) {
                                graph.accounts.isRegistrationOpen()
                                if (login.canSync && graph.server.answering.value == true) graph.sync.refresh()
                            }
                        },
                    )
                },
            ) { contentModifier ->
                when (selectedTab) {
                    MainTab.SESSIONS -> {
                        val listContent: @Composable (Modifier) -> Unit = { listMod ->
                            Box(listMod) {
                                SessionsScreen(
                                    items = rows(),
                                    needsSignIn = !login.canSync,
                                    signIn = { open("signIn") },
                                    newSession = { open("new") },
                                    open = { item ->
                                        if (item.conflict != null) {
                                            open("conflict/${Uri.encode(item.id)}")
                                        } else if (wide) {
                                            selectedWideSessionId = item.id
                                        } else {
                                            open("session/${Uri.encode(item.id)}")
                                        }
                                    },
                                    settings = { selectedTab = MainTab.SETTINGS },
                                    online = online,
                                    syncError = status?.error,
                                    refreshing = refreshingSessions,
                                    refresh = {
                                        if (!refreshingSessions) {
                                            refreshingSessions = true
                                            scope.launch {
                                                try {
                                                    graph.sync.refresh()
                                                } finally {
                                                    refreshingSessions = false
                                                }
                                            }
                                        }
                                    },
                                    embedded = true,
                                    resolveUrl = graph.accounts::resolveMediaUrl,
                                    dictionaries = graph.dictionaries,
                                    locale = locale,
                                )
                            }
                        }
                        if (wide) {
                            val selectedItem = rows().firstOrNull { it.id == selectedWideSessionId } ?: rows().firstOrNull()
                            Row(contentModifier) {
                                listContent(Modifier.weight(0.45f).fillMaxHeight())
                                VerticalDivider()
                                Box(Modifier.weight(0.55f).fillMaxHeight()) {
                                    if (selectedItem != null && selectedItem.content() != null) {
                                        val selectedPhotos by remember(currentOwner, selectedItem.id) {
                                            graph.store.photos(currentOwner, selectedItem.id)
                                        }.collectAsState(emptyList())
                                        SessionDetails(
                                            session = selectedItem.content()!!,
                                            dictionaries = graph.dictionaries,
                                            locale = locale,
                                            edit = { open("edit/${Uri.encode(selectedItem.id)}") },
                                            delete = {
                                                scope.launch {
                                                    graph.store.save(currentOwner, selectedItem.id, null)
                                                    graph.sync.now()
                                                    selectedWideSessionId = null
                                                }
                                            },
                                            back = { selectedWideSessionId = null },
                                            item = selectedItem,
                                            photos = selectedPhotos,
                                            resolveUrl = graph.accounts::resolveMediaUrl,
                                            onShare = {
                                                val target = selectedItem.slug?.takeIf(String::isNotBlank) ?: selectedItem.id
                                                shareText(siteUrl("blog/$target"))
                                            },
                                        )
                                    }
                                }
                            }
                        } else {
                            listContent(contentModifier)
                        }
                    }
                    MainTab.EXPLORE -> {
                        val exploreList: @Composable (Modifier) -> Unit = { mod ->
                            ExploreScreen(
                                items = publicFeed,
                                dictionaries = graph.dictionaries,
                                locale = locale,
                                online = online,
                                refreshing = refreshingExplore,
                                resolveUrl = graph.accounts::resolveMediaUrl,
                                onRefresh = { teaType ->
                                    if (!refreshingExplore) {
                                        refreshingExplore = true
                                        scope.launch {
                                            try {
                                                graph.accounts.refreshPublicFeed(teaType)
                                            } finally {
                                                refreshingExplore = false
                                            }
                                        }
                                    }
                                },
                                onOpen = { row ->
                                    if (wide) selectedWidePublicId = row.sessionId
                                    else open("public/${Uri.encode(row.sessionId)}")
                                },
                                modifier = mod,
                            )
                        }
                        if (wide) {
                            val selectedPub = publicFeed.firstOrNull { it.sessionId == selectedWidePublicId } ?: publicFeed.firstOrNull()
                            Row(contentModifier) {
                                exploreList(Modifier.weight(0.45f).fillMaxHeight())
                                VerticalDivider()
                                Box(Modifier.weight(0.55f).fillMaxHeight()) {
                                    if (selectedPub != null) {
                                        PublicDetailLoader(selectedPub, graph, locale, ::siteUrl, shareText) {
                                            selectedWidePublicId = null
                                        }
                                    }
                                }
                            }
                        } else {
                            exploreList(contentModifier)
                        }
                    }
                    MainTab.MAP -> {
                        if (map != null && mapPlace != null) TeaMapScreen(map, locale, openBrowser, contentModifier, mapPlace)
                    }
                    MainTab.SETTINGS -> {
                        SettingsScreen(
                            selectedLanguage = graph.language.selected(),
                            login = login,
                            status = status,
                            busy = busy,
                            error = error,
                            choose = chooseLanguage,
                            signOut = { request { graph.accounts.signOut() } },
                            syncNow = { graph.sync.now() },
                            delete = { password -> request { graph.accounts.delete(password) } },
                            webDeletion = { openBrowser(siteUrl("account-delete")) },
                            signInAgain = { open("signIn") },
                            back = { selectedTab = MainTab.SESSIONS },
                            privacy = { openBrowser(siteUrl("privacy")) },
                            embedded = true,
                            appearance = appearance,
                            onThemeMode = { graph.appearance.setMode(it) },
                            onDynamicColor = { graph.appearance.setDynamicColor(it) },
                            deviceProfile = graph.deviceProfile,
                            pendingSuggestionsCount = suggestions?.value?.size ?: 0,
                            onOpenSuggestion = { showSuggestionDialog = true },
                            report = { reportProblem(context) },
                            modelManager = graph.models,
                        )
                    }
                }
            }
        }
        composable("public/{id}") { entry ->
            val id = Uri.decode(entry.arguments?.getString("id").orEmpty())
            val summary = publicFeed.firstOrNull { it.sessionId == id }
            if (summary != null) {
                PublicDetailLoader(summary, graph, locale, ::siteUrl, shareText, back)
            } else {
                Page(stringResource(R.string.explore), back) { mod ->
                    ScrollPage(mod) { Text(stringResource(R.string.explore_empty)) }
                }
            }
        }
        composable("new") {
            val currentOwner = owner ?: return@composable
            val newId = rememberSaveable { UUID.randomUUID().toString() }
            val sessionPhotos by remember(currentOwner, newId) {
                graph.store.photos(currentOwner, newId)
            }.collectAsState(emptyList())
            val voiceNotes by remember(currentOwner, newId) {
                graph.store.voiceNotes(currentOwner, newId)
            }.collectAsState(emptyList())
            SessionEditor(
                openLink = openBrowser,
                initial = SessionContent(),
                dictionaries = graph.dictionaries,
                locale = locale,
                save = { content ->
                    scope.launch {
                        graph.store.save(currentOwner, newId, content)
                        graph.sync.now()
                        back()
                    }
                },
                delete = null,
                back = back,
                history = rows().mapNotNull { it.content() },
                sessionId = newId,
                owner = currentOwner,
                photos = sessionPhotos,
                resolveUrl = graph.accounts::resolveMediaUrl,
                onStagePhoto = { kind, file ->
                    scope.launch { graph.store.stagePhoto(currentOwner, newId, kind, file.absolutePath) }
                },
                onRemovePhoto = { kind ->
                    scope.launch { graph.store.markPhotoRemoved(currentOwner, newId, kind) }
                },
                voiceNotes = voiceNotes,
                online = online,
                canExtract = login.canSync,
                onSaveVoiceNote = { note -> scope.launch { graph.store.saveVoiceNote(note) } },
                onDeleteVoiceNote = { note -> scope.launch { graph.store.deleteVoiceNote(note) } },
                onExtractVoice = { parts -> graph.accounts.extract(parts) },
                onSuggestDescriptor = { showSuggestionDialog = true },
            )
        }
        composable("session/{id}") { entry ->
            val currentOwner = owner ?: return@composable
            val id = Uri.decode(entry.arguments?.getString("id").orEmpty())
            val item = rows().firstOrNull { it.id == id }
            val content = item?.content()
            val sessionPhotos by remember(currentOwner, id) {
                graph.store.photos(currentOwner, id)
            }.collectAsState(emptyList())
            if (content == null) {
                Page(stringResource(R.string.details), back) { mod ->
                    ScrollPage(mod) { Text(stringResource(R.string.deleted_tasting)) }
                }
            } else {
                SessionDetails(
                    session = content,
                    dictionaries = graph.dictionaries,
                    locale = locale,
                    edit = { open("edit/${Uri.encode(id)}") },
                    delete = {
                        scope.launch {
                            graph.store.save(currentOwner, id, null)
                            graph.sync.now()
                            back()
                        }
                    },
                    back = back,
                    item = item,
                    photos = sessionPhotos,
                    resolveUrl = graph.accounts::resolveMediaUrl,
                    onShare = {
                        val target = item.slug?.takeIf(String::isNotBlank) ?: id
                        shareText(siteUrl("blog/$target"))
                    },
                )
            }
        }
        composable("edit/{id}") { entry ->
            val currentOwner = owner ?: return@composable
            val id = Uri.decode(entry.arguments?.getString("id").orEmpty())
            var loaded by remember(currentOwner, id) { mutableStateOf<SessionRow?>(null) }
            var ready by remember(currentOwner, id) { mutableStateOf(false) }
            val sessionPhotos by remember(currentOwner, id) {
                graph.store.photos(currentOwner, id)
            }.collectAsState(emptyList())
            val voiceNotes by remember(currentOwner, id) {
                graph.store.voiceNotes(currentOwner, id)
            }.collectAsState(emptyList())
            LaunchedEffect(currentOwner, id) {
                loaded = graph.store.row(currentOwner, id)
                ready = true
            }
            val current = loaded
            if (!ready) {
                Page(stringResource(R.string.details), back) {}
            } else if (current?.content() == null) {
                Page(stringResource(R.string.details), back) { mod ->
                    ScrollPage(mod) { Text(stringResource(R.string.deleted_tasting)) }
                }
            } else {
                val initialContent = current.content()!!.copy(publicAccess = current.publicAccess)
                SessionEditor(
                    openLink = openBrowser,
                    initial = initialContent,
                    dictionaries = graph.dictionaries,
                    locale = locale,
                    save = { content ->
                        scope.launch {
                            graph.store.save(currentOwner, id, content, editing = current)
                            graph.sync.now()
                            back()
                        }
                    },
                    delete = {
                        scope.launch {
                            graph.store.save(currentOwner, id, null, editing = current)
                            graph.sync.now()
                            nav.popBackStack("main", inclusive = false)
                        }
                    },
                    back = back,
                    history = rows().mapNotNull { it.content() },
                    sessionId = id,
                    owner = currentOwner,
                    blocked = current.blocked,
                    photos = sessionPhotos,
                    resolveUrl = graph.accounts::resolveMediaUrl,
                    onStagePhoto = { kind, file ->
                        scope.launch { graph.store.stagePhoto(currentOwner, id, kind, file.absolutePath) }
                    },
                    onRemovePhoto = { kind ->
                        scope.launch { graph.store.markPhotoRemoved(currentOwner, id, kind) }
                    },
                    voiceNotes = voiceNotes,
                    online = online,
                    canExtract = login.canSync,
                    onSaveVoiceNote = { note -> scope.launch { graph.store.saveVoiceNote(note) } },
                    onDeleteVoiceNote = { note -> scope.launch { graph.store.deleteVoiceNote(note) } },
                    onExtractVoice = { parts -> graph.accounts.extract(parts) },
                    onSuggestDescriptor = { showSuggestionDialog = true },
                )
            }
        }
        composable("conflict/{id}") { entry ->
            val currentOwner = owner ?: return@composable
            val id = Uri.decode(entry.arguments?.getString("id").orEmpty())
            val item = rows().firstOrNull { it.id == id }
            if (item?.conflict == null) {
                LaunchedEffect(Unit) { back() }
            } else {
                ConflictScreen(
                    mine = item.content(),
                    site = item.siteVersion(),
                    dictionaries = graph.dictionaries,
                    locale = locale,
                    choose = { keepMine ->
                        scope.launch {
                            graph.store.resolve(currentOwner, id, keepMine)
                            graph.sync.now()
                            back()
                        }
                    },
                    back = back,
                )
            }
        }
    }

    if (showSuggestionDialog) {
        SuggestionDialog(
            onSubmit = { text ->
                val sent = graph.accounts.submitSuggestion(text)
                if (!sent) graph.sync.now()
                sent
            },
            onDismiss = { showSuggestionDialog = false },
        )
    }
}

@Composable
private fun PublicDetailLoader(
    summary: PublicTastingRow,
    graph: AppGraph,
    locale: String,
    siteUrl: (String) -> String,
    shareText: (String) -> Unit,
    onBack: () -> Unit,
) {
    var detail by remember(summary.sessionId) {
        mutableStateOf(summary.detailPayload?.let { runCatching { format.decodeFromString<SessionContent>(it) }.getOrNull() })
    }
    var loading by remember(summary.sessionId) { mutableStateOf(detail == null) }
    LaunchedEffect(summary.sessionId) {
        loading = true
        val loaded = graph.accounts.loadPublicDetail(summary.sessionId)
        if (loaded != null) detail = loaded
        loading = false
    }
    PublicTastingDetailScreen(
        summary = summary,
        detail = detail,
        loading = loading,
        dictionaries = graph.dictionaries,
        locale = locale,
        resolveUrl = graph.accounts::resolveMediaUrl,
        onShare = {
            val target = summary.slug?.takeIf(String::isNotBlank) ?: summary.sessionId
            shareText(siteUrl("blog/$target"))
        },
        onBack = onBack,
    )
}
