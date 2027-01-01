package ru.teaform.app.ui.theme

import android.content.Context
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.LocalCafe
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.LocalCafe
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Shapes
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import ru.teaform.app.R

enum class ThemeMode(val key: String) {
    SYSTEM("system"),
    LIGHT("light"),
    DARK("dark"),
    ;

    companion object {
        fun parse(raw: String?): ThemeMode = entries.firstOrNull { it.key == raw } ?: SYSTEM
    }
}

data class AppearanceState(
    val mode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = false,
)

class AppAppearance(context: Context) {
    private val prefs = context.getSharedPreferences("appearance", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(read())
    val state = _state.asStateFlow()

    private fun read() = AppearanceState(
        mode = ThemeMode.parse(prefs.getString("mode", null)),
        dynamicColor = prefs.getBoolean("dynamic_color", false),
    )

    fun setMode(mode: ThemeMode) {
        prefs.edit { putString("mode", mode.key) }
        _state.value = _state.value.copy(mode = mode)
    }

    fun setDynamicColor(enabled: Boolean) {
        prefs.edit { putBoolean("dynamic_color", enabled) }
        _state.value = _state.value.copy(dynamicColor = enabled)
    }
}

val TeaLightColors = lightColorScheme(
    primary = Color(0xFF2F6B59),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD6EDE2),
    onPrimaryContainer = Color(0xFF10382B),
    secondary = Color(0xFF665822),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFF1E6B9),
    onSecondaryContainer = Color(0xFF493C10),
    tertiary = Color(0xFF775048),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFF7DDD6),
    onTertiaryContainer = Color(0xFF552822),
    background = Color(0xFFFAF8EF),
    onBackground = Color(0xFF1F2721),
    surface = Color(0xFFFAF8EF),
    onSurface = Color(0xFF1F2721),
    surfaceVariant = Color(0xFFE7E4D8),
    onSurfaceVariant = Color(0xFF475249),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF5F2E8),
    surfaceContainer = Color(0xFFEEEBE0),
    surfaceContainerHigh = Color(0xFFE8E4D8),
    surfaceContainerHighest = Color(0xFFE1DDD0),
    outline = Color(0xFF758076),
    outlineVariant = Color(0xFFC8C5B8),
)

val TeaDarkColors = darkColorScheme(
    primary = Color(0xFF9AD5BD),
    onPrimary = Color(0xFF0E3729),
    primaryContainer = Color(0xFF1F503F),
    onPrimaryContainer = Color(0xFFD2F1E3),
    secondary = Color(0xFFDBCD91),
    onSecondary = Color(0xFF392F05),
    secondaryContainer = Color(0xFF514419),
    onSecondaryContainer = Color(0xFFF4E6AD),
    tertiary = Color(0xFFF2B8AB),
    onTertiary = Color(0xFF46221B),
    tertiaryContainer = Color(0xFF683C33),
    onTertiaryContainer = Color(0xFFFFDAD1),
    background = Color(0xFF141B17),
    onBackground = Color(0xFFE2EAE4),
    surface = Color(0xFF141B17),
    onSurface = Color(0xFFE2EAE4),
    surfaceVariant = Color(0xFF28332C),
    onSurfaceVariant = Color(0xFFBFCBC2),
    surfaceContainerLowest = Color(0xFF0F1511),
    surfaceContainerLow = Color(0xFF1A221D),
    surfaceContainer = Color(0xFF1F2923),
    surfaceContainerHigh = Color(0xFF28342C),
    surfaceContainerHighest = Color(0xFF313F36),
    outline = Color(0xFF88968C),
    outlineVariant = Color(0xFF3B4840),
)

val JuraFontFamily = FontFamily(
    Font(R.font.jura_regular, FontWeight.Normal),
    Font(R.font.jura_medium, FontWeight.Medium),
    Font(R.font.jura_semibold, FontWeight.SemiBold),
    Font(R.font.jura_bold, FontWeight.Bold),
)

val TeaTypography = Typography(
    displaySmall = TextStyle(fontFamily = JuraFontFamily, fontWeight = FontWeight.Bold, fontSize = 32.sp, lineHeight = 38.sp),
    headlineMedium = TextStyle(fontFamily = JuraFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 26.sp, lineHeight = 32.sp),
    headlineSmall = TextStyle(fontFamily = JuraFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 22.sp, lineHeight = 28.sp),
    titleLarge = TextStyle(fontFamily = JuraFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 26.sp),
    titleMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium, fontSize = 16.sp, lineHeight = 22.sp),
    titleSmall = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 20.sp),
    bodyLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 23.sp),
    bodyMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Normal, fontSize = 12.sp, lineHeight = 16.sp),
    labelLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 20.sp),
    labelMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp),
    labelSmall = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium, fontSize = 11.sp, lineHeight = 14.sp),
)

