package me.rerere.rikkahub.ui.components.ai

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.supportsQuota
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.ai.tools.local.LocalToolOption
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.ui.components.ui.AutoAIIcon
import me.rerere.rikkahub.ui.theme.AppShapes
import me.rerere.rikkahub.utils.formatNumber
import kotlin.math.roundToInt

/** Token categories used by the Taixu-style context card. */
data class ContextBreakdown(
    val systemPrompt: Int = 0,
    val toolDefinitions: Int = 0,
    val rules: Int = 0,
    val skills: Int = 0,
    val mcp: Int = 0,
    val subAgents: Int = 0,
    val summary: Int = 0,
    val conversation: Int = 0,
) {
    val total: Int
        get() = systemPrompt + toolDefinitions + rules + skills + mcp +
            subAgents + summary + conversation
}

data class ContextUsage(
    val used: Int,
    val total: Int,
    val threshold: Int,
    val breakdown: ContextBreakdown,
    val actualUsed: Int,
    val cached: Int,
    val input: Int,
    val output: Int,
    val reserved: Int,
) {
    val available: Int get() = (total - used - reserved).coerceAtLeast(0)
    val fractionUsed: Float get() = if (total <= 0) 0f else (used.toFloat() / total).coerceIn(0f, 1f)
    val fractionThreshold: Float get() =
        if (total <= 0) 0f else (threshold.toFloat() / total).coerceIn(0f, 1f)

    val usedPercent: Int get() = if (total <= 0) 0 else
        ((used * 100f / total).roundToInt()).coerceIn(0, 100)

    val thresholdPercent: Int get() = if (total <= 0) 0 else
        ((threshold * 100f / total).roundToInt()).coerceIn(0, 100)
}

fun buildContextUsage(
    conversation: Conversation,
    model: Model?,
    assistant: Assistant?,
    settings: Settings,
    autoCompressThreshold: Float,
): ContextUsage? {
    val total = model?.contextLength?.takeIf { it > 0 } ?: return null
    val lastAssistant = conversation.currentMessages
        .lastOrNull { it.role == me.rerere.ai.core.MessageRole.ASSISTANT }
    val lastUsage = lastAssistant?.lastRequestUsage()
    val actualUsed = lastUsage?.let { it.promptTokens + it.completionTokens } ?: 0
    val cached = lastUsage?.let { it.cachedTokens.coerceIn(0, it.promptTokens) } ?: 0
    val input = (lastUsage?.promptTokens?.minus(cached) ?: 0).coerceAtLeast(0)
    val output = lastUsage?.completionTokens?.coerceAtLeast(0) ?: 0

    val pureMode = assistant?.pureMode == true
    val systemText = buildString {
        append(assistant?.systemPrompt.orEmpty())
        append(conversation.customSystemPrompt.orEmpty())
    }
    val systemTokens = estimateTokens(systemText)

    val rulesText = buildString {
        assistant?.presetMessages?.forEach { message ->
            message.parts.filterIsInstance<UIMessagePart.Text>().forEach { append(it.text) }
        }
        settings.modeInjections
            .filter { it.enabled && assistant?.modeInjectionIds?.contains(it.id) == true }
            .forEach { append(it.content) }
        settings.lorebooks
            .filter { it.enabled && assistant?.lorebookIds?.contains(it.id) == true }
            .flatMap { it.entries }
            .filter { it.enabled }
            .forEach { append(it.content) }
    }
    val rulesTokens = estimateTokens(rulesText)

    val builtInTools = if (pureMode) 0 else 4 * 120
    val localToolTokens = if (pureMode) 10 * 120 else (assistant?.localTools?.size ?: 0) * 120
    val toolDefinitionTokens = builtInTools + localToolTokens
    val mcpTokens = if (pureMode) 0 else (assistant?.mcpServers?.size ?: 0) * 80
    val skillTokens = if (pureMode) 0 else
        assistant?.enabledSkills.orEmpty().sumOf { it.length + 160 }
    val subAgentTokens = if (!pureMode &&
        assistant?.localTools?.contains(LocalToolOption.SubAgents) == true
    ) {
        estimateTokens(
            me.rerere.rikkahub.subagent.SubAgentDefaults.DEFAULT_SYSTEM_PROMPT +
                assistant.subAgentSystemPrompt
        )
    } else {
        0
    }

    val summaryText = conversation.currentMessages
        .lastOrNull { it.isContextCheckpoint }
        ?.parts
        ?.filterIsInstance<UIMessagePart.Text>()
        ?.joinToString("\n") { it.text }
        .orEmpty()
    val summaryTokens = estimateTokens(summaryText)

    var conversationTokens = 0
    conversation.currentMessages.forEach { message ->
        if (message.isContextCheckpoint) return@forEach
        message.parts.forEach { part ->
            conversationTokens += when (part) {
                is UIMessagePart.Text -> estimateTokens(part.text)
                is UIMessagePart.Reasoning -> estimateTokens(part.reasoning)
                is UIMessagePart.Tool -> {
                    estimateTokens(part.toolName) + estimateTokens(part.input) +
                        part.output.sumOf { outputPart ->
                            if (outputPart is UIMessagePart.Text) estimateTokens(outputPart.text) else 0
                        }
                }
                is UIMessagePart.ServerTool -> {
                    estimateTokens(part.toolName) +
                        estimateTokens(part.input?.toString().orEmpty()) +
                        estimateTokens(part.output?.toString().orEmpty())
                }
                is UIMessagePart.Image, is UIMessagePart.Video, is UIMessagePart.Audio -> 1_600
                is UIMessagePart.Document -> 800
                else -> 0
            }
        }
    }

    val breakdown = ContextBreakdown(
        systemPrompt = systemTokens,
        toolDefinitions = toolDefinitionTokens,
        rules = rulesTokens,
        skills = skillTokens,
        mcp = mcpTokens,
        subAgents = subAgentTokens,
        summary = summaryTokens,
        conversation = conversationTokens,
    )
    val used = breakdown.total
    val reserved = (assistant?.maxTokens ?: 0)
        .coerceAtLeast(0)
        .coerceAtMost((total - used).coerceAtLeast(0))
    return ContextUsage(
        used = used,
        total = total,
        threshold = (total * autoCompressThreshold.coerceIn(0.1f, 1f)).roundToInt(),
        breakdown = breakdown,
        actualUsed = actualUsed,
        cached = cached,
        input = input,
        output = output,
        reserved = reserved,
    )
}

