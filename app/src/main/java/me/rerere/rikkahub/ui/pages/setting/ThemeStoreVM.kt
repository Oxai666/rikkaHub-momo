package me.rerere.rikkahub.ui.pages.setting

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.themestore.ActiveThemeRecord
import me.rerere.rikkahub.data.themestore.InstalledTheme
import me.rerere.rikkahub.data.themestore.StoreTheme
import me.rerere.rikkahub.data.themestore.ThemeApplier
import me.rerere.rikkahub.data.themestore.ThemePart
import me.rerere.rikkahub.data.themestore.ThemeSource
import me.rerere.rikkahub.data.themestore.ThemeStoreService
import java.io.File

data class ThemeStoreUiState(
    val sources: List<ThemeSource> = emptyList(),
    val source: ThemeSource? = null,
    val loading: Boolean = false,
    val error: String? = null,
    val themes: List<StoreTheme> = emptyList(),
    val query: String = "",
    /** null=全部，phone / tablet */
    val typeFilter: String? = null,
    val installed: List<InstalledTheme> = emptyList(),
    val active: ActiveThemeRecord? = null,
    val progress: Map<String, Float> = emptyMap(),
    val installing: String? = null,
    val message: String? = null,
    val accessToken: String = "",
    val fromCache: Boolean = false,
) {
    val visibleThemes: List<StoreTheme>
        get() {
            val q = query.trim().lowercase()
            return themes.filter { theme ->
                (q.isEmpty() || theme.name.lowercase().contains(q) ||
                    theme.author.lowercase().contains(q) || theme.description.lowercase().contains(q) ||
                    theme.tags.any { it.lowercase().contains(q) }) &&
                    when (typeFilter) {
                        "phone" -> !theme.isTablet
                        "tablet" -> theme.isTablet
                        else -> true
                    }
            }
        }

    fun installedOf(key: String): InstalledTheme? = installed.firstOrNull { it.key == key }
}

