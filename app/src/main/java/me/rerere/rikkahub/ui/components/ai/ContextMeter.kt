package me.rerere.rikkahub.ui.components.ai

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.ai.tools.local.LocalToolOption
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.ui.theme.AppShapes
import me.rerere.rikkahub.utils.formatNumber
import java.text.NumberFormat
import kotlin.math.roundToInt

/** 当前会话的上下文占用：进度与官方用量口径一致，下方明细为 4 字符/token 估算。 */
data class ContextUsage(
    val used: Int,
    val total: Int,
    val cached: Int,
    val input: Int,
    val output: Int,
    val systemPrompt: Int,
    val tools: Int,
    val skills: Int,
    val subAgents: Int,
    val summary: Int,
    val conversation: Int,
    val toolCalls: Int,
    val reserved: Int,
    val steps: Int = 1,
    val totalInput: Int = 0,
    val totalCached: Int = 0,
    val totalOutput: Int = 0,
    val tps: Float? = null,
    val durationMillis: Long? = null,
) {
    val available: Int get() = (total - used - reserved).coerceAtLeast(0)
    val fractionUsed: Float get() = if (total <= 0) 0f else (used.toFloat() / total).coerceIn(0f, 1f)
    val fractionReserved: Float get() = if (total <= 0) 0f else (reserved.toFloat() / total).coerceIn(0f, 1f)
    val usedPercent: Int get() = if (total <= 0) 0 else
        ((used * 100f / total).roundToInt()).coerceIn(0, 100)
}