/**
 * Character-based token estimate shared by the card. CJK, ASCII letters/digits and punctuation
 * have different byte/token ratios; a flat length/4 is systematically wrong for Chinese content.
 */
internal fun estimateTokens(text: String): Int {
    if (text.isBlank()) return 0
    var cjk = 0
    var ascii = 0
    var punctuation = 0
    text.forEach { ch ->
        when {
            ch.code in 0x2E80..0x9FFF ||
                ch.code in 0xAC00..0xD7AF ||
                ch.code in 0xFF00..0xFFEF -> cjk++
            ch.isWhitespace() -> Unit
            ch.isLetterOrDigit() -> ascii++
            else -> punctuation++
        }
    }
    return (cjk / 1.8f + ascii / 2.5f + punctuation / 2.8f).toInt().coerceAtLeast(1)
}

@Composable
fun ContextMeterButton(
    usage: ContextUsage,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val container = MaterialTheme.colorScheme.surfaceContainer
    val trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
    val progressColor = when {
        usage.fractionUsed >= 0.8f -> MaterialTheme.colorScheme.error
        usage.fractionUsed >= 0.4f -> Color(0xFFFFC857)
        else -> MaterialTheme.colorScheme.primary
    }
    Surface(
        modifier = modifier
            .size(40.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        shape = CircleShape,
        color = container,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Canvas(modifier = Modifier.size(24.dp)) {
                val stroke = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round)
                drawArc(
                    color = trackColor,
                    startAngle = -90f,
                    sweepAngle = 360f,
                    useCenter = false,
                    style = stroke,
                )
                if (usage.fractionUsed > 0f) {
                    drawArc(
                        color = progressColor,
                        startAngle = -90f,
                        sweepAngle = usage.fractionUsed * 360f,
                        useCenter = false,
                        style = stroke,
                    )
                }
            }
        }
    }
}

private data class Category(
    val label: String,
    val tokens: Int,
    val color: Color,
)

