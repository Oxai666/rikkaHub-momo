package me.rerere.rikkahub.ui.components.ai

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import me.rerere.ai.provider.Model
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.ui.theme.AppShapes
import kotlin.math.roundToInt

/** 上下文占用，完全按官方 RikkaHub 的 lastRequestUsage 口径。 */
data class ContextUsage(
    val used: Int,
    val total: Int,
    val cached: Int,
    val input: Int,
    val output: Int,
    val steps: Int,
    val totalInput: Int,
    val totalCached: Int,
    val totalOutput: Int,
    val tps: Float?,
    val durationMillis: Long?,
) {
    val fractionUsed: Float get() = if (total <= 0) 0f else (used.toFloat() / total).coerceIn(0f, 1f)
    val usedPercent: Int get() = if (total <= 0) 0 else
        ((used * 100f / total).roundToInt()).coerceIn(0, 100)
}

fun buildContextUsage(
    conversation: Conversation,
    model: Model?,
): ContextUsage? {
    val total = model?.contextLength?.takeIf { it > 0 } ?: return null
    val message = conversation.currentMessages
        .lastOrNull { it.role == me.rerere.ai.core.MessageRole.ASSISTANT }
        ?: return null
    val usage = message.usage ?: return null
    val last = message.lastRequestUsage() ?: usage
    val used = last.promptTokens + last.completionTokens
    if (used <= 0) return null
    val cached = last.cachedTokens.coerceIn(0, last.promptTokens)
    val input = (last.promptTokens - cached).coerceAtLeast(0)
    val output = last.completionTokens.coerceAtLeast(0)
    val duration = message.generationTimeMs?.takeIf { it > 0 }
    val tps = duration?.let { usage.completionTokens.toFloat() / it * 1000f }
    return ContextUsage(
        used = used,
        total = total,
        cached = cached,
        input = input,
        output = output,
        steps = message.stepCount ?: 1,
        totalInput = usage.promptTokens,
        totalCached = usage.cachedTokens,
        totalOutput = usage.completionTokens,
        tps = tps,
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
                            R.string.context_meter_used_percent,
                            usage.usedPercent,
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
                    barSegments.forEachIndexed { index, (_, value) ->
                        if (value > 0) {
                            Spacer(
                                Modifier
                                    .weight(value.toFloat())
                                    .fillMaxHeight()
                                    .background(barColors[index]),
                            )
                        }
                    }
                    val free = (usage.total - usage.used).coerceAtLeast(0)
                    if (free > 0) {
                        Spacer(Modifier.weight(free.toFloat()).fillMaxHeight())
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    barSegments.forEachIndexed { index, (label, value) ->
                        if (value > 0) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    Modifier
                                        .size(8.dp)
                                        .background(barColors[index], RoundedCornerShape(999.dp))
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
            }
        }
    }
}

@Composable
private fun UsageRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth()) {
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

private fun Int.formatExact(): String = "%,d".format(this)
