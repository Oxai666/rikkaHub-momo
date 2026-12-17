package me.rerere.rikkahub.data.plan

/**
 * 从模型回复里抠出 `<proposed_plan>` 块。
 *
 * 标签规则跟提示词里写死的完全一致，改一边必须改另一边：
 *  - 开标签、闭标签各自独占一行
 *  - 标签原样保留，不翻译不改名
 *  - 每轮最多一个块，出现第二个就整个判废
 *
 * 判废的取舍：宁可返回 null 让 UI 什么都不显示，也不要把半截计划
 * 当成完整计划渲染出来——用户看到一份缺 Test Plan 的方案会更糟。
 */
object ProposedPlanParser {

    const val OPEN_TAG = "<proposed_plan>"
    const val CLOSE_TAG = "</proposed_plan>"

    data class Parsed(
        val title: String?,
        val markdown: String,
        /** 交给卡片排版用的块：小节标题 / 编号步骤 / 其余 Markdown 段落 */
        val blocks: List<Block> = emptyList(),
    )

    /** 编号步骤里的一步 */
    data class StepItem(
        val number: Int,
        val text: String,
    )

    /**
     * 方案正文的排版块。解析是纯本地、只看 markdown 文本，不改标签协议；
     * 解析不出来（格式怪）时 [Parsed.blocks] 里就是一段 [Markdown]，渲染效果和以前一样。
     */
    sealed interface Block {
        /** `## 小节` / `### 小节` 这类小节标题（一级标题已提到 [Parsed.title]） */
        data class Heading(val text: String) : Block

        /** 连续的 `1. xxx` 有序列表 → 编号步骤 */
        data class Steps(val items: List<StepItem>) : Block

        /** 其余正文（段落、无序列表、代码块…），整段交给 Markdown 渲染 */
        data class Markdown(val text: String) : Block
    }

    /**
     * 返回 null 表示这轮没有、或者有但格式不完整。
     */
    fun parse(text: String): Parsed? {
        val openCount = text.winCount(OPEN_TAG)
        val closeCount = text.winCount(CLOSE_TAG)
        // 每轮最多一个：出现两对就判废
        if (openCount != 1 || closeCount != 1) return null

        val openIdx = text.indexOf(OPEN_TAG)
        val closeIdx = text.indexOf(CLOSE_TAG)
        if (closeIdx <= openIdx) return null

        // 标签必须独占行：开标签前只能是行首或换行，后面必须紧跟换行
        if (!isOwnLine(text, openIdx, OPEN_TAG.length)) return null
        if (!isOwnLine(text, closeIdx, CLOSE_TAG.length)) return null

        val body = text.substring(openIdx + OPEN_TAG.length, closeIdx).trim('\n', '\r', ' ')
        if (body.isBlank()) return null

        val title = body.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.startsWith("# ") }
            ?.removePrefix("# ")
            ?.trim()
            ?.ifBlank { null }

        return Parsed(title = title, markdown = body, blocks = parseBlocks(body, title))
    }

    /** 把方案正文切成排版块。代码块里面原样保留，不把 `1. xxx` 当成步骤。 */
    private fun parseBlocks(body: String, title: String?): List<Block> {
        val blocks = mutableListOf<Block>()
        val markdown = StringBuilder()
        val steps = mutableListOf<StepItem>()
        var inFence = false
        var titleSkipped = title == null

        fun flushMarkdown() {
            val text = markdown.toString().trim()
            if (text.isNotEmpty()) blocks += Block.Markdown(text)
            markdown.clear()
        }

        fun flushSteps() {
            if (steps.isNotEmpty()) blocks += Block.Steps(steps.toList())
            steps.clear()
        }

        fun flushAll() {
            flushMarkdown()
            flushSteps()
        }

        body.lines().forEach { rawLine ->
            val line = rawLine.trimEnd()
            val trimmed = line.trimStart()
            if (trimmed.startsWith("```")) {
                flushSteps()
                markdown.appendLine(line)
                inFence = !inFence
                return@forEach
            }
            if (inFence) {
                markdown.appendLine(line)
                return@forEach
            }
            if (steps.isNotEmpty() && trimmed.isNotEmpty() && rawLine.first() == ' ') {
                // 缩进的续行并进当前这一步（步骤下面挂的说明）
                val last = steps.last()
                steps[steps.lastIndex] = last.copy(text = last.text + "\n" + trimmed)
                return@forEach
            }
            HEADING_REGEX.matchEntire(trimmed)?.let { heading ->
                val level = heading.groupValues[1].length
                val text = heading.groupValues[2].trim()
                if (level == 1 && !titleSkipped) {
                    // 一级标题已经当卡片标题了，正文里不再重复一遍
                    titleSkipped = true
                    return@forEach
                }
                flushAll()
                blocks += Block.Heading(text)
                return@forEach
            }
            STEP_REGEX.matchEntire(line)?.let { step ->
                flushMarkdown()
                val number = step.groupValues[1].toIntOrNull()
                val text = step.groupValues[2].trim()
                if (number != null && text.isNotEmpty()) {
                    steps += StepItem(number, text)
                } else {
                    markdown.appendLine(line)
                }
                return@forEach
            }
            flushSteps()
            markdown.appendLine(line)
        }
        flushAll()
        return blocks
    }

    private val HEADING_REGEX = Regex("^(#{1,6})\\s+(.+)$")
    private val STEP_REGEX = Regex("^\\s*(\\d{1,3})[.)]\\s+(.+)$")

    /** 这个位置上的标签是不是独占一行。 */
    private fun isOwnLine(text: String, index: Int, tagLength: Int): Boolean {
        // 前面：行首，或者前一个字符是换行（允许行尾有空白）
        var i = index - 1
        while (i >= 0 && (text[i] == ' ' || text[i] == '\t' || text[i] == '\r')) i--
        if (i >= 0 && text[i] != '\n') return false

        // 后面：行尾，或者后一个字符是换行（允许行首有空白）
        var j = index + tagLength
        while (j < text.length && (text[j] == ' ' || text[j] == '\t' || text[j] == '\r')) j++
        return j >= text.length || text[j] == '\n'
    }

    private fun String.winCount(needle: String): Int {
        var count = 0
        var from = 0
        while (true) {
            val at = indexOf(needle, from)
            if (at < 0) break
            count++
            from = at + needle.length
        }
        return count
    }
}
