package me.rerere.rikkahub.ui.components.richtext

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import me.rerere.bettertext.markdown.MarkdownBlock
import me.rerere.bettertext.markdown.MarkdownDocument
import me.rerere.bettertext.markdown.MarkdownInline
import me.rerere.rikkahub.data.datastore.RpStyleRule

/**
 * RP 优化：把 `*动作*` / `**粗体**` / `~~删除~~` 这类 Markdown 原生强调，
 * 以及 `%强调%`、`||剧透||` 这种自定义包裹的文字，按规则里的颜色染色。
 *
 * 分工（BetterText 0.1.6 的公开 API，不改依赖）：
 *  - 自定义包裹（不在原生标记里）：渲染前做文本扫描，换成
 *    `<span style="color:#xxxxxx">…</span>`；
 *    BetterText 会把 inline HTML 的 CSS 归一化成 SpanStyle。跳过围栏代码块、行内代码、公式、
 *    HTML 标签、转义符和链接 URL；流式里没闭合的包裹先原样保留，等闭合再染。
 *  - 原生强调 `*` / `**` / `~~`：解析器统一归一化成 [MarkdownInline.Styled]，改源码会跟列表符、
 *    嵌套、转义打架，所以解析之后再遍历 AST 补颜色（已经有显式颜色的 span 不覆盖）。
 *  - 标题 / 行内代码 / 块引用 / 引号内文字仍走 `MarkdownTheme`（原来的实现）。
 */
object RpStyleRules {

    /** 原生 Markdown 元素，不算自定义包裹 */
    val RESERVED_PATTERNS = setOf(
        "*", "**", "~~", "`",
        "#", "##", "###", "####", "#####", "######",
        ">", "\"", "「", "『",
    )

    data class Rule(
        val pattern: String,
        val color: Color,
        val colorHex: String,
    )

    fun isReserved(pattern: String): Boolean = pattern in RESERVED_PATTERNS

    /**
     * 解析颜色：支持 #RGB / #RGBA / #RRGGBB / #AARRGGBB（# 可省略）。不合法返回 null。
     * 自己解析而不是用 android.graphics.Color，纯 JVM 单测也能跑。
     */
    fun parseColorHex(hex: String): Int? {
        val text = hex.trim().removePrefix("#")
        if (text.isEmpty() || !text.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) return null
        val expanded = text.map { "$it$it" }.joinToString("")
        val full = when (text.length) {
            3 -> "FF$expanded"
            4 -> expanded
            6 -> "FF$text"
            8 -> text
            else -> return null
        }
        return full.toLong(16).toInt()
    }

    /** 过滤启用中、pattern 和颜色都合法的规则 */
    fun parseRules(rules: List<RpStyleRule>): List<Rule> = rules.mapNotNull { rule ->
        if (!rule.enabled) return@mapNotNull null
        val pattern = rule.pattern.trim()
        if (pattern.isEmpty()) return@mapNotNull null
        val argb = parseColorHex(rule.colorHex) ?: return@mapNotNull null
        Rule(pattern = pattern, color = Color(argb), colorHex = rule.colorHex)
    }

    fun colorOf(rules: List<Rule>, pattern: String): Color? =
        rules.firstOrNull { it.pattern == pattern }?.color

    private fun customRules(rules: List<Rule>): List<Rule> =
        rules.filter { !isReserved(it.pattern) }.sortedByDescending { it.pattern.length }

    private fun hexOf(color: Color): String = String.format("#%06X", color.toArgb() and 0xFFFFFF)

    /**
     * 把自定义包裹 `%文字%` 换成带颜色的 `<span>`。
     *
     * [streaming] 时最后一个没闭合的包裹保持原样，避免生成过程中半截文字闪颜色。
     */
    fun wrapCustomPatterns(text: String, rules: List<Rule>, streaming: Boolean = false): String {
        val customs = customRules(rules)
        if (customs.isEmpty() || text.isEmpty()) return text
        val lines = text.split('\n')
        val out = StringBuilder(text.length + 64)
        var fenceChar: Char? = null
        var fenceLen = 0
        lines.forEachIndexed { index, line ->
            if (fenceChar == null) {
                val open = fenceOpening(line)
                if (open != null) {
                    fenceChar = open.first
                    fenceLen = open.second
                    out.append(line)
                } else {
                    out.append(wrapLine(line, customs, streaming && index == lines.lastIndex))
                }
            } else {
                out.append(line)
                if (isFenceClosing(line, fenceChar!!, fenceLen)) {
                    fenceChar = null
                    fenceLen = 0
                }
            }
            if (index < lines.lastIndex) out.append('\n')
        }
        return out.toString()
    }

