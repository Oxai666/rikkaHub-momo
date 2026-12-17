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
        /** 闭标签还没到：流式生成中的半截方案 */
        val streaming: Boolean = false,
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

    /** 方案块在正文里的前后位置（流式生成中时闭标签还没有 → [after] 为空） */
    data class Spans(
        val before: String,
        val after: String,
    )

    /**
     * 正文里是不是已经出现方案块（完整开标签，或者结尾正写到一半的 "<prop…"）。
     * 流式生成时必须靠它提前把卡片渲染出来，不能等闭标签。
     */
    fun hasPlanBlock(text: String): Boolean =
        text.contains(OPEN_TAG) || trailingPartialStart(text, OPEN_TAG) >= 0

    /** 拆出方案块前面和后面的正文，两段都交给普通 Markdown 渲染 */
    fun splitText(text: String): Spans {
        val openIdx = text.indexOf(OPEN_TAG)
        if (openIdx >= 0) {
            val closeIdx = text.indexOf(CLOSE_TAG, openIdx + OPEN_TAG.length)
            val before = text.take(openIdx).trim()
            val after = if (closeIdx >= 0) {
                text.substring(closeIdx + CLOSE_TAG.length).trim()
            } else {
                ""
            }
            return Spans(before, after)
        }
        val partial = trailingPartialStart(text, OPEN_TAG)
        return if (partial >= 0) Spans(text.take(partial).trim(), "") else Spans(text.trim(), "")
    }

    /**
     * 返回 null 表示这轮没有、或者有但格式不完整。
     *
     * [streaming] = true：流式生成中，闭标签还没到也先把已吐出来的部分解析出来，
     * 卡片边生成边长；只有开标签写了一半（"<prop" 之类）时给一张空壳卡片。
     */
    fun parse(text: String, streaming: Boolean = false): Parsed? =
        if (streaming) parseStreaming(text) else parseComplete(text)

    private fun parseStreaming(text: String): Parsed? {
        val fullOpen = text.indexOf(OPEN_TAG)
        if (fullOpen < 0) {
            // 开标签还没写完，先出个空壳卡片，别让半截标签在正文里闪
            return if (trailingPartialStart(text, OPEN_TAG) >= 0) {
                Parsed(title = null, markdown = "", blocks = emptyList(), streaming = true)
            } else {
                null
            }
        }
        if (!isOwnLine(text, fullOpen, OPEN_TAG.length)) return null
        val bodyStart = fullOpen + OPEN_TAG.length
        val closeIdx = text.indexOf(CLOSE_TAG, bodyStart)
        val closed = closeIdx >= 0 && isOwnLine(text, closeIdx, CLOSE_TAG.length)
        var body = if (closed) text.substring(bodyStart, closeIdx) else text.substring(bodyStart)
        if (!closed) {
            // 结尾正在输入的闭标签前缀也不该进正文
            val partial = trailingPartialStart(body, CLOSE_TAG)
            if (partial >= 0) body = body.substring(0, partial)
        }
        body = body.trim('\n', '\r', ' ')
        if (body.isEmpty() && closed) return null
        val title = extractTitle(body)
        return Parsed(title = title, markdown = body, blocks = parseBlocks(body, title), streaming = !closed)
    }

    private fun parseComplete(text: String): Parsed? {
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

        val title = extractTitle(body)
        return Parsed(title = title, markdown = body, blocks = parseBlocks(body, title))
    }

    private fun extractTitle(body: String): String? = body.lineSequence()
        .map { it.trim() }
        .firstOrNull { it.startsWith("# ") }
        ?.removePrefix("# ")
        ?.trim()
        ?.ifBlank { null }

    /** 结尾正在输入的标签前缀（"<prop" 之类）的起始下标；前面必须是行首，没有就 -1 */
    private fun trailingPartialStart(text: String, tag: String): Int {
        for (len in minOf(tag.length - 1, text.length) downTo 1) {
            if (text.endsWith(tag.substring(0, len))) {
                val start = text.length - len
                var i = start - 1
                while (i >= 0 && (text[i] == ' ' || text[i] == '\t' || text[i] == '\r')) i--
                if (i < 0 || text[i] == '\n') return start
            }
        }
        return -1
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
