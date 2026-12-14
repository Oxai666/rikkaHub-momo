package me.rerere.rikkahub.data.themestore

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** 主题目录的来源类型。 */
@Serializable
enum class ThemeSourceKind {
    /** FinaSU / FolkPatch：GET 返回一个数组。 */
    FINASU,

    /** SukiSU Nova：GET 返回 `{schema, maintenance, themes}` 对象，要访问令牌。 */
    SUKISU,

    /** 用户自己加的来源：数组和对象两种都试。 */
    CUSTOM,
}

@Serializable
data class ThemeSource(
    val id: String,
    val name: String,
    /** 目录地址（FinaSU 是完整地址；SukiSU 是各个镜像的 catalog.json）。 */
    val urls: List<String>,
    val kind: ThemeSourceKind = ThemeSourceKind.CUSTOM,
    val builtIn: Boolean = false,
    val repo: String = "",
) {
    val primaryUrl: String get() = urls.firstOrNull().orEmpty()
}

/** 内置来源（FinaSU / SukiSU Nova 两个官方 + SukiSU 的三个备用镜像）。 */
val BUILTIN_THEME_SOURCES: List<ThemeSource> = listOf(
    ThemeSource(
        id = "finasu",
        name = "FinaSU",
        urls = listOf("https://folk.mysqil.com/api/themes"),
        kind = ThemeSourceKind.FINASU,
        builtIn = true,
        repo = "https://github.com/LyraVoid/FinaSU",
    ),
    ThemeSource(
        id = "sukisu_nova",
        name = "SukiSU Nova",
        urls = listOf(
            "https://themes.oddnexus.top/catalog.json",
            "https://themes.neko.shirkneko.top:8443/catalog.json",
            "https://themes.zako.shirkneko.top:20005/catalog.json",
            "https://themes.shirkneko.top:41112/catalog.json",
        ),
        kind = ThemeSourceKind.SUKISU,
        builtIn = true,
        repo = "https://github.com/SukiSU-Nova/SukiSU-Nova",
    ),
)

/** 主题目录里的一条。 */
@Serializable
data class StoreTheme(
    val key: String = "",
    val sourceId: String = "",
    val id: String = "",
    val name: String = "",
    val author: String = "",
    val version: String = "",
    val description: String = "",
    val tags: List<String> = emptyList(),
    val type: String = "phone",
    val sizeBytes: Long = 0L,
    val downloadUrl: String = "",
    val downloadMirrors: List<String> = emptyList(),
    /** FinaSU 的目录字段叫 download_sha256，这里统一叫 sha256。 */
    val sha256: String = "",
    val previewUrl: String = "",
    val screenshots: List<String> = emptyList(),
    val license: String = "",
    val changelog: String = "",
    val updatedAt: String = "",
) {
    val isNsfw: Boolean
        get() = tags.any { it.isNsfwTag() }

    val isTablet: Boolean
        get() = type.contains("tablet", ignoreCase = true) || tags.any { it.equals("tablet", true) }
}

private val NSFW_TAGS = listOf("r18", "r-18", "18+", "nsfw", "adult", "成人", "成人向", "限制级")

private fun String.isNsfwTag(): Boolean {
    val value = trim().lowercase()
    return value.isNotEmpty() && (NSFW_TAGS.any { it == value } || value == "nsfw")
}

@Serializable
data class ThemeInstallRecord(
    val key: String,
    val sourceId: String = "",
    val name: String = "",
    val author: String = "",
    val version: String = "",
    val type: String = "",
    val sha256: String = "",
    val installedAt: Long = 0L,
    val sourceUrl: String = "",
)

/** 当前生效的主题记录；停用后删掉。 */
@Serializable
data class ActiveThemeRecord(
    val key: String,
    val appliedAt: Long = 0L,
    /** 应用了哪些部分：colors / dark / font / wallpaper。 */
    val parts: List<String> = emptyList(),
    /** 应用前的设置快照，停用时恢复。 */
    val previousThemeId: String = "",
    val previousDynamicColor: Boolean = true,
    val previousColorMode: String = "",
    val previousFontFamily: String = "",
    val previousFontPath: String = "",
    val previousFontName: String = "",
    val previousThemeFontPath: String = "",
    val previousWallpaper: String = "",
    val previousWallpaperOpacity: Float = 1f,
    val previousWallpaperDim: Float = 0f,
    val previousWallpaperBlur: Float = 0f,
)

