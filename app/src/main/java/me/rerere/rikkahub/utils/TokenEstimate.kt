package me.rerere.rikkahub.utils

/**
 * 粗略的 token 估算：每 4 个字符算 1 个 token。
 *
 * 只给上下文卡片这类「估算」展示用（卡片底部写着估算），不用于计费。
 * 上下文卡片和其它地方共用这一份，别各写各的。
 */
fun estimateTokens(text: String): Int {
    if (text.isBlank()) return 0
    return (text.length / 4).coerceAtLeast(1)
}
