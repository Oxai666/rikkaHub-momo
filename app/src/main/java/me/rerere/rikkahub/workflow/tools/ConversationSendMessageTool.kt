package me.rerere.rikkahub.workflow.tools

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.tools.ToolErrors
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.service.ChatService
import org.koin.java.KoinJavaComponent
import kotlin.uuid.Uuid

/**
 * Workflow-only bridge: append a user message to an existing conversation and let that
 * conversation's normal ChatService generation produce the AI reply.
 *
 * This is deliberately approval-gated: a scheduled message can spend tokens and can make
 * the target assistant use its own tools. Headless runs therefore need YOLO or a persistent
 * "Always Allow" grant for `conversation_send_message`.
 */
fun conversationSendMessageTool(): Tool = Tool(
    name = "conversation_send_message",
    description = """
        Send a text message into an existing conversation and start its normal AI reply.
        Use this from a time-triggered workflow when the user wants the assistant to react
        at a scheduled time. Args: conversation_id (UUID) or conversation_title (exact
        recent title fallback), and message. This is not a new conversation and does not
        change the target assistant/model.
    """.trimIndent().replace("\n", " "),
    parameters = {
        InputSchema.Obj(
            properties = buildJsonObject {
                put("conversation_id", buildJsonObject {
                    put("type", "string")
                    put("description", "Existing conversation UUID.")
                })
                put("conversation_title", buildJsonObject {
                    put("type", "string")
                    put("description", "Optional exact title if conversation_id is omitted.")
                })
                put("message", buildJsonObject {
                    put("type", "string")
                    put("description", "Message to append as a user message.")
                })
            },
            required = listOf("message"),
        )
    },
    needsApproval = { true },
    execute = { json ->
        val obj = json.jsonObject
        val message = obj["message"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (message.isBlank()) {
            return@Tool error("missing_message", "message is required")
        }
        val rawId = obj["conversation_id"]?.jsonPrimitive?.contentOrNull?.trim()
        val rawTitle = obj["conversation_title"]?.jsonPrimitive?.contentOrNull?.trim()
        val chatService = KoinJavaComponent.getKoin().get<ChatService>()
        val conversations = KoinJavaComponent.getKoin().get<ConversationRepository>()

        val id = if (!rawId.isNullOrBlank()) {
            runCatching { Uuid.parse(rawId) }.getOrNull()
        } else if (!rawTitle.isNullOrBlank()) {
            conversations.getRecentConversations(50)
                .firstOrNull { it.title.equals(rawTitle, ignoreCase = true) }
                ?.id
        } else {
            null
        }
        if (id == null) {
            return@Tool error("conversation_not_found", "conversation_id or a matching conversation_title is required")
        }
        if (chatService.getConversation(id) == null) {
            return@Tool error("conversation_not_found", "no conversation with id=$id")
        }
        chatService.sendMessage(id, listOf(UIMessagePart.Text(message)), answer = true)
        listOf(
            UIMessagePart.Text(
                buildJsonObject {
                    put("ok", true)
                    put("conversation_id", JsonPrimitive(id.toString()))
                    put("message_sent", true)
                }.toString(),
            ),
        )
    },
)

private fun error(code: String, message: String): List<UIMessagePart> =
    listOf(
        UIMessagePart.Text(
            ToolErrors.envelopeFor(error = code, message = message).toString(),
        ),
    )
