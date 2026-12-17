package me.rerere.rikkahub.subagent

import kotlinx.serialization.Serializable
import kotlin.uuid.Uuid

/**
 * Phase 11 — sub-agent run record. Lives in [SubAgentRegistry]'s in-memory map for the
 * lifetime of the app process. Persistence intentionally out of scope for v1: spec says
 * "Background sub-agents survive only as long as the parent process is alive" and
 * documents that user-visibly. WorkManager-backed persistence is a v2 concern.
 *
 * The run is FROZEN once it reaches a terminal status. Mutations are done by replacing
 * the entry in the registry's StateFlow rather than mutating in place.
 */
@Serializable
data class SubAgentRun(
    val id: String,
    val parentChatId: String?, // the parent assistant chat that dispatched this — used for /stop cascade
    val parentAssistantId: String,
    val label: String,
    val task: String,
    val modelId: String?, // null = inherited from parent
    val tools: List<String>?, // null = inherited from parent
    val runInBackground: Boolean,
    val noResult: Boolean = false, // #78/#79: suppress result text from encodeRun/parent notification
    val timeoutSeconds: Int,
    val maxTrips: Int,
    val status: SubAgentStatus,
    val result: String? = null,
    val error: String? = null,
    val startedAtMs: Long,
    val finishedAtMs: Long? = null,
    val tokensIn: Long = 0,
    val tokensOut: Long = 0,
    /** 输入侧命中缓存的 token 数（命中率 = cached / in）；用于成本判读 */
    val tokensCached: Long = 0,
    val tripCount: Int = 0,
    /** 实际生效的工作区（会话级覆盖解析后）；null = 继承父助手 */
    val workspaceId: String? = null,
    /** 实际生效的工具白名单；null = 继承父助手（未收窄） */
    val toolScope: List<String>? = null,
    /** 本次派发是否属于“提权”（含写/执行类工具，或显式继承全量） */
    val elevated: Boolean = false,
    /** 生效工作区与父会话相同 → 写入可能互相覆盖（互踩风险可见化） */
    val sameWorkspaceAsParent: Boolean = false,
    /** 这次运行跑的会话 id（子代理自己的会话）。resume 靠它找回上下文 */
    val childConversationId: String? = null,
    /** 这次是续接哪个 run 的（resume 时填，普通派发为空） */
    val resumeOf: String? = null,
    /** 这次派发带的 disallowedTools（续接时照抄上一次的） */
    val disallowedTools: List<String>? = null,
    /**
     * 前台跑着时被用户点了「转到后台」：结束时**不再**往父会话投结果回执
     * （回执会多出一条 [Sub-agent …] 消息，还要再叫醒模型回一遍，用户嫌烦）。
     * 结果仍然留在 registry 里，要看就用 subagent_list / subagent_get。
     */
    val suppressReceipt: Boolean = false,
)

@Serializable
enum class SubAgentStatus {
    PENDING,
    RUNNING,
    SUCCEEDED,
    FAILED,
    TIMED_OUT,
    CANCELLED,
}

object SubAgentDefaults {
    const val DEFAULT_TIMEOUT_SECONDS = 300
    const val MAX_TIMEOUT_SECONDS = 1800
    const val DEFAULT_MAX_TRIPS = 12
    const val MAX_MAX_TRIPS = 30
    const val MAX_LABEL_LENGTH = 60
    const val GLOBAL_CONCURRENCY_CAP = 30
    const val MIN_PER_ASSISTANT_CAP = 1
    const val MAX_PER_ASSISTANT_CAP = 8
    const val REGISTRY_LRU_CAP = 50

    /** 子代理会话自动归到这个文件夹（每个助手一份，没有就自动建），主聊天的「聊天」列表就不会被塞满 */
    const val CONVERSATION_FOLDER_NAME = "子代理"
    const val MAX_RESUME_ID_LENGTH = 64

    /**
     * 子代理**默认**工具集：未显式指定时的最小权限集——**只读/检索 + 在自己的工作区内读写**。
     *
     * 设计动机：headless 会话的工具调用是**自动批准**的
     * （见 [me.rerere.rikkahub.data.ai.tools.HeadlessConversations] 的 auto-approve 集合），
     * 而子代理此前默认“继承父助手全量工具” → 派一个子代理等于交出「全量工具 + 免审批」。
     * 现在默认只给：只读/检索类，加上**工作区沙箱内**的读写类（工作区本身是隔离边界，
     * 写自己的沙箱不越权）；命令执行、SSH、系统文件（write_text_file 等）**不在**默认集内，
     * 要它们必须显式声明（dispatch 的 `tools`、或 profile 里写 `"*"` 继承父助手全量）。
     *
     * ⚠ 名字必须是与工具实际注册名**完全相等**的字符串（过滤是精确匹配，没有通配）。
     */
    val DEFAULT_SAFE_TOOL_SCOPE: List<String> = listOf(
        // 工作区工具：BDCC 的 WorkspaceTools 只注册这 6 个名字。
        // 从 agents 搬这个常量时没核对，列表里带着 workspace_read_folder、
        // workspace_list、workspace_search_code、workspace_create_folder、
        // workspace_apply_edits 五个本仓库根本没有的工具名 —— 白名单是精确匹配，
        // 这几个名字永远打不中，子代理能干的活被动少了一大块。
        "workspace_read_file",
        "workspace_write_file",
        "workspace_edit_file",
        // 设备侧文件工具（FileManagerTool）：与工作区互补，一个管沙箱一个管手机。
        "read_file",
        "list_files",
        "find_files",
        "file_info",
        // 记忆与技能：BDCC 的真名是 memory_tool 与 use_skill，不是 memory_search
        // 与 skill_get_content。
        "memory_tool",
        "use_skill",
        "web_fetch",
        "subagent_list",
        "subagent_get",
        // 工作区里的命令执行仍然要显式声明：headless 会话自动批准，shell 风险另算。
    )

