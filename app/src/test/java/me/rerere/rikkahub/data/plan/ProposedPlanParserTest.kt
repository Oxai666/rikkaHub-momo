package me.rerere.rikkahub.data.plan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun `流式生成中半截方案也能解析并标记 streaming`() {
        val partial = listOf(
            "前言\n",
            ProposedPlanParser.OPEN_TAG,
            "\n# 标题\n## 目标\n1. 改解析器\n2. 改卡",
        ).joinToString("")
        val parsed = ProposedPlanParser.parse(partial, streaming = true)!!
        assertEquals("标题", parsed.title)
        assertTrue(parsed.streaming)
        assertEquals("目标", (parsed.blocks[0] as ProposedPlanParser.Block.Heading).text)
        val steps = parsed.blocks[1] as ProposedPlanParser.Block.Steps
        assertEquals(2, steps.items.size)
        assertEquals("改卡", steps.items[1].text)
    }

    @Test
    fun `开标签写了一半也有方案块`() {
        assertTrue(ProposedPlanParser.hasPlanBlock("前面\n<proposed_pl"))
        assertTrue(ProposedPlanParser.hasPlanBlock("前言\n<proposed_plan>"))
        assertFalse(ProposedPlanParser.hasPlanBlock("普通回复里提到 proposed_plan 这个词"))
        val spans = ProposedPlanParser.splitText("前面的话\n<proposed_pl")
        assertEquals("前面的话", spans.before)
        // 半截标签给空壳卡片
        val shell = ProposedPlanParser.parse("前面的话\n<proposed_pl", streaming = true)!!
        assertTrue(shell.streaming)
        assertTrue(shell.blocks.isEmpty())
    }

    @Test
    fun `流式时结尾半截闭标签不进正文`() {
        val partial = "前言\n${ProposedPlanParser.OPEN_TAG}\n## 小节\n1. 一步\n</proposed"
        val parsed = ProposedPlanParser.parse(partial, streaming = true)!!
        assertTrue(parsed.streaming)
        assertEquals(1, (parsed.blocks[1] as ProposedPlanParser.Block.Steps).items.size)
        val complete = "${partial}_plan>"
        val done = ProposedPlanParser.parse(complete, streaming = true)!!
        assertFalse(done.streaming)
        // 闭标签之后的正文要能拆出来
        val spans = ProposedPlanParser.splitText("${complete}\n后面的话")
        assertEquals("后面的话", spans.after)
    }

    @Test
    fun `非完整方案返回 null`() {
        assertNull(ProposedPlanParser.parse("没有标签"))
        assertNull(ProposedPlanParser.parse("${ProposedPlanParser.OPEN_TAG}\n只有开标签"))
    }
}