/** 主题包内 theme.json 的字段（FinaSU / FolkPatch 规范，未知字段忽略）。 */
@Serializable
data class ThemeManifest(
    @SerialName("meta_name") val name: String = "",
    @SerialName("meta_type") val type: String = "phone",
    @SerialName("meta_version") val version: String = "1",
    @SerialName("meta_author") val author: String = "",
    @SerialName("meta_description") val description: String = "",
    @SerialName("customColor") val customColor: String = "indigo",
    /** 32 位 ARGB 整数；有就用它，优先于 customColor。 */
    @SerialName("finasu_keyColor") val keyColor: Long? = null,
    @SerialName("nightModeEnabled") val nightModeEnabled: Boolean = false,
    @SerialName("nightModeFollowSys") val nightModeFollowSys: Boolean = true,
    @SerialName("useSystemDynamicColor") val useSystemDynamicColor: Boolean = false,
    @SerialName("isBackgroundEnabled") val backgroundEnabled: Boolean = false,
    @SerialName("backgroundOpacity") val backgroundOpacity: Float = 1f,
    @SerialName("backgroundBlur") val backgroundBlur: Float = 0f,
    @SerialName("backgroundDim") val backgroundDim: Float = 0f,
    @SerialName("isDualBackgroundDimEnabled") val dualBackgroundDim: Boolean = false,
    @SerialName("backgroundDayDim") val backgroundDayDim: Float = 0f,
    @SerialName("backgroundNightDim") val backgroundNightDim: Float = 0f,
    @SerialName("isFontEnabled") val fontEnabled: Boolean = false,
    @SerialName("isMusicEnabled") val musicEnabled: Boolean = false,
    @SerialName("musicFilename") val musicFilename: String? = null,
    @SerialName("musicVolume") val musicVolume: Float = 1f,
    @SerialName("isVideoBackgroundEnabled") val videoBackgroundEnabled: Boolean = false,
    @SerialName("isMultiBackgroundEnabled") val multiBackgroundEnabled: Boolean = false,
    @SerialName("isSoundEffectEnabled") val soundEffectEnabled: Boolean = false,
    @SerialName("appLanguage") val appLanguage: String? = null,
    @SerialName("homeLayoutStyle") val homeLayoutStyle: String = "circle",
    @SerialName("colorStyle") val colorStyle: String = "TONAL_SPOT",
    @SerialName("colorStandard") val colorStandard: String = "MD3_2021",
)

/** 主题包里能识别的资源（按 FinaSU 规范的基础名）。 */
enum class ThemeAsset(val id: String, val label: String, val bases: List<String>, val extensions: List<String>) {
    BACKGROUND("background", "壁纸", listOf("background"), listOf("jpg", "png", "gif", "webp", "jpeg")),
    BACKGROUND_HOME("background_home", "主页壁纸", listOf("background_home"), listOf("jpg", "png", "gif", "webp", "jpeg")),
    VIDEO_BACKGROUND("video_background", "动态壁纸", listOf("video_background"), listOf("mp4", "webm", "mkv")),
    FONT("font", "字体", listOf("font"), listOf("ttf", "otf")),
    MUSIC("music", "背景音乐", listOf("background_music"), listOf("mp3", "ogg", "wav", "flac", "m4a")),
    TITLE_IMAGE("title_image", "标题图片", listOf("title_image"), listOf("png", "jpg", "webp")),
}

/** 一个已安装的主题包。 */
data class InstalledTheme(
    val key: String,
    val dir: java.io.File,
    val manifest: ThemeManifest,
    /** 包内文件名（不含目录）。 */
    val files: List<String>,
    val sizeBytes: Long,
    val record: ThemeInstallRecord,
) {
    fun fileFor(asset: ThemeAsset): String? = files.firstOrNull { name ->
        val dot = name.lastIndexOf('.')
        if (dot <= 0) return@firstOrNull false
        val base = name.substring(0, dot)
        val ext = name.substring(dot + 1).lowercase()
        base in asset.bases && ext in asset.extensions
    }

    fun has(asset: ThemeAsset): Boolean = fileFor(asset) != null
}