val TeaShapes = Shapes(
    extraSmall = androidx.compose.foundation.shape.RoundedCornerShape(6.dp),
    small = androidx.compose.foundation.shape.RoundedCornerShape(10.dp),
    medium = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
    large = androidx.compose.foundation.shape.RoundedCornerShape(18.dp),
    extraLarge = androidx.compose.foundation.shape.RoundedCornerShape(24.dp),
)

@Composable
fun TeaTheme(
    appearance: AppearanceState = AppearanceState(),
    content: @Composable () -> Unit,
) {
    val dark = when (appearance.mode) {
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val context = LocalContext.current
    val colors = when {
        appearance.dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        dark -> TeaDarkColors
        else -> TeaLightColors
    }
    MaterialTheme(
        colorScheme = colors,
        typography = TeaTypography,
        shapes = TeaShapes,
    ) {
        CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 56.dp, content = content)
    }
}

enum class MainTab(
    val route: String,
    val labelRes: Int,
    val tabRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
) {
    SESSIONS("sessions", R.string.sessions, R.string.tab_sessions, Icons.Rounded.LocalCafe, Icons.Outlined.LocalCafe),
    EXPLORE("explore", R.string.explore, R.string.explore, Icons.Rounded.Explore, Icons.Outlined.Explore),
    MAP("map", R.string.map, R.string.map, Icons.Rounded.Map, Icons.Outlined.Map),
    SETTINGS("settings", R.string.settings, R.string.tab_settings, Icons.Rounded.Settings, Icons.Outlined.Settings),
}

@Composable
fun isExpandedWidth(): Boolean {
    val widthPx = LocalWindowInfo.current.containerSize.width
    val density = LocalDensity.current.density
    return widthPx / density >= 600f
}

@Composable
fun isLowWindow(): Boolean {
    val heightPx = LocalWindowInfo.current.containerSize.height
    val density = LocalDensity.current.density
    return heightPx / density < 480f
}

@Composable
fun TeaAdaptiveShell(
    selectedTab: MainTab,
    onSelectTab: (MainTab) -> Unit,
    topBar: @Composable () -> Unit = {},
    floatingActionButton: @Composable () -> Unit = {},
    content: @Composable (Modifier) -> Unit,
) {
    val wide = isExpandedWidth()
    if (wide) {
        Row(Modifier.fillMaxSize()) {
            NavigationRail(
                modifier = Modifier.fillMaxHeight(),
                containerColor = MaterialTheme.colorScheme.surfaceContainer,
            ) {
                MainTab.entries.forEach { tab ->
                    val selected = tab == selectedTab
                    NavigationRailItem(
                        selected = selected,
                        onClick = { onSelectTab(tab) },
                        icon = { Icon(if (selected) tab.selectedIcon else tab.unselectedIcon, contentDescription = null) },
                        label = { Text(stringResource(tab.tabRes), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    )
                }
            }
            Scaffold(
                topBar = topBar,
                floatingActionButton = floatingActionButton,
                contentWindowInsets = WindowInsets.safeDrawing,
            ) { insets ->
                Box(Modifier.padding(insets).consumeWindowInsets(insets).fillMaxSize()) {
                    content(Modifier.fillMaxSize())
                }
            }
        }
    } else {
        Scaffold(
            topBar = topBar,
            floatingActionButton = floatingActionButton,
            contentWindowInsets = WindowInsets.safeDrawing,
            bottomBar = {
                NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                    MainTab.entries.forEach { tab ->
                        val selected = tab == selectedTab
                        NavigationBarItem(
                            selected = selected,
                            onClick = { onSelectTab(tab) },
                            icon = { Icon(if (selected) tab.selectedIcon else tab.unselectedIcon, contentDescription = null) },
                            label = { Text(stringResource(tab.tabRes), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        )
                    }
                }
            },
        ) { insets ->
            Box(Modifier.padding(insets).consumeWindowInsets(insets).fillMaxSize()) {
                content(Modifier.fillMaxSize())
            }
        }
    }
}
