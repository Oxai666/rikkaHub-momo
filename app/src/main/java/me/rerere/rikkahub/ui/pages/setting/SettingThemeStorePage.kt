package me.rerere.rikkahub.ui.pages.setting

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.FileImport
import me.rerere.hugeicons.stroke.PlusSign
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.themestore.InstalledTheme
import me.rerere.rikkahub.data.themestore.StoreTheme
import me.rerere.rikkahub.data.themestore.ThemePart
import me.rerere.rikkahub.data.themestore.ThemeSource
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.utils.plus
import me.rerere.ui.components.RikkaConfirmDialog
import org.koin.androidx.compose.koinViewModel
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingThemeStorePage(vm: ThemeStoreVM = koinViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val toaster = LocalToaster.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    var tab by remember { mutableStateOf(0) }
    var detailTheme by remember { mutableStateOf<StoreTheme?>(null) }
    var applyTarget by remember { mutableStateOf<InstalledTheme?>(null) }
    var deleteTarget by remember { mutableStateOf<InstalledTheme?>(null) }
    var showSourceSheet by remember { mutableStateOf(false) }
    var showDeactivateDialog by remember { mutableStateOf(false) }

    state.message?.let { message ->
        LaunchedEffect(message) {
            toaster.show(message)
            vm.consumeMessage()
        }
    }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            val bytes = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
            }
            if (bytes == null) {
                toaster.show(context.getString(R.string.theme_store_read_failed, uri.toString()))
            } else {
                vm.importPackage(bytes, uri.lastPathSegment ?: "local")
            }
        }
    }

    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text(stringResource(R.string.theme_store_title)) },
                navigationIcon = { BackButton() },
                actions = {
                    IconButton(onClick = { showSourceSheet = true }) {
                        Text(stringResource(R.string.theme_store_source_title))
                    }
                },
                scrollBehavior = scrollBehavior,
                colors = CustomColors.topBarColors,
            )
        },
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = CustomColors.topBarColors.containerColor,
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = innerPadding + PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item("tabs") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = tab == 0,
                        onClick = { tab = 0 },
                        label = { Text(stringResource(R.string.theme_store_tab_online)) },
                    )
                    FilterChip(
                        selected = tab == 1,
                        onClick = { tab = 1 },
                        label = { Text(stringResource(R.string.theme_store_tab_installed)) },
                    )
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { filePicker.launch(arrayOf("*/*")) }) {
                        Icon(HugeIcons.FileImport, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.theme_store_import))
                    }
                }
            }

            if (tab == 0) {
                item("sources") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        state.sources.forEach { source ->
                            FilterChip(
                                selected = state.source?.id == source.id,
                                onClick = { vm.selectSource(source) },
                                label = { Text(source.name) },
                            )
                        }
                    }
                }

                item("search") {
                    OutlinedTextField(
                        value = state.query,
                        onValueChange = vm::setQuery,
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        placeholder = { Text(stringResource(R.string.theme_store_search_hint)) },
                    )
                }

                item("filters") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = state.typeFilter == null,
                            onClick = { vm.setTypeFilter(null) },
                            label = { Text(stringResource(R.string.theme_store_filter_all)) },
                        )
                        FilterChip(
                            selected = state.typeFilter == "phone",
                            onClick = { vm.setTypeFilter("phone") },
                            label = { Text(stringResource(R.string.theme_store_filter_phone)) },
                        )
                        FilterChip(
                            selected = state.typeFilter == "tablet",
                            onClick = { vm.setTypeFilter("tablet") },
                            label = { Text(stringResource(R.string.theme_store_filter_tablet)) },
                        )
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = vm::refresh) {
                            Text(stringResource(R.string.theme_store_refresh))
                        }
                    }
                }

                if (state.loading) {
                    item("loading") {
                        Column {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            Spacer(Modifier.height(4.dp))
                            Text(
                                stringResource(R.string.theme_store_loading),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }

                state.error?.let { error ->
                    item("error") {
                        Column {
                            Text(
                                text = error,
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            TextButton(onClick = vm::refresh) {
                                Text(stringResource(R.string.theme_store_retry))
                            }
                        }
                    }
                }

                if (state.fromCache) {
                    item("cache") {
                        Text(
                            stringResource(R.string.theme_store_cached),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                val visible = state.visibleThemes
                if (visible.isEmpty() && !state.loading && state.error == null) {
                    item("empty") {
                        Text(
                            stringResource(R.string.theme_store_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 24.dp),
                        )
                    }
                }

                items(visible, key = { it.key }) { theme ->
                    val installed = state.installedOf(theme.key)
                    ThemeStoreRow(
                        theme = theme,
                        installed = installed,
                        active = state.active?.key == theme.key,
                        progress = state.progress[theme.key],
                        onClick = { detailTheme = theme },
                        onDownload = { vm.download(theme) },
                    )
                }
            } else {
                val active = state.active
                if (active != null) {
                    item("active") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column {
                                Text(stringResource(R.string.theme_store_in_use), style = MaterialTheme.typography.labelMedium)
                                Text(active.key, style = MaterialTheme.typography.bodyMedium)
                            }
                            TextButton(onClick = { showDeactivateDialog = true }) {
                                Text(stringResource(R.string.theme_store_deactivate))
                            }
                        }
                    }
                }
                val display = settings.displaySetting
                if (display.themeWallpaper.isNotEmpty()) {
                    item("adjust") {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                stringResource(R.string.theme_store_adjust_title),
                                style = MaterialTheme.typography.labelLarge,
                            )
                            AdjustSlider(
                                label = stringResource(R.string.theme_store_adjust_blur) +
                                    "  ${display.themeWallpaperBlur.coerceIn(8f, 64f).roundToInt()} dp",
                                value = display.themeWallpaperBlur.coerceIn(8f, 64f),
                                range = 8f..64f,
                                onChange = vm::setWallpaperBlur,
                            )
                            AdjustSlider(
                                label = stringResource(R.string.theme_store_adjust_dim) +
                                    "  ${(display.themeWallpaperDim * 100).roundToInt()}%",
                                value = display.themeWallpaperDim,
                                range = 0f..1f,
                                onChange = vm::setWallpaperDim,
                            )
                            AdjustSlider(
                                label = stringResource(R.string.theme_store_adjust_opacity) +
                                    "  ${(display.themeWallpaperSurfaceOpacity.coerceIn(0.5f, 1f) * 100).roundToInt()}%",
                                value = display.themeWallpaperSurfaceOpacity.coerceIn(0.5f, 1f),
                                range = 0.5f..1f,
                                onChange = vm::setWallpaperSurfaceOpacity,
                            )
                        }
                    }
                }

                if (state.installed.isEmpty()) {
                    item("installedEmpty") {
                        Column(modifier = Modifier.padding(vertical = 24.dp)) {
                            Text(
                                stringResource(R.string.theme_store_installed_empty),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                stringResource(R.string.theme_store_installed_empty_summary),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                items(state.installed, key = { it.key }) { theme ->
                    InstalledThemeRow(
                        theme = theme,
                        active = state.active?.key == theme.key,
                        onApply = { applyTarget = theme },
                        onDelete = { deleteTarget = theme },
                    )
                }
            }
        }
    }

    detailTheme?.let { theme ->
        val installed = state.installedOf(theme.key)
        ThemeDetailSheet(
            theme = theme,
            installed = installed,
            active = state.active?.key == theme.key,
            progress = state.progress[theme.key],
            onDismiss = { detailTheme = null },
            onDownload = { vm.download(theme) },
            onApply = {
                installed?.let { theme ->
                    // 先关掉详情 sheet 再弹应用对话框，否则 AlertDialog 会被 ModalBottomSheet 的窗口盖住
                    detailTheme = null
                    applyTarget = theme
                }
            },
            onDelete = { installed?.let { deleteTarget = it } },
        )
    }

    applyTarget?.let { theme ->
        ApplyThemeDialog(
            theme = theme,
            parts = vm.availableParts(theme),
            onDismiss = { applyTarget = null },
            onApply = { parts ->
                vm.apply(theme, parts)
                applyTarget = null
            },
        )
    }

    if (showSourceSheet) {
        ThemeSourceSheet(
            state = state,
            onDismiss = { showSourceSheet = false },
            onAdd = { name, url ->
                vm.addSource(name, url)
                showSourceSheet = false
            },
            onRemove = vm::removeSource,
            onSaveToken = vm::setAccessToken,
        )
    }

    if (showDeactivateDialog) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showDeactivateDialog = false },
            title = { Text(stringResource(R.string.theme_store_deactivate_title)) },
            text = { Text(stringResource(R.string.theme_store_deactivate_summary)) },
            confirmButton = {
                TextButton(onClick = {
                    showDeactivateDialog = false
                    vm.deactivate(restoreColors = true)
                }) { Text(stringResource(R.string.theme_store_deactivate_restore)) }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { showDeactivateDialog = false }) {
                        Text(stringResource(R.string.theme_store_close))
                    }
                    TextButton(onClick = {
                        showDeactivateDialog = false
                        vm.deactivate(restoreColors = false)
                    }) { Text(stringResource(R.string.theme_store_deactivate_keep)) }
                }
            },
        )
    }

    RikkaConfirmDialog(
        show = deleteTarget != null,
        title = stringResource(R.string.theme_store_delete_title),
        confirmText = stringResource(R.string.theme_store_delete),
        dismissText = stringResource(R.string.theme_store_close),
        onConfirm = {
            deleteTarget?.let { vm.delete(it) }
            deleteTarget = null
        },
        onDismiss = { deleteTarget = null },
        text = {
            Text(
                stringResource(
                    R.string.theme_store_delete_summary,
                    deleteTarget?.manifest?.name?.ifEmpty { deleteTarget?.record?.name.orEmpty() }.orEmpty(),
                )
            )
        },
    )
}