    /** 行首（允许缩进）的围栏代码块开头：``` 或 ~~~，至少 3 个 */
    private fun fenceOpening(line: String): Pair<Char, Int>? {
        var i = 0
        while (i < line.length && (line[i] == ' ' || line[i] == '\t')) i++
        val c = line.getOrNull(i) ?: return null
        if (c != '`' && c != '~') return null
        var k = i
        while (k < line.length && line[k] == c) k++
        val len = k - i
        return if (len >= 3) c to len else null
    }

    private fun isFenceClosing(line: String, fenceChar: Char, fenceLen: Int): Boolean {
        val trimmed = line.trim()
        if (trimmed.length < fenceLen) return false
        return trimmed.all { it == fenceChar }
    }

    private fun wrapLine(line: String, customs: List<Rule>, tailStreaming: Boolean): String {
        val out = StringBuilder(line.length + 32)
        var i = 0
        while (i < line.length) {
            val c = line[i]
            // 转义符：\* 之类原样跳过
            if (c == '\\' && i + 1 < line.length) {
                out.append(c).append(line[i + 1])
                i += 2
                continue
            }
            // 行内代码 `code`
            if (c == '`') {
                var k = i
                while (k < line.length && line[k] == '`') k++
                val run = k - i
                val close = line.indexOf("`".repeat(run), k)
                if (close >= 0) {
                    val end = close + run
                    out.append(line, i, end)
                    i = end
                    continue
                }
                if (tailStreaming) {
                    out.append(line, i, line.length)
                    return out.toString()
                }
                out.append(line, i, k)
                i = k
                continue
            }
            // 公式 $...$ / $$...$$
            if (c == '$') {
                var k = i
                while (k < line.length && line[k] == '$') k++
                val run = k - i
                if (run <= 2) {
                    val close = line.indexOf("$".repeat(run), k)
                    if (close >= 0) {
                        val end = close + run
                        out.append(line, i, end)
                        i = end
                        continue
                    }
                }
            }
            // HTML 标签：原样保留；成对标签连同内容整段跳过，别把标签里的 %x% 也染了
            if (c == '<') {
                val close = line.indexOf('>', i + 1)
                if (close > i + 1) {
                    val inner = line.substring(i + 1, close)
                    val first = inner.firstOrNull()
                    if (first == '/' || first == '!' || first == '?' || first?.isLetter() == true) {
                        val tagEnd = skipHtmlElement(line, i, close + 1)
                        out.append(line, i, tagEnd)
                        i = tagEnd
                        continue
                    }
                }
            }
            // 链接目标 ](url)：跳过 URL，省得把 %20 这类当成包裹
            if (c == ']' && line.getOrNull(i + 1) == '(') {
                val close = line.indexOf(')', i + 2)
                if (close > i) {
                    out.append(line, i, close + 1)
                    i = close + 1
                    continue
                }
            }
            // 自定义包裹
            val rule = customs.firstOrNull { line.startsWith(it.pattern, i) }
            if (rule != null) {
                val bodyStart = i + rule.pattern.length
                val close = line.indexOf(rule.pattern, bodyStart)
                if (close > bodyStart) {
                    val inner = line.substring(bodyStart, close)
                    out.append("<span style=\"color:").append(hexOf(rule.color)).append("\">")
                    out.append(escapeHtml(inner))
                    out.append("</span>")
                    i = close + rule.pattern.length
                    continue
                }
                if (tailStreaming) {
                    out.append(line, i, line.length)
                    return out.toString()
                }
                out.append(rule.pattern)
                i = bodyStart
                continue
            }
            out.append(c)
            i++
        }
        return out.toString()
    }