fun buildContextUsage(
    conversation: Conversation,
    model: Model?,
    assistant: Assistant?,
): ContextUsage? {
    val total = model?.contextLength?.takeIf { it > 0 } ?: return null
    val lastMessage = conversation.currentMessages
        .lastOrNull { it.role == me.rerere.ai.core.MessageRole.ASSISTANT }
        ?: return null
    val usage = lastMessage.lastRequestUsage() ?: return null
    val used = usage.promptTokens + usage.completionTokens
    if (used <= 0) return null
    val cached = usage.cachedTokens.coerceIn(0, usage.promptTokens)
    val uncachedInput = (usage.promptTokens - cached).coerceAtLeast(0)
    val output = usage.completionTokens.coerceAtLeast(0)
    // 以下明细都是 4 字符/token 的粗估，只用于卡片展示；总量用真实 usage
    val systemText = buildString {
        append(assistant?.systemPrompt.orEmpty())
        append(conversation.customSystemPrompt.orEmpty())
    }
    val systemTokens = (systemText.length / 4).coerceAtMost(usage.promptTokens)
    // 常驻任务工具：update_plan / get_goal / create_goal / update_goal，
    // 不依赖 localTools，每个请求都会带上；纯净模式把它们全部裁掉
    val pureMode = assistant?.pureMode == true
    val builtInToolTokens = if (pureMode) 0 else 4 * 120
    val toolDefinitionTokens = (
        if (pureMode) {
            // 纯净模式只留记忆 / 搜索 / 网页抓取，按 6+4 个工具粗估
            10 * 120
        } else {
            builtInToolTokens +
                (assistant?.localTools?.size ?: 0) * 120 +
                (assistant?.mcpServers?.size ?: 0) * 80
        }
        ).coerceAtMost((usage.promptTokens - systemTokens).coerceAtLeast(0))
    val skillTokens = (if (pureMode) 0 else (assistant?.enabledSkills?.size ?: 0) * 200)
        .coerceAtMost((usage.promptTokens - systemTokens - toolDefinitionTokens).coerceAtLeast(0))
    val subAgentTokens = (
        if (!pureMode && assistant?.localTools?.contains(LocalToolOption.SubAgents) == true) {
            (
                me.rerere.rikkahub.subagent.SubAgentDefaults.DEFAULT_SYSTEM_PROMPT.length +
                    assistant?.subAgentSystemPrompt.orEmpty().length
                ) / 4
        } else {
            0
        }
        ).coerceAtMost(
        (usage.promptTokens - systemTokens - toolDefinitionTokens - skillTokens).coerceAtLeast(0)
    )
    val summaryTokens = conversation.currentMessages
        .lastOrNull { it.isContextCheckpoint }
        ?.parts
        ?.filterIsInstance<UIMessagePart.Text>()
        ?.sumOf { it.text.length / 4 }
        ?: 0
    val summaryClamped = summaryTokens.coerceAtMost(
        (usage.promptTokens - systemTokens - toolDefinitionTokens - skillTokens - subAgentTokens)
            .coerceAtLeast(0)
    )
    val toolTokens = conversation.currentMessages.sumOf { message ->
        message.parts.filterIsInstance<UIMessagePart.Tool>().sumOf { tool ->
            tool.output.filterIsInstance<UIMessagePart.Text>().sumOf { it.text.length / 4 }
        }
    }.coerceAtMost(
        (usage.promptTokens - systemTokens - toolDefinitionTokens - skillTokens - subAgentTokens - summaryClamped)
            .coerceAtLeast(0)
    )
    val reserved = (assistant?.maxTokens ?: 0)
        .coerceAtLeast(0)
        .coerceAtMost((total - used).coerceAtLeast(0))
    val cumulative = lastMessage.usage ?: usage
    val duration = lastMessage.generationTimeMs?.takeIf { it > 0 }
    return ContextUsage(
        used = used,
        total = total,
        cached = cached,
        input = uncachedInput,
        output = output,
        systemPrompt = systemTokens,
        tools = toolDefinitionTokens,
        skills = skillTokens,
        subAgents = subAgentTokens,
        summary = summaryClamped,
        conversation = (usage.promptTokens - systemTokens - toolDefinitionTokens - skillTokens -
            subAgentTokens - summaryClamped - toolTokens).coerceAtLeast(0),
        toolCalls = toolTokens,
        reserved = reserved,
        steps = lastMessage.stepCount ?: 1,
        totalInput = cumulative.promptTokens,
        totalCached = cumulative.cachedTokens,
        totalOutput = cumulative.completionTokens,
        tps = duration?.let { cumulative.completionTokens.toFloat() / it * 1000f },
        durationMillis = duration,
    )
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ContextUsageOverlay(
    usage: ContextUsage,
    onDismiss: () -> Unit,
) {
    val barSegments = listOf(
        stringResource(R.string.context_meter_cached) to usage.cached,
        stringResource(R.string.context_meter_input) to usage.input,
        stringResource(R.string.context_meter_output) to usage.output,
    )
    val barColors = listOf(
        MaterialTheme.colorScheme.primary,
        MaterialTheme.colorScheme.primary.copy(alpha = 0.45f),
        MaterialTheme.colorScheme.tertiary,
    )
    val detailSegments = listOf(
        stringResource(R.string.context_meter_system_prompt) to usage.systemPrompt,
        stringResource(R.string.context_meter_tools) to usage.tools,
        stringResource(R.string.context_meter_skills) to usage.skills,
        stringResource(R.string.context_meter_subagents) to usage.subAgents,
        stringResource(R.string.context_meter_summary) to usage.summary,
        stringResource(R.string.context_meter_conversation) to usage.conversation,
        stringResource(R.string.context_meter_tool_calls) to usage.toolCalls,
        stringResource(R.string.context_meter_reserved) to usage.reserved,
    )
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
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.chat_message_usage_title),
                    style = MaterialTheme.typography.titleMedium,
                )
                Row(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = stringResource(R.string.chat_message_usage_context),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "${usage.used.formatNumber()} / ${usage.total.formatNumber()} · ${usage.usedPercent}%",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }

                // 官方 ContextUsageBar：8dp 高，段间 2dp 间隙，剩余窗口补轨道色
                val capacity = maxOf(usage.total, usage.used, 1)
                val free = (capacity - usage.used).coerceAtLeast(0)
                val visibleSegments = barSegments.mapIndexedNotNull { index, pair ->
                    if (pair.second > 0) Triple(index, pair.first, pair.second) else null
                }
                val trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                ) {
                    val gap = 2.dp.toPx()
                    val radius = CornerRadius(size.height / 2)
                    val gaps = if (free > 0) visibleSegments.size else (visibleSegments.size - 1).coerceAtLeast(0)
                    val available = size.width - gap * gaps
                    var x = 0f
                    visibleSegments.forEach { (colorIndex, _, value) ->
                        if (x >= size.width) return@forEach
                        val width = (value.toFloat() / capacity * available).coerceAtLeast(size.height)
                        drawRoundRect(
                            color = barColors[colorIndex],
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
                }

                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    barSegments.forEachIndexed { index, (label, value) ->
                        if (value > 0) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .background(barColors[index], CircleShape)
                                )
                                Text(
                                    text = "$label ${value.formatExact()}",
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                        }
                    }
                }

                if (usage.steps > 1) {
                    UsageRow(
                        label = stringResource(R.string.chat_message_usage_step_count),
                        value = usage.steps.toString(),
                    )
                    UsageRow(
                        label = stringResource(R.string.chat_message_usage_total_input),
                        value = usage.totalInput.formatExact(),
                    )
                    if (usage.totalCached > 0) {
                        UsageRow(
                            label = stringResource(R.string.chat_message_usage_total_cached),
                            value = usage.totalCached.formatExact(),
                        )
                    }
                    UsageRow(
                        label = stringResource(R.string.chat_message_usage_total_output),
                        value = usage.totalOutput.formatExact(),
                    )
                }
                usage.tps?.let { tps ->
                    UsageRow(
                        label = stringResource(R.string.chat_message_usage_speed),
                        value = "%.1f tok/s".format(tps),
                    )
                }
                usage.durationMillis?.let { duration ->
                    UsageRow(
                        label = stringResource(R.string.chat_message_usage_duration),
                        value = "%.1fs".format(duration / 1000f),
                    )
                }

                if (detailSegments.any { it.second > 0 }) {
                    HorizontalDivider(
                        modifier = Modifier.padding(top = 4.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                    )
                    Text(
                        text = stringResource(R.string.context_meter_estimated),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        detailSegments.forEach { (label, value) ->
                            if (value > 0) {
                                Text(
                                    text = "$label ${compactTokenCount(value)}",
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
}

@Composable
private fun UsageRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.Start),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

private fun compactTokenCount(tokens: Int): String = when {
    tokens >= 1_000_000 -> "%.1fM".format(tokens / 1_000_000f)
    tokens >= 1_000 -> "%.1fK".format(tokens / 1_000f)
    else -> tokens.toString()
}

private fun Int.formatExact(): String = NumberFormat.getIntegerInstance().format(this)
