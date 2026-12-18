package me.rerere.rikkahub.ui.pages.setting

import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.Switch
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Add01
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.Colors
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.ui.theme.LocalDarkMode

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.datastore.RpStyleRule
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.richtext.MarkdownBlock
import me.rerere.rikkahub.ui.components.richtext.RpStyleRules
import me.rerere.rikkahub.utils.plus
import org.koin.androidx.compose.koinViewModel

@Composable
fun SettingRpOptimizationsPage(vm: SettingVM = koinViewModel()) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    var displaySetting by remember(settings) { mutableStateOf(settings.displaySetting) }
    var showAddDialog by remember { mutableStateOf(false) }
    var editingRule by remember { mutableStateOf<RpStyleRule?>(null) }

    fun updateDisplaySetting(rules: List<RpStyleRule>) {
        val newSetting = displaySetting.copy(rpStyleRules = rules)
        displaySetting = newSetting
        vm.updateSettings { it.copy(displaySetting = newSetting) }
    }

    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val lazyListState = rememberLazyListState()

    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text(stringResource(R.string.setting_rp_optimizations_title)) },
                scrollBehavior = scrollBehavior,
                navigationIcon = { BackButton() },
                colors = CustomColors.topBarColors,
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { showAddDialog = true },
                shape = RoundedCornerShape(20.dp)
            ) {
                Icon(HugeIcons.Add01, stringResource(R.string.setting_rp_add_rule))
            }
        },
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection)
    ) { contentPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .consumeWindowInsets(contentPadding),
            state = lazyListState,
            contentPadding = contentPadding + PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Description
            item {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = if (LocalDarkMode.current) MaterialTheme.colorScheme.surfaceContainerLow else MaterialTheme.colorScheme.surfaceContainerHighest
                    ),
                    shape = RoundedCornerShape(20.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.setting_rp_custom_text_styling),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = stringResource(R.string.setting_rp_custom_text_styling_desc),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        
                        // Supported patterns section
                        Text(
                            text = stringResource(R.string.setting_rp_supported_patterns),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Column(
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            listOf(
                                "*" to stringResource(R.string.setting_rp_italic),
                                "**" to stringResource(R.string.setting_rp_bold),
                                "~~" to stringResource(R.string.setting_rp_strikethrough),
                                "`" to stringResource(R.string.setting_rp_inline_code),
                                "#" to stringResource(R.string.setting_rp_heading_level, 1),
                                "##" to stringResource(R.string.setting_rp_heading_level, 2),
                                "###" to stringResource(R.string.setting_rp_heading_level, 3),
                                "####" to stringResource(R.string.setting_rp_heading_level, 4),
                                "#####" to stringResource(R.string.setting_rp_heading_level, 5),
                                "######" to stringResource(R.string.setting_rp_heading_level, 6),
                                ">" to stringResource(R.string.setting_rp_blockquotes)
                            ).forEach { (pattern, desc) ->
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = pattern,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                        modifier = Modifier
                                            .background(
                                                MaterialTheme.colorScheme.surfaceVariant,
                                                RoundedCornerShape(4.dp)
                                            )
                                            .padding(horizontal = 6.dp, vertical = 2.dp),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = desc,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Rules list
            if (displaySetting.rpStyleRules.isEmpty()) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = if (LocalDarkMode.current) MaterialTheme.colorScheme.surfaceContainerLow else MaterialTheme.colorScheme.surfaceContainerHighest
                        ),
                        shape = RoundedCornerShape(20.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(32.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = stringResource(R.string.setting_rp_no_rules),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                items(displaySetting.rpStyleRules, key = { it.id }) { rule ->
                    RpStyleRuleItem(
                        rule = rule,
                        onToggle = { enabled ->
                            updateDisplaySetting(
                                displaySetting.rpStyleRules.map {
                                    if (it.id == rule.id) it.copy(enabled = enabled) else it
                                }
                            )
                        },
                        onEdit = { editingRule = rule },
                        onDelete = {
                            updateDisplaySetting(
                                displaySetting.rpStyleRules.filter { it.id != rule.id }
                            )
                        }
                    )
                }
            }

            // Preview section
            if (displaySetting.rpStyleRules.isNotEmpty()) {
                item {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.setting_fonts_preview),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 16.dp)
                    )
                }
                item {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = if (LocalDarkMode.current) MaterialTheme.colorScheme.surfaceContainerLow else MaterialTheme.colorScheme.surfaceContainerHighest
                        ),
                        shape = RoundedCornerShape(20.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            displaySetting.rpStyleRules.filter { it.enabled }.forEach { rule ->
                                val color = RpStyleRules.parseColorHex(rule.colorHex)
                                    ?.let { Color(it) }
                                    ?: MaterialTheme.colorScheme.onSurface
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(16.dp)
                                            .clip(CircleShape)
                                            .background(color)
                                    )
                                    // 用真实渲染管线预览，*动作* 就是斜体灰、%强调% 就是黄色
                                    MarkdownBlock(
                                        content = rpSampleText(rule.pattern),
                                        rpRulesOverride = listOf(rule.copy(enabled = true)),
                                        style = MaterialTheme.typography.bodyMedium,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Add/Edit Dialog
    if (showAddDialog || editingRule != null) {
        RpStyleRuleDialog(
            rule = editingRule,
            existingPatterns = displaySetting.rpStyleRules
                .filter { it.id != editingRule?.id }
                .map { it.pattern.trim() },
            onDismiss = {
                showAddDialog = false
                editingRule = null
            },
            onSave = { newRule ->
                if (editingRule != null) {
                    // Edit existing
                    updateDisplaySetting(
                        displaySetting.rpStyleRules.map {
                            if (it.id == editingRule!!.id) newRule else it
                        }
                    )
                } else {
                    // Add new
                    updateDisplaySetting(displaySetting.rpStyleRules + newRule)
                }
                showAddDialog = false
                editingRule = null
            }
        )
    }
}

/** 设置页预览/列表用的示例文本：让每个 pattern 都能直接看出效果 */
private fun rpSampleText(pattern: String): String = when (pattern) {
    "*" -> "*动作描写*"
    "**" -> "**加粗文本**"
    "~~" -> "~~删除文本~~"
    "`" -> "`code`"
    "#", "##", "###", "####", "#####", "######" -> "$pattern 标题文本"
    ">" -> "> 引用文本"
    "\"", "「", "『" -> "\"引号文字\""
    else -> "${pattern}强调文本${pattern}"
}

/** 弹窗里一键填 pattern 的常用项（跟 Supported Patterns 对应，外加常见的自定义包裹） */
private val RP_PICK_PATTERNS = listOf(
    "*", "**", "~~", "`", "#", "##", "###", "####", "#####", "######", ">", "%", "||",
)

@Composable
private fun RpStyleRuleItem(
    rule: RpStyleRule,
    onToggle: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val previewColor = RpStyleRules.parseColorHex(rule.colorHex)?.let { Color(it) }
        ?: MaterialTheme.colorScheme.onSurface

    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (LocalDarkMode.current) MaterialTheme.colorScheme.surfaceContainerLow else MaterialTheme.colorScheme.surfaceContainerHighest
        ),
        shape = RoundedCornerShape(20.dp),
        onClick = onEdit
    ) {
        ListItem(
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            headlineContent = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(20.dp)
                            .clip(CircleShape)
                            .background(previewColor)
                    )
                    MarkdownBlock(
                        content = rpSampleText(rule.pattern),
                        rpRulesOverride = listOf(rule.copy(enabled = true)),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                }
            },
            supportingContent = {
                Text(
                    text = rule.colorHex,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            trailingContent = {
                Row(
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onDelete) {
                        Icon(
                            HugeIcons.Delete01,
                            stringResource(R.string.setting_tts_filter_delete),
                            tint = MaterialTheme.colorScheme.error
                        )
                    }
                    Switch(
                        checked = rule.enabled,
                        onCheckedChange = onToggle
                    )
                }
            }
        )
    }
}