    /**
     * 出现其中任一工具即视为“提权”派发（回显 elevated）。
     *
     * 口径：**越过工作区沙箱**或**能执行/触达外部**者才算提权——命令执行、后台任务、SSH、
     * 系统文件读写（write_text_file 可写手机任意路径）。**工作区内的读写不算**：那仍在
     * 隔离边界内（互踩风险另有 `workspace_shared_with_parent` 单独标记）。
     */
    val ELEVATED_TOOL_NAMES: Set<String> = setOf(
        // 工作区内的命令执行与后台任务
        "workspace_shell",
        "workspace_shell_output",
        "workspace_shell_kill",
        // 设备侧高危：这几套在 BDCC 里才是真正能越过工作区沙箱的东西。
        // 原列表是从 agents 直接搬的，带着 workspace_run_background、write_text_file、
        // ssh_exec 等本仓库根本没有的名字，而 root 与 shizuku 反倒漏了 ——
        // elevated 一直标不准。
        "root_shell",
        "shizuku_exec",
        "termux_run_command",
        "termux_session_start",
        "virtual_screen",
        "phone_use",
        // 设备文件写入（FileManagerTool 的写操作，可写手机任意路径）
        "write_binary_file",
        "delete_file",
        "move_file",
        "copy_file",
        "create_directory",
    )

    /** 显式声明“继承父助手全量工具”的标记（逃生口）。 */
    const val TOOL_SCOPE_INHERIT_ALL = "*"

    /**
     * 子代理**永远拿不到**的工具（硬黑名单）。
     *
     * 不可被 `["*"]` 突破：允许集先算出来、再减 [disallowedTools]、最后跟这份名单取交集。
     * 名字都是本仓库真实注册名（精确匹配）。对照 Maple 的名单按 momo 的工具名重映射：
     *  - subagent_dispatch：子代理不能再派子代理（除了 headless 守卫，再上一层双保险）
     *  - phone_use / virtual_screen：手机 GUI 与虚拟屏
     *  - app_* / appops_set / settings_put：设备状态写入（开关应用、改系统设置）
     *  - skill_create / skill_update / skill_delete：技能安装 / 改写
     * 记忆工具没有硬禁：momo 的 memory_tool 读写合一，禁掉连只读记忆也没了（见 FEATURES 说明）。
     */
    val HARD_DENIED_TOOL_NAMES: Set<String> = setOf(
        "subagent_dispatch",
        "phone_use",
        "virtual_screen",
        "app_enable",
        "app_disable",
        "app_force_stop",
        "app_uninstall",
        "appops_set",
        "settings_put",
        "skill_create",
        "skill_update",
        "skill_delete",
        // 网络搜索要用户配搜索服务商；子代理不碰（网页抓取 web_fetch / web_extract 走另一条）
        "search_web",
        "scrape_web",
    )

    /** Default system prompt used when the assistant's per-sub-agent prompt is empty. */
    val DEFAULT_SYSTEM_PROMPT = """
        You are a focused sub-agent dispatched by a parent assistant to complete a single
        task and return a concise summary.

        Rules:
        - Stay tightly scoped to the task you were given. Do not expand scope.
        - Use tools to gather facts before answering when accuracy matters.
        - Do NOT narrate progress step by step and do not emit progress lines. The parent
          only receives your FINAL message; intermediate narration is wasted tokens.
        - End with one short structured summary: what you did, what you found, and where any
          artifacts are (file paths). Aim for 100-500 words unless the task asks otherwise.
        - If the task is impossible, return a single short paragraph explaining why.
        - Do not ask the parent for clarification - make the best judgment call you can
          and proceed.
    """.trimIndent()
}

