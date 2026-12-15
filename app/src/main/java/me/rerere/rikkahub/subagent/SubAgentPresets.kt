package me.rerere.rikkahub.subagent

import java.util.Locale
import kotlin.uuid.Uuid

/**
 * 三个内置子代理预设：explore / plan / coder。
 *
 * 不走 Settings 存盘：每次从代码里取，所以不会丢也不会被改坏。
 * 名字是派发时 `agent` 的取值；三个都不能被删改（[ERROR_IMMUTABLE]）。
 *
 * 工具白名单按本仓库**真实注册名**写（精确匹配）：写错的名字在装配时会被静默丢弃，
 * 所以这份名单和 LocalTools / ChatToolFactory 里注册的名字一一核对过。
 */
object SubAgentPresets {

    const val EXPLORE = "explore"
    const val PLAN = "plan"
    const val CODER = "coder"

    /** 不填 `agent` 时默认走哪个 */
    const val DEFAULT = EXPLORE

    const val ERROR_IMMUTABLE = "BUILTIN_SUBAGENT_IMMUTABLE"

    /** 沙箱（工作区）内的只读工具：列目录 + 读文件 */
    private val SANDBOX_READ_TOOLS: List<String> = listOf(
        "workspace_list_files",
        "workspace_read_file",
    )

    /** 沙箱（工作区）内的写与执行：改文件 + 跑命令 */
    private val SANDBOX_WRITE_TOOLS: List<String> = listOf(
        "workspace_write_file",
        "workspace_edit_file",
        "workspace_shell",
        "workspace_shell_output",
        "workspace_shell_kill",
    )

    /**
     * 只读探索：沙箱只读 + 设备侧只读 + 网页抓取 + 其它只读查询。
     *
     * 不放网络搜索（search_web / scrape_web）：那要用户配搜索服务商，而且已进硬黑名单。
     */
    private val READ_ONLY_TOOLS: List<String> = SANDBOX_READ_TOOLS + listOf(
        // 设备侧只读（父助手开了「文件」工具才有；没开还有上面两个 workspace_*）
        "read_file",
        "list_files",
        "find_files",
        "file_info",
        // 网页抓取：只要全局 enableWebFetchTools 开着就能拿到（不看父助手的开关）
        "web_fetch",
        "web_extract",
        "use_skill",
        "skill_list",
        "memory_tool",
        "history_search",
        "conversation_search",
        "conversation_read",
        "recent_chats",
        "calendar_query",
        "get_time_info",
        "get_screen_time",
        "chart_display",
        "subagent_list",
        "subagent_get",
    )

    /**
     * 工程执行：只给**沙箱内**的权限（工作区读写 + 工作区命令）。
     *
     * 宿主的东西一律不给：没有 termux / root_shell / shizuku_exec，也没有设备文件写入工具。
     * 要跨出沙箱就找父助手派别的活，子代理这条线不开口子。
     */
    private val CODER_TOOLS: List<String> = SANDBOX_READ_TOOLS + SANDBOX_WRITE_TOOLS

    private val exploreId = Uuid.parse("00000000-0000-0000-0000-0000000000e1")
    private val planId = Uuid.parse("00000000-0000-0000-0000-0000000000e2")
    private val coderId = Uuid.parse("00000000-0000-0000-0000-0000000000e3")

    private fun chinese(): Boolean = Locale.getDefault().language == "zh"

    private fun explorePrompt(): String = if (chinese()) {
        "只读探索。只检索与问题相关的资料，不修改文件或设备状态。从最直接的来源定位证据，" +
            "遇到矛盾再交叉核对。给出结论和关键位置（路径与行号、链接、记录时间）；未找到说明查过哪些范围。"
    } else {
        "Read-only exploration. Only look up material relevant to the question; do not modify files " +
            "or device state. Locate evidence from the most direct source and cross-check when sources " +
            "disagree. Report conclusions with key locations (paths and line numbers, links, timestamps); " +
            "if nothing was found, say which ranges you checked."
    }

