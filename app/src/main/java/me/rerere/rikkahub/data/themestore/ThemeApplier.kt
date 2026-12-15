package me.rerere.rikkahub.data.themestore

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.data.datastore.ChatFontFamily
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.ui.theme.CustomColorTokens
import me.rerere.rikkahub.ui.theme.CustomTheme
import java.io.File
import kotlin.uuid.Uuid

/** 主题里能被本 App 实际应用的部分。 */
enum class ThemePart(val id: String) {
    COLORS("colors"),
    DARK_MODE("dark_mode"),
    FONT("font"),
    WALLPAPER("wallpaper");

    companion object {
        fun fromId(id: String): ThemePart? = entries.firstOrNull { it.id == id }
    }
}

/**
 * 把安装好的主题应用到 RikkaHub 自己的设置上。
 *
 * 映射关系：
 * - 颜色 → `CustomTheme` + `themeId` + `dynamicColor=false`
 * - 深浅色 → SharedPreferences 里的 `colorMode`（SYSTEM / LIGHT / DARK）
 * - 字体 → `displaySetting.chatFontFamily = CUSTOM` + 字体文件
 * - 壁纸 → `displaySetting.themeWallpaper` 等（聊天页背景兜底）
 */
class ThemeApplier(
    private val context: Context,
    private val settingsStore: SettingsStore,
    private val service: ThemeStoreService,
) {
    private val prefs = context.getSharedPreferences("rikkahub.preferences", Context.MODE_PRIVATE)
    private val fontsDir: File = File(context.filesDir, "theme-fonts").apply { mkdirs() }
    private val wallpaperDir: File = File(context.filesDir, "theme-wallpapers").apply { mkdirs() }

    /** 这个主题包里可以应用的部分（给应用对话框显示）。 */
    fun availableParts(theme: InstalledTheme): List<ThemePart> = buildList {
        add(ThemePart.COLORS)
        add(ThemePart.DARK_MODE)
        if (theme.manifest.fontEnabled && theme.has(ThemeAsset.FONT)) add(ThemePart.FONT)
        if (theme.manifest.backgroundEnabled && theme.has(ThemeAsset.BACKGROUND)) add(ThemePart.WALLPAPER)
    }

    suspend fun apply(theme: InstalledTheme, parts: Set<ThemePart>): ActiveThemeRecord {
        val settings = settingsStore.settingsFlow.value
        val display = settings.displaySetting
        // 已经有一个主题在生效时，保留它记下的「原始快照」，不要拿上一个主题的状态当快照，
        // 否则连续套两个主题再停用只会退到上一个主题。
        val previous = service.activeTheme()
        val record = ActiveThemeRecord(
            key = theme.key,
            appliedAt = System.currentTimeMillis(),
            parts = ((previous?.parts ?: emptyList()) + parts.map { it.id }).distinct(),
            previousThemeId = previous?.previousThemeId ?: settings.themeId,
            previousDynamicColor = previous?.previousDynamicColor ?: settings.dynamicColor,
            previousColorMode = previous?.previousColorMode
                ?: (prefs.getString(COLOR_MODE_KEY, "SYSTEM") ?: "SYSTEM"),
            previousFontFamily = previous?.previousFontFamily ?: display.chatFontFamily.name,
            previousFontPath = previous?.previousFontPath ?: display.chatCustomFontPath,
            previousFontName = previous?.previousFontName ?: display.chatCustomFontName,
            previousThemeFontPath = previous?.previousThemeFontPath ?: display.themeFontPath,
            previousWallpaper = previous?.previousWallpaper ?: display.themeWallpaper,
            previousWallpaperOpacity = previous?.previousWallpaperOpacity ?: display.themeWallpaperSurfaceOpacity,
            previousWallpaperDim = previous?.previousWallpaperDim ?: display.themeWallpaperDim,
            previousWallpaperBlur = previous?.previousWallpaperBlur ?: display.themeWallpaperBlur,
        )

        if (ThemePart.COLORS in parts) {
            val argb = argbOf(theme.manifest) ?: throw ThemeStoreException("主题没有可用的颜色")
            val custom = CustomTheme(
                id = Uuid.random().toString(),
                name = theme.manifest.name.ifEmpty { theme.record.name.ifEmpty { "主题" } },
                primaryColorArgb = argb.toLong() and 0xFFFFFFFFL,
                paletteStyle = theme.manifest.colorStyle,
                colorSpec = theme.manifest.colorStandard,
            )
            settingsStore.update { current ->
                current.copy(
                    dynamicColor = theme.manifest.useSystemDynamicColor && android.os.Build.VERSION.SDK_INT >= 31,
                    customThemes = current.customThemes + custom,
                    themeId = custom.id,
                )
            }
        }

        if (ThemePart.DARK_MODE in parts) {
            val mode = when {
                !theme.manifest.nightModeEnabled -> "LIGHT"
                theme.manifest.nightModeFollowSys -> "SYSTEM"
                else -> "DARK"
            }
            prefs.edit().putString(COLOR_MODE_KEY, mode).apply()
        }

        if (ThemePart.FONT in parts) {
            val file = theme.fileFor(ThemeAsset.FONT) ?: throw ThemeStoreException("主题包缺少字体文件")
            val fileName = "${ThemeStoreService.keyToFileName(theme.key)}-${file.replace(' ', '_')}"
            val target = File(fontsDir, fileName)
            withContext(Dispatchers.IO) {
                File(theme.dir, file).copyTo(target, overwrite = true)
            }
            // ChatFont / Typography 读的都是相对 filesDir 的路径
            val relativePath = "theme-fonts/$fileName"
            settingsStore.update { current ->
                current.copy(
                    displaySetting = current.displaySetting.copy(
                        themeFontPath = relativePath,
                        chatFontFamily = ChatFontFamily.CUSTOM,
                        chatCustomFontPath = relativePath,
                        chatCustomFontName = theme.manifest.name.ifEmpty { theme.record.name },
                    )
                )
            }
        }

        if (ThemePart.WALLPAPER in parts) {
            val file = theme.fileFor(ThemeAsset.BACKGROUND) ?: throw ThemeStoreException("主题包缺少壁纸文件")
            val target = File(wallpaperDir, "${ThemeStoreService.keyToFileName(theme.key)}-${file.replace(' ', '_')}")
            withContext(Dispatchers.IO) {
                File(theme.dir, file).copyTo(target, overwrite = true)
            }
            val dark = when (prefs.getString(COLOR_MODE_KEY, "SYSTEM")) {
                "LIGHT" -> false
                "DARK" -> true
                else -> false
            }
            val manifest = theme.manifest
            val dim = if (manifest.dualBackgroundDim) {
                if (dark) manifest.backgroundNightDim else manifest.backgroundDayDim
            } else {
                manifest.backgroundDim
            }
            settingsStore.update { current ->
                current.copy(
                    displaySetting = current.displaySetting.copy(
                        themeWallpaper = target.absolutePath,
                        // FinaSU 的 backgroundOpacity 是前景 surface 的不透明度：越小壁纸越明显。
                        // 磨砂玻璃给个下限，太透会看不清字（用户还能在滑条里再调）
                        themeWallpaperSurfaceOpacity = maxOf(
                            manifest.backgroundOpacity.coerceIn(0f, 1f),
                            FROSTED_MIN_SURFACE_ALPHA,
                        ),
                        themeWallpaperDim = dim.coerceIn(0f, 1f),
                        // 主题没给模糊就给它一个磨砂底（24dp），不然半透明表面下面是一张锐利图，像液态玻璃
                        themeWallpaperBlur = maxOf(manifest.backgroundBlur.coerceIn(0f, 64f), FROSTED_BLUR_DP),
                    )
                )
            }
        }

        service.setActive(record)
        return record
    }

    /**
     * 停用主题：壁纸和字体一律移除；颜色可以选择恢复主题前的快照，也可以保留现在的样子
     * （对应 Maple 的 theme_deactivate_keep / theme_deactivate_restore）。
     */
    suspend fun deactivate(restoreColors: Boolean = true) {
        val record = service.activeTheme() ?: return
        val parts = record.parts.mapNotNull { ThemePart.fromId(it) }.toSet()

        settingsStore.update { current ->
            var next = current
            if (restoreColors && ThemePart.COLORS in parts) {
                next = next.copy(
                    dynamicColor = record.previousDynamicColor,
                    themeId = record.previousThemeId,
                )
            }
            if (ThemePart.FONT in parts || ThemePart.WALLPAPER in parts) {
                next = next.copy(
                    displaySetting = next.displaySetting.copy(
                        chatFontFamily = if (ThemePart.FONT in parts) {
                            ChatFontFamily.entries.firstOrNull { it.name == record.previousFontFamily }
                                ?: ChatFontFamily.DEFAULT
                        } else {
                            next.displaySetting.chatFontFamily
                        },
                        chatCustomFontPath = if (ThemePart.FONT in
                            parts) {
                            record.previousFontPath
                        } else {
                            next.displaySetting.chatCustomFontPath
                        },
                        chatCustomFontName = if (ThemePart.FONT in
                            parts) {
                            record.previousFontName
                        } else {
                            next.displaySetting.chatCustomFontName
                        },
                        themeFontPath = if (ThemePart.FONT in
                            parts) {
                            record.previousThemeFontPath
                        } else {
                            next.displaySetting.themeFontPath
                        },
                        themeWallpaper = if (ThemePart.WALLPAPER in
                            parts) {
                            record.previousWallpaper
                        } else {
                            next.displaySetting.themeWallpaper
                        },
                        themeWallpaperSurfaceOpacity = if (ThemePart.WALLPAPER in
                            parts) {
                            record.previousWallpaperOpacity
                        } else {
                            next.displaySetting.themeWallpaperSurfaceOpacity
                        },
                        themeWallpaperDim = if (ThemePart.WALLPAPER in
                            parts) {
                            record.previousWallpaperDim
                        } else {
                            next.displaySetting.themeWallpaperDim
                        },
                        themeWallpaperBlur = if (ThemePart.WALLPAPER in
                            parts) {
                            record.previousWallpaperBlur
                        } else {
                            next.displaySetting.themeWallpaperBlur
                        },
                    )
                )
            }
            next
        }
        if (restoreColors && ThemePart.DARK_MODE in parts) {
            prefs.edit().putString(COLOR_MODE_KEY, record.previousColorMode).apply()
        }
        service.setActive(null)
    }

    private fun argbOf(manifest: ThemeManifest): Int? {
        manifest.keyColor?.let { return it.toInt() }
        return CustomColorTokens[manifest.customColor.lowercase()]
    }

    companion object {
        private const val COLOR_MODE_KEY = "colorMode"
        private const val FROSTED_BLUR_DP = 24f
        private const val FROSTED_MIN_SURFACE_ALPHA = 0.35f
    }
}