@Serializable
data class SubAgentRequest(
    val task: String,
    val modelId: String? = null,
    /**
     * #36: name of a configured [SubAgentProfile], resolved case-insensitively by
     * [SubAgentProfileResolver]. `modelId` above wins over the profile's model when both are
     * given; see [SubAgentEngine.executeRun].
     */
    val agentName: String? = null,
    val systemPrompt: String? = null,
    val tools: List<String>? = null,
    val runInBackground: Boolean = false,
    val noResult: Boolean = false,
    val timeoutSeconds: Int = SubAgentDefaults.DEFAULT_TIMEOUT_SECONDS,
    val maxTrips: Int = SubAgentDefaults.DEFAULT_MAX_TRIPS,
    val label: String? = null,
    /**
     * 会话级工作区覆盖（工作区 uuid 字符串）。优先级：request.workspaceId > profile.workspaceId >
     * 父助手的工作区。子代理因此可以跑在与父对话隔离的工作区里（P45/P46 的隔离从惯例变成配置项）。
     */
    val workspaceId: String? = null,
    /**
     * 续接已有子代理：上一次 subagent_dispatch 返回的 run id。
     * 给了它就沿用它原来的会话上下文，不能再带 agent / tools / model_id。
     */
    val resumeRunId: String? = null,
    /** 只做减法的黑名单（相对已经算出的允许集） */
    val disallowedTools: List<String>? = null,
)

object SubAgentRequestValidator {

    sealed class Result {
        data class Ok(val request: SubAgentRequest) : Result()
        data class Reject(val error: String, val detail: String) : Result()
    }

    fun validate(request: SubAgentRequest): Result {
        val task = request.task.trim()
        if (task.isEmpty()) {
            return Result.Reject("invalid_task", "task is required and may not be blank")
        }
        if (request.timeoutSeconds < 1) {
            return Result.Reject(
                "invalid_timeout",
                "timeout_seconds must be at least 1; got ${request.timeoutSeconds}"
            )
        }
        if (request.timeoutSeconds > SubAgentDefaults.MAX_TIMEOUT_SECONDS) {
            return Result.Reject(
                "invalid_timeout",
                "timeout_seconds exceeds max ${SubAgentDefaults.MAX_TIMEOUT_SECONDS}; got ${request.timeoutSeconds}"
            )
        }
        if (request.maxTrips < 1) {
            return Result.Reject(
                "invalid_max_trips",
                "max_trips must be at least 1; got ${request.maxTrips}"
            )
        }
        if (request.maxTrips > SubAgentDefaults.MAX_MAX_TRIPS) {
            return Result.Reject(
                "invalid_max_trips",
                "max_trips exceeds max ${SubAgentDefaults.MAX_MAX_TRIPS}; got ${request.maxTrips}"
            )
        }
        val resume = request.resumeRunId?.trim()?.takeIf { it.isNotEmpty() }
        if (resume != null) {
            if (resume.length > SubAgentDefaults.MAX_RESUME_ID_LENGTH) {
                return Result.Reject(
                    "invalid_resume",
                    "resume id exceeds ${SubAgentDefaults.MAX_RESUME_ID_LENGTH} chars; got ${resume.length}"
                )
            }
            // 续接沿用上一次的模型/工具/提示词，再传这些只会让人以为改了设定
            if (!request.agentName.isNullOrBlank() ||
                !request.modelId.isNullOrBlank() ||
                !request.tools.isNullOrEmpty()
            ) {
                return Result.Reject(
                    "invalid_resume",
                    "resume 续接已有子代理时不得同时指定 agent / tools / model_id；请仅传递 resume 与 task。"
                )
            }
        }
        request.label?.let {
            if (it.length > SubAgentDefaults.MAX_LABEL_LENGTH) {
                return Result.Reject(
                    "invalid_label",
                    "label exceeds ${SubAgentDefaults.MAX_LABEL_LENGTH} chars; got ${it.length}"
                )
            }
        }
        return Result.Ok(request.copy(task = task, resumeRunId = resume))
    }
}

/**
 * #36: a named, reusable sub-agent configuration - a name, description, custom system
 * prompt and model, defined once in settings so the dispatching model can pick a specialist by
 * NAME instead of memorizing a model uuid. Resolved by [SubAgentProfileResolver]. `modelId` null
 * means the profile itself defers to the parent's model, mirroring the "null = inherit"
 * convention already used by [SubAgentRequest.modelId].
 */
@Serializable
data class SubAgentProfile(
    val id: Uuid = Uuid.random(),
    val name: String = "",
    val description: String = "",
    val systemPrompt: String = "",
    val modelId: Uuid? = null,
    val enabled: Boolean = true,
    /** 该 profile 默认使用的工作区；null = 跟随父助手 */
    val workspaceId: Uuid? = null,
    /**
     * 该 profile 默认的工具白名单（只减不增）。
     *
     * null/空 = 落到 [SubAgentDefaults.DEFAULT_SAFE_TOOL_SCOPE]（工作区内读写），**不是**
     * 继承父助手全量；要继承全量请显式写 `["*"]`。
     */
    val toolScope: List<String>? = null,
    /** 内置预设（explore / plan / coder）：不可删改，不在 Settings 里落盘 */
    val builtin: Boolean = false,
    /** 何时该找它（写进 subagent_dispatch 的工具描述里，让主模型知道什么时候用） */
    val whenToUse: String? = null,
    /** 只做减法的黑名单：从允许集里再减掉这些名字 */
    val disallowedTools: List<String>? = null,
)
