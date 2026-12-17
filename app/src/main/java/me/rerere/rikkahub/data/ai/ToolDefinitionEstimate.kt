package me.rerere.rikkahub.data.ai

/**
 * 上下文卡片用：一次请求实际会带上的工具定义与工具提示词估算。
 *
 * 由 [me.rerere.rikkahub.service.ChatService.estimateContextTools] 用和真发请求同一个
 * 装配入口（ChatRequestFactory.createContext）算出来，所以工具白名单、Plan 模式裁剪、
 * 子代理黑名单、MCP 工具都算在内——新增工具不用再改上下文卡片的估算表。
 */
data class ToolDefinitionEstimate(
    /** 这次请求的工具个数（不含 MCP 工具，MCP 单列） */
    val count: Int = 0,
    /** 工具名 + 描述 + 参数 schema 的估算 token（不含 MCP 工具） */
    val definitionTokens: Int = 0,
    /** 非技能工具 systemPrompt 拼进系统提示词的估算 token */
    val promptTokens: Int = 0,
    /** 助手 / 会话级系统提示词 + 记忆提示 + Plan 模式规程（不含工具提示词） */
    val baseSystemPromptTokens: Int = 0,
    /** 技能列表：`use_skill` 那段 `<available_skills>` 的 systemPrompt（单列，不重复算进系统提示词） */
    val skillsTokens: Int = 0,
    /** MCP 工具个数 */
    val mcpCount: Int = 0,
    /** MCP 工具定义（mcp__<server>__<tool>）的估算 token */
    val mcpTokens: Int = 0,
    /** 世界书 + 模式注入：按 PromptInjectionTransformer 的实际启用/触发结果算 */
    val rulesTokens: Int = 0,
)
