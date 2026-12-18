package me.rerere.rikkahub.ui.components.richtext

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import me.rerere.bettertext.markdown.MarkdownBlock
import me.rerere.bettertext.markdown.MarkdownDocument
import me.rerere.bettertext.markdown.MarkdownInline
import me.rerere.rikkahub.data.datastore.RpStyleRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RpStyleRulesTest {

    private val gray = "#808080"
    private val yellow = "#FFD700"

    private fun rules(vararg pairs: Pair<String, String>): List<RpStyleRules.Rule> =
        RpStyleRules.parseRules(pairs.map { (pattern, hex) -> RpStyleRule(pattern = pattern, colorHex = hex) })

    @Test
    fun `颜色解析支持 3 4 6 8 位和省略井号`() {
        assertEquals(0xFF808080.toInt(), RpStyleRules.parseColorHex("#808080"))
        assertEquals(0xFF808080.toInt(), RpStyleRules.parseColorHex("808080"))
        assertEquals(0xFF112233.toInt(), RpStyleRules.parseColorHex("#123"))
        assertEquals(0x80FFD700.toInt(), RpStyleRules.parseColorHex("#80FFD700"))
        assertNull(RpStyleRules.parseColorHex("#12"))
        assertNull(RpStyleRules.parseColorHex("#GGGGGG"))
        assertNull(RpStyleRules.parseColorHex(""))
    }

    @Test
    fun `非法颜色或空 pattern 的规则会被丢掉，禁用的不生效`() {
        val parsed = RpStyleRules.parseRules(
            listOf(
                RpStyleRule(pattern = "%", colorHex = "#FFD700"),
                RpStyleRule(pattern = " ", colorHex = "#FFD700"),
                RpStyleRule(pattern = "||", colorHex = "not-a-color"),
                RpStyleRule(pattern = "*", colorHex = gray, enabled = false),
            )
        )
        assertEquals(listOf("%"), parsed.map { it.pattern })
    }

    @Test
    fun `自定义包裹换成带颜色的 span`() {
        val wrapped = RpStyleRules.wrapCustomPatterns("他说 %重要的事情% 然后继续", rules("%" to yellow))
        assertTrue(wrapped.contains("<span style=\"color:#FFD700\">重要的事情</span>"))
        assertEquals(1, Regex("<span").findAll(wrapped).count())
    }

    @Test
    fun `代码块 行内代码 公式 HTML 标签里的包裹不处理`() {
        val text = buildString {
            appendLine("```")
            appendLine("%代码里的%")
            appendLine("```")
            appendLine("行内 `%代码%` 和公式 $%x%$ 以及 <b>%标签%</b>")
        }
        val wrapped = RpStyleRules.wrapCustomPatterns(text, rules("%" to yellow))
        assertEquals(text, wrapped)
    }

    @Test
    fun `流式时没闭合的包裹先保持原样`() {
        val open = "他说 %还没写完"
        // 流式中：不动，等闭合再染
        assertEquals(open, RpStyleRules.wrapCustomPatterns(open, rules("%" to yellow), streaming = true))
        // 闭合了才包 span
        val closed = "他说 %还没写完%"
        assertTrue(RpStyleRules.wrapCustomPatterns(closed, rules("%" to yellow), streaming = true).contains("span"))
    }

    @Test
    fun `跨行不配对，转义符跳过，链接地址不处理`() {
        val multi = "%第一行\n第二行%"
        assertEquals(multi, RpStyleRules.wrapCustomPatterns(multi, rules("%" to yellow)))
        assertEquals("\\%不是包裹\\%", RpStyleRules.wrapCustomPatterns("\\%不是包裹\\%", rules("%" to yellow)))
        val link = "[%标题%](https://x/%20%)"
        val wrapped = RpStyleRules.wrapCustomPatterns(link, rules("%" to yellow))
        assertTrue(wrapped.contains("(https://x/%20%)"))
        // 链接文字本身可以染
        assertTrue(wrapped.contains("<span style=\"color:#FFD700\">标题</span>"))
    }

    @Test
    fun `长 pattern 优先 且自定义包裹里的 html 特殊字符会转义`() {
        val wrapped = RpStyleRules.wrapCustomPatterns("%%a%% 和 %b%", rules("%" to yellow, "%%" to gray))
        assertTrue(wrapped.contains("<span style=\"color:#808080\">a</span>"))
        assertTrue(wrapped.contains("<span style=\"color:#FFD700\">b</span>"))
        val escaped = RpStyleRules.wrapCustomPatterns("%a < b & c%", rules("%" to yellow))
        assertTrue(escaped.contains("a &lt; b &amp; c"))
    }

    @Test
    fun `原生强调按 AST 补颜色：粗体 斜体 删除线 和组合`() {
        val doc = MarkdownDocument(
            source = "**b** *i* ~~s~~ ***bi***",
            blocks = listOf(
                MarkdownBlock.Paragraph(
                    content = listOf(
                        MarkdownInline.Styled(
                            SpanStyle(fontWeight = FontWeight.Bold),
                            listOf(MarkdownInline.Text("b")),
                        ),
                        MarkdownInline.Text(" "),
                        MarkdownInline.Styled(
                            SpanStyle(fontStyle = FontStyle.Italic),
                            listOf(MarkdownInline.Text("i")),
                        ),
                        MarkdownInline.Text(" "),
                        MarkdownInline.Styled(
                            SpanStyle(textDecoration = TextDecoration.LineThrough),
                            listOf(MarkdownInline.Text("s")),
                        ),
                        MarkdownInline.Text(" "),
                        MarkdownInline.Styled(
                            SpanStyle(fontWeight = FontWeight.Bold, fontStyle = FontStyle.Italic),
                            listOf(MarkdownInline.Text("bi")),
                        ),
                    ),
                ),
            ),
        )
        val rules = rules("**" to gray, "*" to yellow, "~~" to "#FF0000")
        val styled = RpStyleRules.applyNativeRules(doc, rules)
        val paragraph = styled.blocks.single() as MarkdownBlock.Paragraph
        val styledNodes = paragraph.content.filterIsInstance<MarkdownInline.Styled>()
        assertEquals(Color(0xFF808080), styledNodes[0].style.color)
        assertEquals(Color(0xFFFFD700), styledNodes[1].style.color)
        assertEquals(Color(0xFFFF0000), styledNodes[2].style.color)
        // ***粗斜体***：优先长 pattern ** 的灰色
        assertEquals(Color(0xFF808080), styledNodes[3].style.color)
    }

    @Test
    fun `已经带颜色的 span 不被原生规则覆盖`() {
        val doc = MarkdownDocument(
            source = "",
            blocks = listOf(
                MarkdownBlock.Paragraph(
                    content = listOf(
                        MarkdownInline.Styled(
                            SpanStyle(color = Color(0xFF00FF00), fontStyle = FontStyle.Italic),
                            listOf(MarkdownInline.Text("x")),
                        ),
                    ),
                ),
            ),
        )
        val styled = RpStyleRules.applyNativeRules(doc, rules("*" to yellow))
        val node = (styled.blocks.single() as MarkdownBlock.Paragraph).content.single() as MarkdownInline.Styled
        assertEquals(Color(0xFF00FF00), node.style.color)
    }

    @Test
    fun `代码块里的内容原样，不碰`() {
        val doc = MarkdownDocument(
            source = "",
            blocks = listOf(MarkdownBlock.CodeBlock(code = "*x*", language = "md")),
        )
        assertEquals(doc, RpStyleRules.applyNativeRules(doc, rules("*" to yellow)))
    }

    @Test
    fun `百分号不会被误当成包裹`() {
        val pct = "涨了 50%，跌了 20%"
        assertEquals(pct, RpStyleRules.wrapCustomPatterns(pct, rules("%" to yellow)))
        val spaced = "50 % 和 60 %"
        assertEquals(spaced, RpStyleRules.wrapCustomPatterns(spaced, rules("%" to yellow)))
        // 贴着中文的 %强调% 仍然生效
        val ok = "她%开心%地笑了"
        assertTrue(RpStyleRules.wrapCustomPatterns(ok, rules("%" to yellow)).contains(">开心<"))
    }

    @Test
    fun `半透明颜色输出 CSS 的 rrggbbaa`() {
        val wrapped = RpStyleRules.wrapCustomPatterns("%强调%", rules("%" to "#80FFD700"))
        assertTrue(wrapped.contains("<span style=\"color:#FFD70080\">"))
        assertEquals("#FFD700", RpStyleRules.cssColor(Color(0xFFFFD700)))
    }

    @Test
    fun `自定义包裹里的 markdown 仍会被解析`() {
        val wrapped = RpStyleRules.wrapCustomPatterns("%**粗体**%", rules("%" to yellow))
        val doc = me.rerere.bettertext.markdown.parseMarkdown(wrapped)
        val styled = mutableListOf<MarkdownInline.Styled>()
        fun collect(nodes: List<MarkdownInline>) {
            nodes.forEach { node ->
                if (node is MarkdownInline.Styled) {
                    styled += node
                    collect(node.children)
                } else if (node is MarkdownInline.Link) {
                    collect(node.children)
                }
            }
        }
        doc.blocks.forEach { block ->
            when (block) {
                is MarkdownBlock.Paragraph -> collect(block.content)
                is MarkdownBlock.Heading -> collect(block.content)
                else -> Unit
            }
        }
        assertTrue(styled.any { it.style.color == Color(0xFFFFD700) })
        assertTrue(styled.any { it.style.fontWeight == FontWeight.Bold })
    }

    @Test
    fun `保留 pattern 不算自定义包裹`() {
        assertTrue(RpStyleRules.isReserved("*"))
        assertTrue(RpStyleRules.isReserved("######"))
        assertFalse(RpStyleRules.isReserved("%"))
        val wrapped = RpStyleRules.wrapCustomPatterns("*斜体* 不会被包 span", rules("*" to yellow))
        assertEquals("*斜体* 不会被包 span", wrapped)
        assertNotNull(RpStyleRules.colorOf(rules("*" to yellow), "*"))
    }
}
