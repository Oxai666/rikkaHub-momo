package me.rerere.rikkahub.utils

import kotlin.math.roundToInt

/**
 * 粗略的 token 估算（上下文卡片这种「估算」展示用，不用于计费）。
 *
 * 中英混排不能一律按 4 个字符 1 个 token：汉字/假名/谚文/全角标点一个字大约 0.75 token，
 * 英文数字和半角标点约 4 个字 1 token。全按 /4 算中文会低估 3 倍多，卡片上就会冒出一大块
 * 「其他工具 / 未归类」——其实全是没算够的对话文字。
 */
fun estimateTokens(text: String): Int {
    if (text.isBlank()) return 0
    var tokens = 0.0
    var i = 0
    while (i < text.length) {
        val codePoint = text.codePointAt(i)
        i += Character.charCount(codePoint)
        tokens += if (isWideChar(codePoint)) CJK_TOKENS_PER_CHAR else ASCII_TOKENS_PER_CHAR
    }
    return tokens.roundToInt().coerceAtLeast(1)
}

private const val CJK_TOKENS_PER_CHAR = 0.75
private const val ASCII_TOKENS_PER_CHAR = 0.25

/** 汉字、假名、谚文、全角标点（宽字符） */
private fun isWideChar(codePoint: Int): Boolean =
    codePoint in 0x2E80..0x9FFF || // CJK 部首 / 假名 / 注音 / 汉字
        codePoint in 0xAC00..0xD7AF || // 谚文
        codePoint in 0xF900..0xFAFF || // CJK 兼容汉字
        codePoint in 0xFE30..0xFE4F || // CJK 兼容标点
        codePoint in 0xFF00..0xFFEF || // 全角字符
        codePoint in 0x20000..0x2FA1F // 扩展汉字
