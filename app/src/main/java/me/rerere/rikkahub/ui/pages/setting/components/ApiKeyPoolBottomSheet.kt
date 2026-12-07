package me.rerere.rikkahub.ui.pages.setting.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import kotlin.uuid.Uuid
import me.rerere.ai.provider.ApiKeyEntry
import me.rerere.ai.provider.KeyPoolStrategy
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Add01
import me.rerere.hugeicons.stroke.ArrowDown01
import me.rerere.hugeicons.stroke.Delete02
import me.rerere.hugeicons.stroke.DragDropVertical
import me.rerere.hugeicons.stroke.Key01
import me.rerere.hugeicons.stroke.Setting07
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.ai.util.resetKeyPoolCursor
import org.koin.compose.koinInject
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

/**
 * 密钥池面板。结构照 LastChat 的 ApiKeyPoolBottomSheet：
 * 顶部标题 + 设置/加号，下面是列表（可拖动排序、可删除），空池时显示空状态。
 *
 * 与上游的差异只在数据层：它读写 provider.apiKeyPool，这里读写 Settings.keyPools。
 * 健康状态（401/配额）没有搬 —— BDCC 没做失败上报，所以卡片不会变红。
 */
@Composable
fun ApiKeyPoolBottomSheet(
    providerId: Uuid,
    providerName: String,
    onDismiss: () -> Unit,
) {
    val settingsStore: SettingsStore = koinInject()
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val settings by settingsStore.settingsFlow.collectAsStateWithLifecycle()

    val pool = settings.keyPools[providerId.toString()].orEmpty()
    val strategy = settings.keyPoolStrategies[providerId.toString()] ?: KeyPoolStrategy.STICKY_UNTIL_FAILURE

    var showSettingsDialog by remember { mutableStateOf(false) }
    var showAddDialog by remember { mutableStateOf(false) }
    var editingEntry by remember { mutableStateOf<ApiKeyEntry?>(null) }

    val lazyListState = rememberLazyListState()
    val reorderableState = rememberReorderableLazyListState(lazyListState) { from, to ->
        val newList = pool.toMutableList().apply { add(to.index, removeAt(from.index)) }
        scope.launch {
            settingsStore.update { it.copy(keyPools = it.keyPools + (providerId.toString() to newList)) }
            resetKeyPoolCursor(providerId.toString())
        }
    }

    fun updatePool(next: List<ApiKeyEntry>) {
        scope.launch {
            settingsStore.update { it.copy(keyPools = it.keyPools + (providerId.toString() to next)) }
            resetKeyPoolCursor(providerId.toString())
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        dragHandle = {
            IconButton(onClick = {
                scope.launch {
                    sheetState.hide()
                    onDismiss()
                }
            }) {
                Icon(HugeIcons.ArrowDown01, contentDescription = null)
            }
        },
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text(
                        text = stringResource(R.string.key_pool_title),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = providerName.ifBlank { "Provider" },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { showSettingsDialog = true }) {
                        Icon(
                            imageVector = HugeIcons.Setting07,
                            contentDescription = stringResource(R.string.key_pool_strategy_title),
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                    IconButton(onClick = { showAddDialog = true }) {
                        Icon(
                            imageVector = HugeIcons.Add01,
                            contentDescription = stringResource(R.string.key_pool_add),
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(28.dp),
                        )
                    }
                }
            }

            if (pool.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 40.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(
                        imageVector = HugeIcons.Key01,
                        contentDescription = null,
                        modifier = Modifier.size(48.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                    )
                    Text(
                        text = stringResource(R.string.key_pool_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(
                        onClick = { showAddDialog = true },
                        shape = RoundedCornerShape(26.dp),
                    ) {
                        Icon(HugeIcons.Add01, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.key_pool_add))
                    }
                }
            } else {
                LazyColumn(
                    state = lazyListState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 480.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    contentPadding = PaddingValues(vertical = 4.dp),
                ) {
                    itemsIndexed(pool, key = { _, item -> item.id }) { index, entry ->
                        ReorderableItem(state = reorderableState, key = entry.id) { isDragging ->
                            ApiKeyCard(
                                entry = entry,
                                priority = index + 1,
                                maskedKey = maskKey(entry.key),
                                isDragging = isDragging,
                                onClick = { editingEntry = entry },
                                onToggleEnabled = { checked ->
                                    // 至少保留一个启用项，避免把池变成空集合
                                    if (checked || pool.any { it.id != entry.id && it.enabled }) {
                                        updatePool(
                                            pool.map { key ->
                                                if (key.id == entry.id) key.copy(enabled = checked) else key
                                            }
                                        )
                                    }
                                },
                                onDelete = { updatePool(pool.filterNot { it.id == entry.id }) },
                                dragHandle = {
                                    IconButton(
                                        onClick = {},
                                        modifier = Modifier
                                            .size(36.dp)
                                            .draggableHandle(),
                                    ) {
                                        Icon(
                                            imageVector = HugeIcons.DragDropVertical,
                                            contentDescription = null,
                                            modifier = Modifier.size(22.dp),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    if (showSettingsDialog) {
        ApiKeyPoolSettingsDialog(
            initialStrategy = strategy,
            onConfirm = { chosen ->
                scope.launch {
                    settingsStore.update {
                        it.copy(keyPoolStrategies = it.keyPoolStrategies + (providerId.toString() to chosen))
                    }
                    resetKeyPoolCursor(providerId.toString())
                }
                showSettingsDialog = false
            },
            onDismiss = { showSettingsDialog = false },
        )
    }

    if (showAddDialog) {
        val defaultName = when (pool.size) {
            0 -> "Primary"
            1 -> "Secondary"
            2 -> "Tertiary"
            else -> "Key ${pool.size + 1}"
        }
        ApiKeyEditDialog(
            title = stringResource(R.string.key_pool_add_title),
            initialName = defaultName,
            initialKey = "",
            onDismiss = { showAddDialog = false },
            onConfirm = { name, key ->
                updatePool(pool + ApiKeyEntry(name = name.ifBlank { defaultName }, key = key))
                showAddDialog = false
            },
        )
    }

    editingEntry?.let { entry ->
        ApiKeyEditDialog(
            title = stringResource(R.string.key_pool_edit_title),
            initialName = entry.name,
            initialKey = entry.key,
            onDismiss = { editingEntry = null },
            onConfirm = { name, key ->
                updatePool(
                    pool.map {
                        if (it.id == entry.id) it.copy(name = name.ifBlank { entry.name }, key = key) else it
                    },
                )
                editingEntry = null
            },
        )
    }
}

@Composable
private fun ApiKeyCard(
    entry: ApiKeyEntry,
    priority: Int,
    maskedKey: String,
    isDragging: Boolean,
    onClick: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onDelete: () -> Unit,
    dragHandle: @Composable () -> Unit,
) {
    Card(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        elevation = CardDefaults.cardElevation(defaultElevation = if (isDragging) 6.dp else 0.dp),
        modifier = Modifier
            .fillMaxWidth()
            .scale(if (isDragging) 0.95f else 1f)
            .alpha(if (entry.enabled) 1f else 0.55f),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(
                checked = entry.enabled,
                onCheckedChange = onToggleEnabled,
                modifier = Modifier.size(36.dp),
            )

            Spacer(modifier = Modifier.width(8.dp))

            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.size(28.dp),
            ) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = priority.toString(),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSecondary,
                    )
                }
            }

            Spacer(modifier = Modifier.width(16.dp))

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = entry.name.ifBlank { "Key $priority" },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = maskedKey,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Spacer(modifier = Modifier.width(8.dp))

            IconButton(onClick = onDelete) {
                Icon(
                    imageVector = HugeIcons.Delete02,
                    contentDescription = stringResource(R.string.key_pool_delete),
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(20.dp),
                )
            }

            dragHandle()
        }
    }
}

/** 只露尾 4 位，前面统一打点 —— 与上游一致。 */
private fun maskKey(key: String): String = when {
    key.length > 8 -> "••••" + key.takeLast(4)
    key.isNotBlank() -> "••••••••"
    else -> "••••••••"
}