    /** 从 `<tag ...>` 开头跳到对应 `</tag>` 之后；自闭合/没有闭合标签就只跳过标签本身 */
    private fun skipHtmlElement(line: String, start: Int, tagEnd: Int): Int {
        val inner = line.substring(start + 1, tagEnd - 1)
        if (inner.endsWith("/")) return tagEnd
        val name = inner.takeWhile { it.isLetterOrDigit() || it == '-' }
        if (name.isEmpty()) return tagEnd
        val closeTag = "</$name>"
        val close = line.indexOf(closeTag, tagEnd).takeIf { it >= 0 } ?: return tagEnd
        return close + closeTag.length
    }

    private fun escapeHtml(text: String): String = buildString(text.length) {
        text.forEach { c ->
            when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                else -> append(c)
            }
        }
    }

    /**
     * 解析之后给原生强调补颜色：
     * `**粗体**` → `**` 的颜色，`*斜体*` → `*` 的颜色，`~~删除~~` → `~~` 的颜色；
     * 同时命中多个（`***粗斜体***`）时优先长 pattern（`**` → `*`）。
     * HTML 里已经带颜色的 span 不覆盖。
     */
    fun applyNativeRules(document: MarkdownDocument, rules: List<Rule>): MarkdownDocument {
        val bold = colorOf(rules, "**")
        val italic = colorOf(rules, "*")
        val strike = colorOf(rules, "~~")
        if (bold == null && italic == null && strike == null) return document
        return document.copy(
            blocks = document.blocks.map { transformBlock(it, bold, italic, strike) },
        )
    }

    private fun transformBlock(
        block: MarkdownBlock,
        bold: Color?,
        italic: Color?,
        strike: Color?,
    ): MarkdownBlock = when (block) {
        is MarkdownBlock.Paragraph ->
            block.copy(content = transformInlines(block.content, bold, italic, strike))
        is MarkdownBlock.Heading ->
            block.copy(content = transformInlines(block.content, bold, italic, strike))
        is MarkdownBlock.CodeBlock -> block
        is MarkdownBlock.Quote ->
            block.copy(children = block.children.map { transformBlock(it, bold, italic, strike) })
        is MarkdownBlock.ListBlock -> block.copy(
            items = block.items.map { item ->
                item.copy(children = item.children.map { transformBlock(it, bold, italic, strike) })
            },
        )
        is MarkdownBlock.Table -> block.copy(
            header = block.header.map { cell ->
                cell.copy(content = transformInlines(cell.content, bold, italic, strike))
            },
            rows = block.rows.map { row ->
                row.map { cell -> cell.copy(content = transformInlines(cell.content, bold, italic, strike)) }
            },
        )
        is MarkdownBlock.Details -> block.copy(
            summary = transformInlines(block.summary, bold, italic, strike),
            children = block.children.map { transformBlock(it, bold, italic, strike) },
        )
        is MarkdownBlock.Container ->
            block.copy(children = block.children.map { transformBlock(it, bold, italic, strike) })
        MarkdownBlock.Divider -> block
    }

    private fun transformInlines(
        nodes: List<MarkdownInline>,
        bold: Color?,
        italic: Color?,
        strike: Color?,
    ): List<MarkdownInline> = if (nodes.isEmpty()) {
        nodes
    } else {
        nodes.map { node ->
            when (node) {
                is MarkdownInline.Text,
                is MarkdownInline.Code,
                is MarkdownInline.Image,
                is MarkdownInline.Math -> node
                is MarkdownInline.Link ->
                    node.copy(children = transformInlines(node.children, bold, italic, strike))
                is MarkdownInline.Styled -> {
                    val style = node.style
                    val isBold = (style.fontWeight?.weight ?: 0) >= FontWeight.Bold.weight
                    val isItalic = style.fontStyle == FontStyle.Italic
                    val isStrike = style.textDecoration?.contains(TextDecoration.LineThrough) == true
                    val color = if (style.color == Color.Unspecified) {
                        buildList {
                            if (isStrike) add(strike)
                            if (isBold) add(bold)
                            if (isItalic) add(italic)
                        }.firstOrNull { it != null }
                    } else {
                        null
                    }
                    node.copy(
                        style = if (color != null) style.copy(color = color) else style,
                        children = transformInlines(node.children, bold, italic, strike),
                    )
                }
            }
        }
    }
}
