package ru.teaform.app

import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationException
import ru.teaform.app.data.HttpFailure
import ru.teaform.app.data.LoginView
import ru.teaform.app.data.SessionContent
import ru.teaform.app.data.SessionItem
import ru.teaform.app.data.SessionRow
import ru.teaform.app.data.format
import ru.teaform.app.ui.ConflictScreen
import ru.teaform.app.ui.Page
import ru.teaform.app.ui.ScrollPage
import ru.teaform.app.ui.SessionEditor
import ru.teaform.app.ui.SessionDetails
import ru.teaform.app.ui.SessionsScreen
import ru.teaform.app.ui.SettingsScreen
import ru.teaform.app.ui.SignInScreen
import java.io.IOException
import java.util.UUID

/** Hosts the account and tasting navigation with localized day and night themes. */
class MainActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(AppLanguage(newBase).override(newBase))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val graph = (application as TeaApplication).graph
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) teaDarkColors else teaColors) {
                val login by graph.accounts.login.collectAsState()
                key(login.account?.id) {
                    Navigation(graph, login) { tag ->
                        if (tag != graph.language.selected()) {
                            graph.language.choose(tag)
                            recreate()
                        }
                    }
                }
            }
        }
    }
}

private val teaColors = lightColorScheme(
    primary = Color(0xFF315A45),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDAEDDE),
    onPrimaryContainer = Color(0xFF173927),
    secondary = Color(0xFF665822),
    secondaryContainer = Color(0xFFF1E6B9),
    onSecondaryContainer = Color(0xFF493C10),
    tertiary = Color(0xFF775048),
    tertiaryContainer = Color(0xFFF7DDD6),
    onTertiaryContainer = Color(0xFF552822),
    background = Color(0xFFFAF8EF),
    surface = Color(0xFFFAF8EF),
    surfaceContainer = Color(0xFFF0EDE2),
    onSurface = Color(0xFF222A23),
)

private val teaDarkColors = darkColorScheme(
    primary = Color(0xFFA9D6B8),
    onPrimary = Color(0xFF103726),
    primaryContainer = Color(0xFF254B37),
    onPrimaryContainer = Color(0xFFD3F0DB),
    secondary = Color(0xFFDBCD91),
    secondaryContainer = Color(0xFF514419),
    onSecondaryContainer = Color(0xFFF4E6AD),
    tertiary = Color(0xFFF2B8AB),
    tertiaryContainer = Color(0xFF683C33),
    onTertiaryContainer = Color(0xFFFFDAD1),
    background = Color(0xFF151C17),
    surface = Color(0xFF151C17),
    surfaceContainer = Color(0xFF1E2921),
    onSurface = Color(0xFFE2EAE0),
    onSurfaceVariant = Color(0xFFC1CFC1),
)