@Composable
private fun ThemeStoreRow(
    theme: StoreTheme,
    installed: InstalledTheme?,
    active: Boolean,
    progress: Float?,
    onClick: () -> Unit,
    onDownload: () -> Unit,
) {
    ListItem(
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick),
        headlineContent = {
            Text(theme.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        supportingContent = {
            Text(
                listOf(
                    theme.author.takeIf { it.isNotBlank() } ?: stringResource(R.string.theme_store_author_unknown),
                    theme.version.takeIf { it.isNotBlank() }?.let { stringResource(R.string.theme_store_detail_version, it) }.orEmpty(),
                    formatSize(theme.sizeBytes).takeIf { theme.sizeBytes > 0 }.orEmpty(),
                ).filter { it.isNotBlank() }.joinToString(" · "),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        leadingContent = {
            AsyncImage(
                model = theme.previewUrl,
                contentDescription = null,
                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(12.dp)),
            )
        },
        trailingContent = {
            when {
                progress != null -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.size(24.dp),
                        strokeWidth = 2.dp,
                    )
                    Text(
                        stringResource(R.string.theme_store_downloading, (progress * 100).toInt()),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }

                active -> Text(
                    stringResource(R.string.theme_store_in_use),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )

                installed != null -> Text(
                    stringResource(R.string.theme_store_downloaded),
                    style = MaterialTheme.typography.labelMedium,
                )

                else -> TextButton(onClick = onDownload) {
                    Text(stringResource(R.string.theme_store_download))
                }
            }
        },
    )
}

@Composable
private fun InstalledThemeRow(
    theme: InstalledTheme,
    active: Boolean,
    onApply: () -> Unit,
    onDelete: () -> Unit,
) {
    ListItem(
        modifier = Modifier.clip(RoundedCornerShape(16.dp)),
        headlineContent = {
            Text(theme.manifest.name.ifEmpty { theme.record.name.ifEmpty { theme.key } }, maxLines = 1)
        },
        supportingContent = {
            Text(
                listOf(
                    theme.manifest.author.ifBlank { theme.record.author }.ifBlank { stringResource(R.string.theme_store_author_unknown) },
                    formatSize(theme.sizeBytes),
                ).joinToString(" · "),
                maxLines = 1,
            )
        },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (active) {
                    Text(
                        stringResource(R.string.theme_store_in_use),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.width(4.dp))
                }
                TextButton(onClick = onApply) { Text(stringResource(R.string.theme_store_apply)) }
                IconButton(onClick = onDelete) {
                    Icon(HugeIcons.Delete01, contentDescription = stringResource(R.string.theme_store_delete))
                }
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ThemeDetailSheet(
    theme: StoreTheme,
    installed: InstalledTheme?,
    active: Boolean,
    progress: Float?,
    onDismiss: () -> Unit,
    onDownload: () -> Unit,
    onApply: () -> Unit,
    onDelete: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(theme.name, style = MaterialTheme.typography.headlineSmall)
            Text(
                listOf(
                    theme.author.ifBlank { stringResource(R.string.theme_store_author_unknown) },
                    stringResource(R.string.theme_store_detail_version, theme.version.ifBlank { "-" }),
                    formatSize(theme.sizeBytes),
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (theme.description.isNotBlank()) {
                Text(theme.description, style = MaterialTheme.typography.bodyMedium)
            }
            if (theme.tags.isNotEmpty()) {
                Text("#" + theme.tags.joinToString(" #"), style = MaterialTheme.typography.bodySmall)
            }
            if (theme.license.isNotBlank()) {
                Text("License: ${theme.license}", style = MaterialTheme.typography.bodySmall)
            }
            if (theme.changelog.isNotBlank()) {
                Text(theme.changelog, style = MaterialTheme.typography.bodySmall)
            }
            installed?.let {
                val parts = buildList {
                    add(stringResource(R.string.theme_store_part_colors))
                    add(stringResource(R.string.theme_store_part_dark_mode))
                } + buildList {
                    if (it.has(me.rerere.rikkahub.data.themestore.ThemeAsset.FONT)) add(stringResource(R.string.theme_store_part_font))
                    if (it.has(me.rerere.rikkahub.data.themestore.ThemeAsset.BACKGROUND)) add(stringResource(R.string.theme_store_part_wallpaper))
                }
                Text(
                    stringResource(R.string.theme_store_detail_contains) + ": " + parts.joinToString("、"),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (installed == null) {
                    Button(
                        onClick = onDownload,
                        enabled = progress == null,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            if (progress != null) {
                                stringResource(R.string.theme_store_downloading, (progress * 100).toInt())
                            } else {
                                stringResource(R.string.theme_store_download)
                            }
                        )
                    }
                } else {
                    Button(onClick = onApply, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.theme_store_apply))
                    }
                    OutlinedButton(onClick = onDelete) {
                        Text(stringResource(R.string.theme_store_delete))
                    }
                }
            }
            if (active) {
                Text(
                    stringResource(R.string.theme_store_in_use),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

@Composable
private fun ApplyThemeDialog(
    theme: InstalledTheme,
    parts: List<ThemePart>,
    onDismiss: () -> Unit,
    onApply: (Set<ThemePart>) -> Unit,
) {
    var selected by remember(theme.key) { mutableStateOf(parts.toSet()) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.theme_store_apply_title)) },
        text = {
            Column {
                Text(stringResource(R.string.theme_store_apply_parts), style = MaterialTheme.typography.labelMedium)
                parts.forEach { part ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = part in selected,
                            onCheckedChange = { checked ->
                                selected = if (checked) selected + part else selected - part
                            },
                        )
                        Text(partLabel(part))
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(R.string.theme_store_part_unsupported),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onApply(selected) }, enabled = selected.isNotEmpty()) {
                Text(stringResource(R.string.theme_store_apply_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.theme_store_close))
            }
        },
    )
}

@Composable
private fun partLabel(part: ThemePart): String = when (part) {
    ThemePart.COLORS -> stringResource(R.string.theme_store_part_colors)
    ThemePart.DARK_MODE -> stringResource(R.string.theme_store_part_dark_mode)
    ThemePart.FONT -> stringResource(R.string.theme_store_part_font)
    ThemePart.WALLPAPER -> stringResource(R.string.theme_store_part_wallpaper)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ThemeSourceSheet(
    state: ThemeStoreUiState,
    onDismiss: () -> Unit,
    onAdd: (String, String) -> Unit,
    onRemove: (ThemeSource) -> Unit,
    onSaveToken: (String) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var token by remember { mutableStateOf(state.accessToken) }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(stringResource(R.string.theme_store_source_title), style = MaterialTheme.typography.titleMedium)
            state.sources.forEach { source ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            source.name + if (source.builtIn) "" else " (${stringResource(R.string.theme_store_source_custom)})",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            source.primaryUrl,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (!source.builtIn) {
                        IconButton(onClick = { onRemove(source) }) {
                            Icon(HugeIcons.Delete01, contentDescription = stringResource(R.string.theme_store_source_delete))
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.theme_store_source_token), style = MaterialTheme.typography.labelMedium)
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = token,
                    onValueChange = { token = it },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.theme_store_source_token_summary)) },
                )
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = { onSaveToken(token) }) {
                    Text(stringResource(R.string.theme_store_add))
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.theme_store_source_add), style = MaterialTheme.typography.labelMedium)
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                placeholder = { Text(stringResource(R.string.theme_store_source_name)) },
            )
            OutlinedTextField(
                value = url,
                onValueChange = { url = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                placeholder = { Text(stringResource(R.string.theme_store_source_url)) },
            )
            Button(
                onClick = { onAdd(name, url) },
                enabled = url.startsWith("https://", ignoreCase = true),
            ) {
                Icon(HugeIcons.PlusSign, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.theme_store_add))
            }
        }
    }
}

private fun formatSize(bytes: Long): String = when {
    bytes <= 0 -> ""
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "${bytes / 1024} KB"
    else -> "%.1f MB".format(bytes / 1024.0 / 1024.0)
}

@Composable
private fun AdjustSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
) {
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium)
        Slider(value = value, onValueChange = onChange, valueRange = range)
    }
}
