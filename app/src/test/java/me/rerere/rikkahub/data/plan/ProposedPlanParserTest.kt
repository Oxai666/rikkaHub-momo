package me.rerere.rikkahub.data.plan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProposedPlanParserTest {

    private fun wrap(body: String) = buildString {
        appendLine("前言")
        appendLine(ProposedPlanParser.OPEN_TAG)
        appendLine(body)
        appendLine(ProposedPlanParser.CLOSE_TAG)
        append("后面")
    }

    @Test
    fun `解析出标题、小节和编号步骤`() {
        val parsed = ProposedPlanParser.parse(
            wrap(
                """
                # 改造方案

                ## 目标
                把列表拆成步骤。

                ## 步骤
                1. 改解析器
                2. 改卡片 UI
                   - 折角便签
                3. 跑测试

                ## 验证
                `./gradlew test`
                """.trimIndent()
            )
        )!!
        assertEquals("改造方案", parsed.title)
        val blocks = parsed.blocks
        assertTrue(blocks[0] is ProposedPlanParser.Block.Heading)
        assertEquals("目标", (blocks[0] as ProposedPlanParser.Block.Heading).text)
        assertTrue(blocks[1] is ProposedPlanParser.Block.Markdown)
        assertEquals("步骤", (blocks[2] as ProposedPlanParser.Block.Heading).text)
        val steps = blocks[3] as ProposedPlanParser.Block.Steps
        assertEquals(3, steps.items.size)
        assertEquals(1, steps.items[0].number)
        assertEquals("改解析器", steps.items[0].text)
        // 缩进的续行并进当前步
        assertEquals("改卡片 UI\n- 折角便签", steps.items[1].text)
        assertEquals(3, steps.items[2].number)
        assertEquals("验证", (blocks[4] as ProposedPlanParser.Block.Heading).text)
        assertTrue((blocks[5] as ProposedPlanParser.Block.Markdown).text.contains("gradlew test"))
    }

    @Test
    fun `代码块里的数字列表不算步骤`() {
        val parsed = ProposedPlanParser.parse(
            wrap(
                """
                ## 示例
                ```
                1. 不是步骤
                2. 也不是
                ```
                """.trimIndent()
            )
        )!!
        assertTrue(parsed.blocks.none { it is ProposedPlanParser.Block.Steps })
        assertTrue((parsed.blocks[1] as ProposedPlanParser.Block.Markdown).text.contains("不是步骤"))
    }

    @Test
    fun `没有标题时一级标题留在正文里`() {
        val parsed = ProposedPlanParser.parse(
            wrap(
                """
                ## 小节
                1. 一步
                """.trimIndent()
            )
        )!!
        assertNull(parsed.title)
        assertEquals("小节", (parsed.blocks[0] as ProposedPlanParser.Block.Heading).text)
        assertEquals(1, (parsed.blocks[1] as ProposedPlanParser.Block.Steps).items.size)
    }

    @Test
    fun `非完整方案返回 null`() {
        assertNull(ProposedPlanParser.parse("没有标签"))
        assertNull(ProposedPlanParser.parse("${ProposedPlanParser.OPEN_TAG}\n只有开标签"))
    }
}
