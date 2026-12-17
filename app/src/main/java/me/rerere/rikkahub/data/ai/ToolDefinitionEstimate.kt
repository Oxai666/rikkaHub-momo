package me.rerere.rikkahub.data.ai

/**
 * 上下文卡片用：一次请求实际会带上的工具定义与工具提示词估算。
 *
 * 由 [me.rerere.rikkahub.service.ChatService.estimateContextTools] 用和真发请求同一个
 * 装配入口（ChatRequestFactory.createContext）算出来，所以工具白名单、Plan 模式裁剪、
 * 子代理黑名单、MCP 工具都算在内——新增工具不用再改上下文卡片的估算表。
 */
data class ToolDefinitionEstimate(
    /** 这次请求的工具个数 */
    val count: Int = 0,
    /** 工具名 + 描述 + 参数 schema 的估算 token */
    val definitionTokens: Int = 0,
    /** 各工具 systemPrompt 拼进系统提示词的估算 token */
    val promptTokens: Int = 0,
)