@Composable
fun ContextUsageOverlay(
    usage: ContextUsage,
    provider: ProviderSetting?,
    onDismiss: () -> Unit,
) {
    val palette = listOf(
        Color(0xFF8AB4F8),
        Color(0xFFFFD166),
        Color(0xFFC69AF7),
        Color(0xFF4DD0E1),
        Color(0xFF7ED99B),
        Color(0xFFB39DDB),
        Color(0xFFFF8A80),
        Color(0xFF90A4AE),
    )
    val categories = listOf(
        Category(stringResource(R.string.context_meter_system_prompt), usage.breakdown.systemPrompt, palette[0]),
        Category(stringResource(R.string.context_meter_tool_definitions), usage.breakdown.toolDefinitions, palette[1]),
        Category(stringResource(R.string.context_meter_rules), usage.breakdown.rules, palette[2]),
        Category(stringResource(R.string.context_meter_skills), usage.breakdown.skills, palette[3]),
        Category(stringResource(R.string.context_meter_mcp), usage.breakdown.mcp, palette[4]),
        Category(stringResource(R.string.context_meter_subagents), usage.breakdown.subAgents, palette[5]),
        Category(stringResource(R.string.context_meter_summary), usage.breakdown.summary, palette[6]),
        Category(stringResource(R.string.context_meter_conversation), usage.breakdown.conversation, palette[7]),
    )
    val trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
    val markerColor = MaterialTheme.colorScheme.onSurface

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.18f))
            .clickable(onClick = onDismiss),
    ) {
        Surface(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 56.dp, start = 16.dp, end = 16.dp)
                .fillMaxWidth(),
            shape = AppShapes.CardMedium,
            color = MaterialTheme.colorScheme.surfaceContainer,
            onClick = {},
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = stringResource(R.string.context_meter_title),
                    style = MaterialTheme.typography.titleMedium,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.context_meter_used_short, usage.usedPercent),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = stringResource(
                            R.string.context_meter_tokens_summary,
                            usage.used.formatNumber(),
                            usage.total.formatNumber(),
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = stringResource(
                        R.string.context_meter_compaction_threshold,
                        usage.threshold.formatNumber(),
                        usage.thresholdPercent,
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                ) {
                    val gap = 2.dp.toPx()
                    val radius = CornerRadius(size.height / 2)
                    val visible = categories.mapIndexedNotNull { index, category ->
                        if (category.tokens > 0) Triple(index, category.tokens, category.color) else null
                    }
                    val free = (usage.total - usage.used).coerceAtLeast(0)
                    val gaps = if (free > 0) visible.size else (visible.size - 1).coerceAtLeast(0)
                    val available = size.width - gap * gaps
                    var x = 0f
                    visible.forEach { (_, tokens, color) ->
                        if (x >= size.width) return@forEach
                        val width = (tokens.toFloat() / usage.total * available)
                            .coerceAtLeast(size.height)
                        drawRoundRect(
                            color = color,
                            topLeft = Offset(x, 0f),
                            size = Size(width.coerceAtMost(size.width - x), size.height),
                            cornerRadius = radius,
                        )
                        x += width + gap
                    }
                    if (free > 0 && x < size.width) {
                        drawRoundRect(
                            color = trackColor,
                            topLeft = Offset(x, 0f),
                            size = Size(size.width - x, size.height),
                            cornerRadius = radius,
                        )
                    }
                    if (usage.threshold in 1 until usage.total) {
                        val markerX = size.width * usage.fractionThreshold
                        drawLine(
                            color = markerColor,
                            start = Offset(markerX, -2.dp.toPx()),
                            end = Offset(markerX, size.height + 2.dp.toPx()),
                            strokeWidth = 2.dp.toPx(),
                        )
                    }
                }

                categories.forEach { category ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(category.color)
                        )
                        Text(
                            text = category.label,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier
                                .weight(1f)
                                .padding(start = 10.dp),
                        )
                        Text(
                            text = category.tokens.formatNumber(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                if (usage.actualUsed > 0) {
                    HorizontalDivider(
                        modifier = Modifier.padding(top = 4.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                    )
                    Text(
                        text = stringResource(
                            R.string.context_meter_actual_usage,
                            usage.actualUsed.formatNumber(),
                            usage.cached.formatNumber(),
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                if (provider != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        AutoAIIcon(
                            name = provider.name,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            text = provider.name,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                        if (provider.supportsQuota) {
                            ProviderQuotaText(
                                providerSetting = provider,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}