@Composable
private fun Navigation(graph: AppGraph, login: LoginView, chooseLanguage: (String) -> Unit) {
    val nav = rememberNavController()
    val scope = rememberCoroutineScope()
    val uri = LocalUriHandler.current
    val locale = graph.language.apiLanguage()
    val prefix = if (locale == "ru") "" else "/$locale"
    fun link(path: String) = uri.openUri("https://teaform.ru$prefix/$path")
    val owner = login.account?.id
    val sessions = if (owner == null) null else
        remember(owner) { graph.store.sessions(owner) }.collectAsState(emptyList<SessionItem>())
    fun rows() = sessions?.value.orEmpty()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun request(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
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
        nav.navigate(route) { launchSingleTop = true }
    }

    val back: () -> Unit = { error = null; nav.popBackStack() }
    NavHost(nav, startDestination = if (owner == null) "signIn" else "sessions") {
        composable("signIn") {
            SignInScreen(busy, error, { email, password ->
                request {
                    val signedIn = graph.accounts.signIn(email, password)
                    graph.sync.now()
                    if (signedIn.id == owner) back()
                }
            }, { link("sign-up") }, { link("reset-password") }, { open("settings") }, { link("privacy") }, back.takeIf { owner != null })
        }
        composable("settings") {
            val status = if (owner == null) null else {
                val value by remember(owner) { graph.store.status(owner) }.collectAsState(null)
                value
            }
            SettingsScreen(graph.language.selected(), login, status, busy, error, chooseLanguage,
                { request { graph.accounts.signOut() } }, graph.sync::now,
                { password -> request { graph.accounts.delete(password) } }, { link("account/delete") },
                { open("signIn") }, back, { link("privacy") })
        }
        if (owner != null) {
            composable("sessions") {
                val online by graph.online.collectAsState(true)
                val status by remember(owner) { graph.store.status(owner) }.collectAsState(null)
                var refreshing by remember { mutableStateOf(false) }
                SessionsScreen(rows(), !login.canSync, { open("signIn") }, { open("new") }, { item ->
                    val route = if (item.conflict == null && item.payload != null) "details" else "conflict"
                    open("$route/${Uri.encode(item.id)}")
                }, { open("settings") }, online, status?.error, refreshing) {
                    if (online && login.canSync && !refreshing) {
                        refreshing = true
                        scope.launch {
                            try {
                                graph.sync.refresh()
                            } finally {
                                refreshing = false
                            }
                        }
                    }
                }
            }
            composable("details/{id}") { entry ->
                val id = checkNotNull(entry.arguments?.getString("id"))
                val item = rows().firstOrNull { it.id == id }
                val content = remember(item?.payload) { item?.content() }
                if (item != null && content != null && item.conflict == null) {
                    SessionDetails(content, graph.dictionaries, locale, { open("editor/${Uri.encode(id)}") }, {
                        request {
                            val snapshot = graph.store.row(owner, id)
                            if (snapshot?.payload == item.payload) {
                                graph.store.save(owner, id, null, snapshot)
                                graph.sync.now()
                                back()
                            }
                        }
                    }, back, item)
                } else if (item != null) {
                    Page(stringResource(R.string.details), back) { modifier ->
                        ScrollPage(modifier) {
                            if (item.conflict != null) {
                                androidx.compose.material3.Button(onClick = { open("conflict/${Uri.encode(id)}") }) {
                                    Text(stringResource(R.string.conflict))
                                }
                            } else Text(stringResource(R.string.deleted_tasting))
                        }
                    }
                } else {
                    Page(stringResource(R.string.details), back) { modifier ->
                        ScrollPage(modifier) { Text(stringResource(R.string.deleted_tasting)) }
                    }
                }
            }
            composable("new") {
                val rows = rows()
                EditorDestination(graph, owner, null, locale, back, ::request,
                    remember(rows) { rows.mapNotNull { it.content() } })
            }
            composable("editor/{id}") { entry ->
                val id = checkNotNull(entry.arguments?.getString("id"))
                val rows = rows()
                EditorDestination(graph, owner, id, locale, back, ::request,
                    remember(rows, id) { rows.filterNot { it.id == id }.mapNotNull { it.content() } })
            }
            composable("conflict/{id}") { entry ->
                val id = checkNotNull(entry.arguments?.getString("id"))
                val conflict = rows().firstOrNull { it.id == id && it.conflict != null }
                if (conflict != null) {
                    ConflictScreen(conflict.content(), conflict.siteVersion(), graph.dictionaries, locale, { local ->
                        request {
                            graph.store.resolve(owner, id, local)
                            if (local) graph.sync.now()
                            back()
                        }
                    }, back)
                } else {
                    Page(stringResource(R.string.conflict), back) {}
                }
            }
        }
    }
}


@Composable
private fun EditorDestination(
    graph: AppGraph,
    owner: String,
    existingId: String?,
    locale: String,
    back: () -> Unit,
    request: (suspend () -> Unit) -> Unit,
    history: List<SessionContent>,
) {
    val id = rememberSaveable(existingId) { existingId ?: UUID.randomUUID().toString() }
    var snapshot by rememberSaveable(id) { mutableStateOf<String?>(null) }
    var loaded by rememberSaveable(id) { mutableStateOf(existingId == null) }
    LaunchedEffect(owner, id) {
        if (!loaded) {
            snapshot = graph.store.row(owner, id)?.let { format.encodeToString(it) }
            loaded = true
        }
    }
    val initial = remember(snapshot) { snapshot?.let { format.decodeFromString<SessionRow>(it) } }
    if (loaded && (existingId == null || initial?.payload != null)) {
        fun persist(content: SessionContent?) = request {
            graph.store.save(owner, id, content, initial)
            graph.sync.now()
            back()
        }
        SessionEditor(initial?.content() ?: SessionContent(), graph.dictionaries, locale,
            { persist(it) }, if (existingId == null) null else ({ persist(null) }), back, history)
    } else if (loaded) {
        Page(stringResource(R.string.details), back) { modifier ->
            ScrollPage(modifier) { Text(stringResource(R.string.deleted_tasting)) }
        }
    }
}
