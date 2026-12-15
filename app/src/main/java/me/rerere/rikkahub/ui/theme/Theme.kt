package me.rerere.rikkahub.ui.theme

import android.os.Build
import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import coil3.compose.AsyncImage
import kotlinx.serialization.Serializable
import me.rerere.rikkahub.data.datastore.DisplaySetting
import java.io.File
import me.rerere.rikkahub.ui.hooks.rememberAmoledDarkMode
import me.rerere.rikkahub.ui.hooks.rememberCurrentColorMode
import me.rerere.rikkahub.ui.hooks.rememberUserSettingsState
import me.rerere.rikkahub.utils.getActivity

private val ExtendLightColors = lightExtendColors()
private val ExtendDarkColors = darkExtendColors()
val LocalExtendColors = compositionLocalOf { ExtendLightColors }

val LocalDarkMode = compositionLocalOf { false }

/** 当前是否有主题壁纸在生效（页面底色透明、UI 容器半透明由它判断）。 */
val LocalThemeWallpaperActive = compositionLocalOf { false }

private val AMOLED_DARK_BACKGROUND = Color(0xFF000000)

@Serializable
enum class ColorMode {
    SYSTEM,
    LIGHT,
    DARK
}

@Composable
fun RikkahubTheme(
    colorMode: ColorMode = rememberCurrentColorMode(),
    /** 主题壁纸只在主界面画；悬浮窗、终端这种小窗口不画（否则窗口里会被整张壁纸撑坏） */
    showThemeWallpaper: Boolean = true,
    content: @Composable () -> Unit
) {
    val settings by rememberUserSettingsState()

    val darkTheme = when (colorMode) {
        ColorMode.SYSTEM -> isSystemInDarkTheme()
        ColorMode.LIGHT -> false
        ColorMode.DARK -> true
    }

    val colorScheme = when {
        settings.dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        else -> {
            val theme = findThemeById(settings.themeId, settings.customThemes)
                ?: findPresetTheme(settings.themeId)
            theme.getColorScheme(dark = darkTheme)
        }
    }
    val colorSchemeConverted = remember(darkTheme, colorScheme) {
        // FLIT 的中性色：深色一律纯黑底 + 黑灰卡片，浅色是灰白底 + 浅灰卡片。
        // 只覆盖中性色槽位，主色/强调色仍跟随动态色或预设主题。
        if (darkTheme) {
            colorScheme.copy(
                background = Color(0xFF000000),
                surface = Color(0xFF000000),
                surfaceDim = Color(0xFF0C0C0D),
                surfaceBright = Color(0xFF303034),
                surfaceContainerLowest = Color(0xFF0B0B0C),
                surfaceContainerLow = Color(0xFF1A1A1C),
                surfaceContainer = Color(0xFF1F1F22),
                surfaceContainerHigh = Color(0xFF26262A),
                surfaceContainerHighest = Color(0xFF2C2C30),
                onBackground = Color(0xFFF3F3F5),
                onSurface = Color(0xFFF3F3F5),
                onSurfaceVariant = Color(0xFFB4B4B9),
                outline = Color(0xFF6C6C72),
                outlineVariant = Color(0xFF3A3A3D),
            )
        } else {
            colorScheme.copy(
                background = Color(0xFFF7F7F9),
                surface = Color(0xFFF7F7F9),
                surfaceDim = Color(0xFFDCDCE1),
                surfaceBright = Color(0xFFFFFFFF),
                surfaceContainerLowest = Color(0xFFFFFFFF),
                surfaceContainerLow = Color(0xFFF1F1F4),
                surfaceContainer = Color(0xFFECECEF),
                surfaceContainerHigh = Color(0xFFE6E6EA),
                surfaceContainerHighest = Color(0xFFE0E0E5),
                onBackground = Color(0xFF1B1B1E),
                onSurface = Color(0xFF1B1B1E),
                onSurfaceVariant = Color(0xFF5E5E64),
                outline = Color(0xFF8A8A90),
                outlineVariant = Color(0xFFD0D0D6),
            )
        }
    }
    val extendColors = if (darkTheme) ExtendDarkColors else ExtendLightColors

    // 主题商店的壁纸与字体：壁纸铺在整个应用底下，前景 surface 按主题给的不透明度变半透明
    val themeDisplay = settings.displaySetting
    val themeWallpaperActive = showThemeWallpaper && themeDisplay.themeWallpaper.isNotEmpty()
    // 磨砂玻璃的下限：太透会把字糊在一起（老版本存下的 0.036 也算进来）
    val surfaceAlpha = themeDisplay.themeWallpaperSurfaceOpacity.coerceIn(MIN_THEME_SURFACE_ALPHA, 1f)
    val compositedScheme = if (!themeWallpaperActive) {
        colorSchemeConverted
    } else {
        // 壁纸要干净：页面底色（background / surface）全透明，不盖白膜；
        // 半透明只给 UI 容器（卡片 / 顶栏 / 气泡 这些 surfaceContainer*）。
        colorSchemeConverted.copy(
            background = colorSchemeConverted.background.copy(alpha = 0f),
            surface = colorSchemeConverted.surface.copy(alpha = 0f),
            surfaceDim = colorSchemeConverted.surfaceDim.copy(alpha = surfaceAlpha),
            surfaceBright = colorSchemeConverted.surfaceBright.copy(alpha = surfaceAlpha),
            surfaceContainerLowest = colorSchemeConverted.surfaceContainerLowest.copy(alpha = surfaceAlpha),
            surfaceContainerLow = colorSchemeConverted.surfaceContainerLow.copy(alpha = surfaceAlpha),
            surfaceContainer = colorSchemeConverted.surfaceContainer.copy(alpha = surfaceAlpha),
            surfaceContainerHigh = colorSchemeConverted.surfaceContainerHigh.copy(alpha = surfaceAlpha),
            surfaceContainerHighest = colorSchemeConverted.surfaceContainerHighest.copy(alpha = surfaceAlpha),
        )
    }
    val themeFontFamily = rememberThemeFontFamily(themeDisplay.themeFontPath)
    val typography = remember(themeFontFamily) {
        if (themeFontFamily != null) createTypography(themeFontFamily) else Typography
    }

    // 更新状态栏图标颜色
    val view = LocalView.current
    val activity = view.context.getActivity()
    // 浮窗可能使用 Application Context，没有可更新系统栏的 Activity。
    if (!view.isInEditMode && activity != null) {
        DisposableEffect(view, activity, darkTheme) {
            val window = activity.window
            val controller = WindowCompat.getInsetsController(window, view)
            val previousLightStatusBars = controller.isAppearanceLightStatusBars
            val previousLightNavigationBars = controller.isAppearanceLightNavigationBars
            controller.apply {
                isAppearanceLightStatusBars = !darkTheme
                isAppearanceLightNavigationBars = !darkTheme
            }
            onDispose {
                // 嵌套主题（如终端的深色主题）退出时恢复原有系统栏图标颜色。
                controller.isAppearanceLightStatusBars = previousLightStatusBars
                controller.isAppearanceLightNavigationBars = previousLightNavigationBars
            }
        }
    }

    CompositionLocalProvider(
        LocalDarkMode provides darkTheme,
        LocalExtendColors provides extendColors,
        LocalOverscrollFactory provides null,
        LocalThemeWallpaperActive provides themeWallpaperActive,
    ) {
        MaterialExpressiveTheme(
            colorScheme = compositedScheme,
            typography = typography,
            shapes = RikkaShapes,
            motionScheme = MotionScheme.expressive()
        ) {
            if (themeWallpaperActive) {
                Box(Modifier.fillMaxSize()) {
                    ThemeWallpaperBackdrop(darkTheme, themeDisplay)
                    content()
                }
            } else {
                content()
            }
        }
    }
}

val MaterialTheme.extendColors
    @Composable
    @ReadOnlyComposable
    get() = LocalExtendColors.current

private const val MIN_THEME_SURFACE_ALPHA = 0.5f

/** 主题壁纸的底层：底色 + 壁纸（模糊）+ 暗度遮罩。 */
@Composable
private fun ThemeWallpaperBackdrop(dark: Boolean, display: DisplaySetting) {
    val base = if (dark) Color(0xFF000000) else Color(0xFFF7F7F9)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(base)
    ) {
        AsyncImage(
            model = File(display.themeWallpaper),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (display.themeWallpaperBlur > 0f && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        Modifier.blur(display.themeWallpaperBlur.coerceIn(0f, 64f).dp)
                    } else {
                        Modifier
                    }
                )
        )
        val dim = display.themeWallpaperDim.coerceIn(0f, 1f)
        if (dim > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = dim))
            )
        }
    }
}