class ThemeStoreVM(
    private val context: Context,
    private val service: ThemeStoreService,
    private val applier: ThemeApplier,
    private val settingsStore: SettingsStore,
) : ViewModel() {

    val settings = settingsStore.settingsFlow

    private val _state = MutableStateFlow(ThemeStoreUiState(accessToken = service.accessToken))
    val state: StateFlow<ThemeStoreUiState> = _state.asStateFlow()

    init {
        val sources = service.sources()
        _state.update { it.copy(sources = sources, source = sources.firstOrNull()) }
        refreshInstalled()
        sources.firstOrNull()?.let { source -> openSource(source) }
    }

    private fun openSource(source: ThemeSource, force: Boolean = false) {
        _state.update { it.copy(source = source, themes = emptyList(), error = null, fromCache = false) }
        if (!force) {
            service.cachedCatalog(source)?.let { cached ->
                _state.update { it.copy(themes = cached, fromCache = true) }
            }
        }
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            runCatching { service.fetchCatalog(source) }
                .onSuccess { list ->
                    _state.update { it.copy(loading = false, themes = list, fromCache = false, error = null) }
                }
                .onFailure { e ->
                    _state.update { current ->
                        if (current.themes.isNotEmpty()) {
                            current.copy(loading = false)
                        } else {
                            current.copy(
                                loading = false,
                                error = e.message ?: e.javaClass.simpleName,
                            )
                        }
                    }
                }
        }
    }

    fun selectSource(source: ThemeSource) = openSource(source)

    fun refresh() {
        _state.value.source?.let { openSource(it, force = true) }
    }

    fun setQuery(query: String) = _state.update { it.copy(query = query) }

    fun setTypeFilter(filter: String?) = _state.update { it.copy(typeFilter = filter) }

    fun download(theme: StoreTheme) {
        if (_state.value.progress.containsKey(theme.key)) return
        viewModelScope.launch {
            _state.update { it.copy(progress = it.progress + (theme.key to 0f), installing = theme.key) }
            runCatching {
                val file = service.download(theme) { p ->
                    _state.update { s -> s.copy(progress = s.progress + (theme.key to p)) }
                }
                service.install(theme, file, theme.sha256)
            }.onSuccess { installed ->
                _state.update {
                    it.copy(
                        message = "${installed.manifest.name.ifEmpty { theme.name }} 已下载",
                        progress = it.progress - theme.key,
                        installing = null,
                    )
                }
                refreshInstalled()
            }.onFailure { e ->
                _state.update {
                    it.copy(
                        message = "下载失败：${e.message ?: e.javaClass.simpleName}",
                        progress = it.progress - theme.key,
                        installing = null,
                    )
                }
            }
        }
    }

    fun importPackage(bytes: ByteArray, name: String) {
        viewModelScope.launch {
            runCatching { service.importPackage(bytes, name) }
                .onSuccess { theme ->
                    refreshInstalled()
                    _state.update { it.copy(message = "已导入 ${theme.manifest.name.ifEmpty { name }}") }
                }
                .onFailure { e ->
                    _state.update { it.copy(message = "导入失败：${e.message ?: e.javaClass.simpleName}") }
                }
        }
    }

    fun apply(theme: InstalledTheme, parts: Set<ThemePart>) {
        if (parts.isEmpty()) return
        viewModelScope.launch {
            runCatching { applier.apply(theme, parts) }
                .onSuccess { _state.update { it.copy(message = "已应用") } }
                .onFailure { e -> _state.update { it.copy(message = "应用失败：${e.message ?: e.javaClass.simpleName}") } }
            refreshInstalled()
        }
    }

    fun deactivate(restoreColors: Boolean) {
        viewModelScope.launch {
            runCatching { applier.deactivate(restoreColors) }
                .onSuccess { _state.update { it.copy(message = "已停用") } }
                .onFailure { e -> _state.update { it.copy(message = "停用失败：${e.message ?: e.javaClass.simpleName}") } }
            refreshInstalled()
        }
    }

    fun delete(theme: InstalledTheme) {
        viewModelScope.launch {
            if (_state.value.active?.key == theme.key) {
                runCatching { applier.deactivate(restoreColors = true) }
            }
            service.deleteInstalled(theme.key)
            refreshInstalled()
            _state.update { it.copy(message = "已删除") }
        }
    }

    fun availableParts(theme: InstalledTheme): List<ThemePart> = applier.availableParts(theme)

    fun addSource(name: String, url: String) {
        runCatching { service.addCustomSource(name, url) }
            .onSuccess { source ->
                _state.update { it.copy(sources = service.sources(), message = "已添加来源") }
                selectSource(source)
            }
            .onFailure { e -> _state.update { it.copy(message = e.message ?: "添加失败") } }
    }

    fun removeSource(source: ThemeSource) {
        if (source.builtIn) return
        service.removeCustomSource(source.id)
        val sources = service.sources()
        _state.update { it.copy(sources = sources, source = sources.firstOrNull()) }
        sources.firstOrNull()?.let { openSource(it) }
    }

    fun setAccessToken(token: String) {
        service.accessToken = token
        _state.update { it.copy(accessToken = token) }
    }

    fun consumeMessage() = _state.update { it.copy(message = null) }

    // ---- 主题调整（壁纸模糊 / 遮罩 / 界面不透明度）----

    fun setWallpaperBlur(value: Float) {
        viewModelScope.launch {
            settingsStore.update {
                it.copy(
                    displaySetting = it.displaySetting.copy(themeWallpaperBlur = value.coerceIn(0f, 64f))
                )
            }
        }
    }

    fun setWallpaperDim(value: Float) {
        viewModelScope.launch {
            settingsStore.update { it.copy(displaySetting = it.displaySetting.copy(themeWallpaperDim = value)) }
        }
    }

    fun setWallpaperSurfaceOpacity(value: Float) {
        viewModelScope.launch {
            settingsStore.update {
                it.copy(
                    displaySetting = it.displaySetting.copy(
                        themeWallpaperSurfaceOpacity = value.coerceIn(0.5f, 1f)
                    )
                )
            }
        }
    }

    fun importFromFile(file: File) {
        viewModelScope.launch {
            runCatching { file.readBytes() }
                .onSuccess { bytes -> importPackage(bytes, file.name) }
                .onFailure { e -> _state.update { it.copy(message = "读取失败：${e.message}") } }
        }
    }

    private fun refreshInstalled() {
        _state.update { it.copy(installed = service.installedThemes(), active = service.activeTheme()) }
    }
}
