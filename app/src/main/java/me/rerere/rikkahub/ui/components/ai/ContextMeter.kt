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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.ai.tools.local.LocalToolOption
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.lastContextTokens
import me.rerere.rikkahub.ui.theme.AppShapes
import me.rerere.ai.provider.Model

/** 当前会话的上下文占用估算。分段只用于展示，不参与生成逻辑。 */
data class ContextUsage(
    val used: Int,
    val total: Int,
    val systemPrompt: Int,
    val tools: Int,
    val skills: Int,
    val subAgents: Int,
    val summary: Int,
    val conversation: Int,
    val toolCalls: Int,
    val reserved: Int,
) {
    val available: Int get() = (total - used - reserved).coerceAtLeast(0)
    val fractionUsed: Float get() = if (total <= 0) 0f else (used.toFloat() / total).coerceIn(0f, 1f)
    val fractionReserved: Float get() = if (total <= 0) 0f else (reserved.toFloat() / total).coerceIn(0f, 1f)
    val availablePercent: Int get() = (100 - ((used + reserved) * 100f / total).toInt()).coerceIn(0, 100)
}

fun buildContextUsage(
    conversation: Conversation,
    model: Model?,
    assistant: Assistant?,
): ContextUsage? {
    val total = model?.contextLength?.takeIf { it > 0 } ?: return null
    val used = conversation.lastContextTokens()?.takeIf { it > 0 } ?: return null
    // 以下分段都是 4 字符/token 的粗估，只用于卡片展示
    val systemText = buildString {
        append(assistant?.systemPrompt.orEmpty())
        append(conversation.customSystemPrompt.orEmpty())
    }
    val systemTokens = (systemText.length / 4).coerceAtMost(used)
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
        ).coerceAtMost((used - systemTokens).coerceAtLeast(0))
    val skillTokens = (if (pureMode) 0 else (assistant?.enabledSkills?.size ?: 0) * 200)
        .coerceAtMost((used - systemTokens - toolDefinitionTokens).coerceAtLeast(0))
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
        (used - systemTokens - toolDefinitionTokens - skillTokens).coerceAtLeast(0)
    )
    val summaryTokens = conversation.currentMessages
        .lastOrNull { it.isContextCheckpoint }
        ?.parts
        ?.filterIsInstance<UIMessagePart.Text>()
        ?.sumOf { it.text.length / 4 }
        ?: 0
    val summaryClamped = summaryTokens.coerceAtMost(
        (used - systemTokens - toolDefinitionTokens - skillTokens - subAgentTokens)
            .coerceAtLeast(0)
    )
    val toolTokens = conversation.currentMessages.sumOf { message ->
        message.parts.filterIsInstance<UIMessagePart.Tool>().sumOf { tool ->
            tool.output.filterIsInstance<UIMessagePart.Text>().sumOf { it.text.length / 4 }
        }
    }.coerceAtMost(
        (used - systemTokens - toolDefinitionTokens - skillTokens - subAgentTokens - summaryClamped)
            .coerceAtLeast(0)
    )
    val reserved = (assistant?.maxTokens ?: 0)
        .coerceAtLeast(0)
        .coerceAtMost((total - used).coerceAtLeast(0))
    return ContextUsage(
        used = used,
        total = total,
        systemPrompt = systemTokens,
        tools = toolDefinitionTokens,
        skills = skillTokens,
        subAgents = subAgentTokens,
        summary = summaryClamped,
        conversation = (used - systemTokens - toolDefinitionTokens - skillTokens -
            subAgentTokens - summaryClamped - toolTokens).coerceAtLeast(0),
        toolCalls = toolTokens,
        reserved = reserved,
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
    val reserveColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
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
                if (usage.fractionReserved > 0f) {
                    drawArc(
                        color = reserveColor,
                        startAngle = -90f + (usage.fractionUsed + usage.fractionReserved) * 360f,
                        sweepAngle = usage.fractionReserved * 360f,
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
    val colors = listOf(
        Color(0xFF8AB4F8),
        Color(0xFFFFD166),
        Color(0xFFC69AF7),
        Color(0xFF4DD0E1),
        Color(0xFF7ED99B),
        MaterialTheme.colorScheme.primary,
        Color(0xFFFF8A80),
        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
    )
    val segments = listOf(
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
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(
                            R.string.context_meter_used,
                            compactTokenCount(usage.used),
                            compactTokenCount(usage.total),
                        ),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = stringResource(
                            R.string.context_meter_available,
                            usage.availablePercent,
                        ),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(18.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                ) {
                    segments.forEachIndexed { index, (_, value) ->
                        if (value > 0) {
                            Spacer(
                                Modifier
                                    .weight(value.toFloat())
                                    .fillMaxHeight()
                                    .background(colors[index]),
                            )
                        }
                    }
                    if (usage.available > 0) {
                        Spacer(Modifier.weight(usage.available.toFloat()).fillMaxHeight())
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    segments.forEachIndexed { index, (label, value) ->
                        if (value > 0) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    Modifier
                                        .size(8.dp)
                                        .background(colors[index], RoundedCornerShape(999.dp))
                                )
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = "$label ${compactTokenCount(value)}",
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            }
                        }
                    }
                }

                Row(modifier = Modifier.fillMaxWidth()) {
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = stringResource(R.string.context_meter_estimated),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

private fun compactTokenCount(tokens: Int): String = when {
    tokens >= 1_000_000 -> "%.1fM".format(tokens / 1_000_000f)
    tokens >= 1_000 -> "%.1fK".format(tokens / 1_000f)
    else -> tokens.toString()
}