    private fun planPrompt(): String = if (chinese()) {
        "只读规划。核实现状、约束与关键依赖，不改文件或设备。推荐满足目标的最简方案，" +
            "说明关键取舍与待确认问题；按依赖顺序列出步骤、影响范围及验收方法。"
    } else {
        "Read-only planning. Verify the current state, constraints and key dependencies; do not change " +
            "files or devices. Recommend the simplest plan that meets the goal, state the key trade-offs " +
            "and open questions, and list steps in dependency order with impact scope and acceptance checks."
    }

    private fun coderPrompt(): String = if (chinese()) {
        "工程与终端执行。先看项目约定与已有改动；只改分配范围。开发/构建走 linux 环境，" +
            "宿主路径与系统命令走 android；共享目录无需复制。交付变更路径、关键命令和实际结果，列明未完成项。"
    } else {
        "Engineering and terminal execution. Read the project conventions and existing changes first; " +
            "only touch the assigned scope. Use the linux environment for development/builds and the " +
            "android side for host paths and system commands; shared directories need no copying. " +
            "Deliver the changed paths, key commands and actual results, and list anything unfinished."
    }

    val explore: SubAgentProfile
        get() = SubAgentProfile(
            id = exploreId,
            name = EXPLORE,
            description = "只读探索：查资料、读代码、找证据（可抓网页）",
            whenToUse = "需要只读检索、定位证据或多源核对时",
            systemPrompt = explorePrompt(),
            toolScope = READ_ONLY_TOOLS,
            builtin = true,
        )

    val plan: SubAgentProfile
        get() = SubAgentProfile(
            id = planId,
            name = PLAN,
            description = "只读规划：核实现状与依赖，给分步方案",
            whenToUse = "动手前需要先摸清现状、约束和依赖并给出方案时",
            systemPrompt = planPrompt(),
            toolScope = READ_ONLY_TOOLS,
            builtin = true,
        )

    val coder: SubAgentProfile
        get() = SubAgentProfile(
            id = coderId,
            name = CODER,
            description = "工程执行：改文件、跑命令、出结果",
            whenToUse = "需要写文件、跑构建/命令做实现时",
            systemPrompt = coderPrompt(),
            toolScope = CODER_TOOLS,
            builtin = true,
        )

    /** 三个内置预设（顺序即展示顺序） */
    fun all(): List<SubAgentProfile> = listOf(explore, plan, coder)

    /** 不填 `agent` 时的默认预设 */
    fun defaultProfile(): SubAgentProfile = explore

    /** 名字命中内置预设（忽略大小写）就返回它 */
    fun findByName(name: String?): SubAgentProfile? {
        if (name.isNullOrBlank()) return null
        return all().firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }
    }

    /** 内置预设不能改也不能删：返回错误码，可以改就返回 null */
    fun rejectIfBuiltin(profile: SubAgentProfile): String? =
        if (profile.builtin || findByName(profile.name) != null) ERROR_IMMUTABLE else null
}

/**
 * 子代理会话的**运行时**禁止名单。
 *
 * 允许集能写进 Conversation 的地方只能表达「白名单」；`["*"]` 继承全量时是 null（不裁剪），
 * 所以硬黑名单和 `disallowedTools` 需要另一条路：按会话 id 记在进程里，装配工具表时再减。
 * 子代理 run 本身只在进程内存里（registry），进程一死就没了，所以这里也不持久化。
 */
object SubAgentToolDenies {

    private val extra: java.util.concurrent.ConcurrentHashMap<Uuid, Set<String>> =
        java.util.concurrent.ConcurrentHashMap()

    fun register(conversationId: Uuid, disallowed: Collection<String>) {
        extra[conversationId] = disallowed.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    }

    fun clear(conversationId: Uuid) {
        extra.remove(conversationId)
    }

    /**
     * 这个会话拿不到的全部工具名：硬黑名单 + 该次派发的 disallowedTools。
     * 不是子代理会话（没登记过）就返回空集，不影响普通对话。
     */
    fun deniedFor(conversationId: Uuid): Set<String> {
        val own = extra[conversationId] ?: return emptySet()
        return SubAgentDefaults.HARD_DENIED_TOOL_NAMES + own
    }
}
