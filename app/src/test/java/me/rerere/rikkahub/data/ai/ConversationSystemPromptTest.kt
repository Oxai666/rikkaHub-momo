package me.rerere.rikkahub.data.ai

import me.rerere.rikkahub.data.ai.tools.HeadlessConversations
import me.rerere.rikkahub.data.model.Assistant
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

class ConversationSystemPromptTest {

    private val assistant = Assistant(id = Uuid.random(), name = "test")

    @Test
    fun `没开独立系统提示时普通会话的 customSystemPrompt 不生效`() {
        val conversation = Uuid.random()
        assertFalse(
            shouldUseConversationSystemPrompt(conversation, assistant, "会话自己的提示词")
        )
    }

    @Test
    fun `子代理会话跑的时候预设提示词必须生效`() {
        val conversation = Uuid.random()
        HeadlessConversations.mark(conversation)
        try {
            // explore / plan / coder 的 system prompt 就在 conversation.customSystemPrompt 里
            assertTrue(
                shouldUseConversationSystemPrompt(conversation, assistant, "只读探索。")
            )
            // 空提示词仍然不生效
            assertFalse(shouldUseConversationSystemPrompt(conversation, assistant, "  "))
        } finally {
            HeadlessConversations.unmark(conversation)
        }
    }

    @Test
    fun `助手开了独立系统提示就照常生效`() {
        val conversation = Uuid.random()
        val allowing = assistant.copy(allowConversationSystemPrompt = true)
        assertTrue(shouldUseConversationSystemPrompt(conversation, allowing, "会话提示词"))
        assertFalse(shouldUseConversationSystemPrompt(conversation, allowing, null))
    }
}
