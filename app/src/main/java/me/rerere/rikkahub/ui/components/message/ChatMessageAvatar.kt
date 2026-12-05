package me.rerere.rikkahub.ui.components.message

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.datetime.toJavaLocalDateTime
import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.Model
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.isEmptyUIMessage
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Avatar
import me.rerere.rikkahub.ui.components.ui.AutoAIIcon
import me.rerere.rikkahub.ui.components.ui.UIAvatar
import me.rerere.rikkahub.ui.context.LocalSettings

/** 消息头的时间，HH:mm。 */
private fun UIMessage.timeLabel(): String =
    createdAt.toJavaLocalDateTime().toLocalTime().toString().take(5)

@Composable
fun ChatMessageUserAvatar(
    message: UIMessage,
    previousRole: MessageRole? = null,
    avatar: Avatar,
    nickname: String,
    modifier: Modifier = Modifier,
) {
    val settings = LocalSettings.current
    if (message.role != MessageRole.USER) return
    // 和 FLIT 一样，只在连续同一角色的第一条消息上出头像
    if (previousRole == MessageRole.USER) return
    if (message.parts.isEmptyUIMessage()) return
    if (!settings.displaySetting.showUserAvatar) return

    Row(
        modifier = modifier.padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = message.timeLabel(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                maxLines = 1,
            )
            Text(
                text = nickname.ifEmpty { stringResource(R.string.user_default_name) },
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f),
                maxLines = 1,
            )
        }
        UIAvatar(
            name = nickname,
            modifier = Modifier.size(36.dp),
            value = avatar,
            loading = false,
        )
    }
}

@Composable
fun ChatMessageAssistantAvatar(
    message: UIMessage,
    previousRole: MessageRole? = null,
    loading: Boolean,
    model: Model?,
    assistant: Assistant?,
    modifier: Modifier = Modifier,
) {
    val settings = LocalSettings.current
    val showIcon = settings.displaySetting.showModelIcon
    val useAssistantAvatar = assistant?.useAssistantAvatar == true
    if (message.role != MessageRole.ASSISTANT) return
    if (previousRole == MessageRole.ASSISTANT) return
    if (model == null && !useAssistantAvatar) return

    Row(
        modifier = modifier.padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (useAssistantAvatar) {
            if (showIcon && assistant != null) {
                UIAvatar(
                    name = assistant.name,
                    modifier = Modifier.size(36.dp),
                    value = assistant.avatar,
                    loading = loading,
                )
            }
        } else if (model != null) {
            if (showIcon) {
                AutoAIIcon(
                    name = model.modelId,
                    modifier = Modifier.size(36.dp),
                    loading = loading,
                )
            }
        }

        if (settings.displaySetting.showModelName) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = message.timeLabel(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f),
                    maxLines = 1,
                )
                Text(
                    text = if (useAssistantAvatar) {
                        assistant?.name?.ifEmpty {
                            stringResource(R.string.assistant_page_default_assistant)
                        }.orEmpty()
                    } else {
                        model?.displayName.orEmpty()
                    },
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