@Composable
private fun RpStyleRuleDialog(
    rule: RpStyleRule?,
    existingPatterns: List<String>,
    onDismiss: () -> Unit,
    onSave: (RpStyleRule) -> Unit
) {
    var pattern by remember { mutableStateOf(rule?.pattern ?: "") }
    var colorHex by remember { mutableStateOf(rule?.colorHex ?: "#808080") }
    val trimmedPattern = pattern.trim()
    val colorValid = RpStyleRules.parseColorHex(colorHex) != null
    val patternDuplicate = trimmedPattern.isNotEmpty() && trimmedPattern in existingPatterns
    val canSave = trimmedPattern.isNotEmpty() && colorValid && !patternDuplicate
    // Parse current color for sliders
    val currentColor = RpStyleRules.parseColorHex(colorHex)?.let { Color(it) } ?: Color.Gray
    var red by remember { mutableStateOf((currentColor.red * 255).toInt()) }
    var green by remember { mutableStateOf((currentColor.green * 255).toInt()) }
    var blue by remember { mutableStateOf((currentColor.blue * 255).toInt()) }
    
    // Update colorHex when RGB sliders change
    fun updateColorFromRgb() {
        colorHex = String.format("#%02X%02X%02X", red, green, blue)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (rule != null) {
                    stringResource(R.string.setting_rp_edit_rule)
                } else {
                    stringResource(R.string.setting_rp_add_rule)
                }
            )
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                OutlinedTextField(
                    value = pattern,
                    onValueChange = { pattern = it },
                    label = { Text(stringResource(R.string.setting_rp_pattern)) },
                    placeholder = { Text(stringResource(R.string.setting_rp_pattern_placeholder)) },
                    singleLine = true,
                    isError = patternDuplicate,
                    modifier = Modifier.fillMaxWidth(),
                    supportingText = {
                        if (patternDuplicate) {
                            Text(stringResource(R.string.setting_rp_duplicate_pattern))
                        } else when (pattern) {
                            "#", "##", "###", "####", "#####", "######" -> 
                                Text(stringResource(R.string.setting_rp_heading_level, pattern.length))
                            ">" -> Text(stringResource(R.string.setting_rp_blockquotes))
                            "*" -> Text(stringResource(R.string.setting_rp_italic))
                            "**" -> Text(stringResource(R.string.setting_rp_bold))
                            "~~" -> Text(stringResource(R.string.setting_rp_strikethrough))
                            "`" -> Text(stringResource(R.string.setting_rp_inline_code))
                            else -> if (pattern.isNotEmpty()) {
                                Text(stringResource(R.string.setting_rp_custom_preview, pattern))
                            } else {
                                Text(stringResource(R.string.setting_rp_enter_pattern))
                            }
                        }
                    },
                    shape = RoundedCornerShape(12.dp),
                )

                // 常用模式一点就填（不用记 * ** ~~ % || 这些）
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    RP_PICK_PATTERNS.forEach { item ->
                        val selected = pattern == item
                        Text(
                            text = item,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (selected) {
                                MaterialTheme.colorScheme.onPrimary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier
                                .background(
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.surfaceVariant
                                    },
                                    shape = RoundedCornerShape(8.dp),
                                )
                                .clickable { pattern = item }
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }

                OutlinedTextField(
                    value = colorHex,
                    onValueChange = {
                        colorHex = it
                        // Try to update RGB sliders from hex
                        RpStyleRules.parseColorHex(it)?.let { argb ->
                            val c = Color(argb)
                            red = (c.red * 255).toInt()
                            green = (c.green * 255).toInt()
                            blue = (c.blue * 255).toInt()
                        }
                    },
                    label = { Text(stringResource(R.string.setting_rp_color_hex)) },
                    placeholder = { Text("#808080") },
                    singleLine = true,
                    isError = !colorValid,
                    supportingText = {
                        if (!colorValid) Text(stringResource(R.string.setting_rp_invalid_color))
                    },
                    modifier = Modifier.fillMaxWidth(),
                    leadingIcon = {
                        val color = RpStyleRules.parseColorHex(colorHex)?.let { Color(it) } ?: Color.Gray
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(color)
                        )
                    },
                    shape = RoundedCornerShape(12.dp),
                )
                
                // Color presets row
                Text(
                    text = stringResource(R.string.setting_rp_presets),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    listOf(
                        "#808080", // Gray
                        "#FFD700", // Yellow
                        "#87CEEB", // Light Blue
                        "#90EE90", // Light Green
                        "#FFB6C1", // Pink
                        "#FF6B6B"  // Red
                    ).forEach { hex ->
                        val color = RpStyleRules.parseColorHex(hex)?.let { Color(it) } ?: Color.Gray
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(color)
                                .clickable {
                                    colorHex = hex
                                    val c = color
                                    red = (c.red * 255).toInt()
                                    green = (c.green * 255).toInt()
                                    blue = (c.blue * 255).toInt()
                                }
                        )
                    }
                }
                
                // RGB sliders - always visible for custom color selection
                Column(
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.padding(top = 8.dp)
                ) {
                    // Red slider
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("R", modifier = Modifier.width(20.dp), color = Color.Red)
                        androidx.compose.material3.Slider(
                            value = red.toFloat(),
                            onValueChange = { red = it.toInt(); updateColorFromRgb() },
                            valueRange = 0f..255f,
                            modifier = Modifier.weight(1f)
                        )
                        Text("$red", modifier = Modifier.width(36.dp))
                    }
                    // Green slider
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("G", modifier = Modifier.width(20.dp), color = Color.Green)
                        androidx.compose.material3.Slider(
                            value = green.toFloat(),
                            onValueChange = { green = it.toInt(); updateColorFromRgb() },
                            valueRange = 0f..255f,
                            modifier = Modifier.weight(1f)
                        )
                        Text("$green", modifier = Modifier.width(36.dp))
                    }
                    // Blue slider
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("B", modifier = Modifier.width(20.dp), color = Color.Blue)
                        androidx.compose.material3.Slider(
                            value = blue.toFloat(),
                            onValueChange = { blue = it.toInt(); updateColorFromRgb() },
                            valueRange = 0f..255f,
                            modifier = Modifier.weight(1f)
                        )
                        Text("$blue", modifier = Modifier.width(36.dp))
                    }
                }

                // 实时预览：用真实渲染管线按当前 pattern + 颜色渲染一行
                if (pattern.isNotBlank()) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = stringResource(R.string.setting_rp_preview),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                            ),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            MarkdownBlock(
                                content = rpSampleText(pattern),
                                rpRulesOverride = listOf(
                                    RpStyleRule(pattern = pattern, colorHex = colorHex, enabled = true),
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = canSave,
                onClick = {
                    if (canSave) {
                        onSave(
                            RpStyleRule(
                                id = rule?.id ?: kotlin.uuid.Uuid.random().toString(),
                                pattern = trimmedPattern,
                                colorHex = colorHex,
                                enabled = rule?.enabled ?: true
                            )
                        )
                    }
                }
            ) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        }
    )
}

