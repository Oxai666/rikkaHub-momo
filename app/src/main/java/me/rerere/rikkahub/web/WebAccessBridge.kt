package me.rerere.rikkahub.web

import android.content.Context
import android.content.res.Configuration
import androidx.compose.ui.graphics.toArgb
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelType
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.ai.mcp.McpCommonOptions
import me.rerere.rikkahub.data.ai.mcp.McpServerConfig
import me.rerere.rikkahub.data.ai.mcp.serverUrl
import me.rerere.rikkahub.data.ai.tools.local.LocalToolOption
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.findModelById
import me.rerere.rikkahub.data.datastore.getCurrentAssistant
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.data.files.saveUploadFromBytes
import me.rerere.rikkahub.data.goal.Goal
import me.rerere.rikkahub.data.goal.GoalStatus
import me.rerere.rikkahub.data.goal.GoalStore
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.Folder
import me.rerere.rikkahub.data.model.getAssistantOf
import me.rerere.rikkahub.data.model.getChatModelOf
import me.rerere.rikkahub.data.model.pendingToolCalls
import me.rerere.rikkahub.data.preferences.ToolApprovalPreferences
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.repository.FolderRepository
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.rikkahub.service.ChatService
import me.rerere.rikkahub.subagent.SubAgentDefaults
import me.rerere.rikkahub.subagent.SubAgentPresets
import me.rerere.rikkahub.subagent.SubAgentProfile
import me.rerere.rikkahub.ui.components.ai.buildContextUsage
import me.rerere.rikkahub.ui.theme.PresetThemes
import me.rerere.rikkahub.ui.theme.findThemeById
import org.json.JSONArray
import org.json.JSONObject
import org.koin.java.KoinJavaComponent
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.uuid.Uuid

internal data class WebAccessUpload(
    val uri: String,
    val name: String,
    val size: Long,
    val mime: String,
    val file: File,
)

internal data class WebAccessMedia(
    val id: String,
    val file: File,
    val mime: String,
    val name: String,
)

/**
 * 网页访问（Zai Code 那套前端）的桥：把我们的 ChatService / SettingsStore / 会话数据
 * 按它的协议（/api/state 快照 + /api/action 动作 + /api/upload + /api/events SSE）暴露出去。
 *
 * 它是一套 "镜子" 式 UI：状态整包发，动作按名字调；这里把我们的概念映射成它的字段：
 *  - profiles = 助手；prompts = 助手视为提示词；purePrompt = 助手的纯净模式
 *  - subAgents = 内置 explore/plan/coder 预设 + 自定义 profile；subAgentsEnabled = 助手开了子代理工具
 *  - tools = 助手的本地工具（LocalToolOption）；mcpServers = 设置里的 MCP 服务器
 *  - projects = 助手文件夹；workspace = 绑定在会话/助手上的工作区
 *  - theme = 当前 App 主题（含自定义主题 / AMOLED），也就是我们自己的 UI 配色
 *  - 上下文卡片 = 现有的 buildContextUsage 估算
 */
internal class WebAccessBridge(
    private val context: Context,
    private val chatService: ChatService,
    private val conversationRepo: ConversationRepository,
    private val folderRepo: FolderRepository,
    private val settingsStore: SettingsStore,
    private val filesManager: FilesManager,
) {
    private val workspaceRepository: WorkspaceRepository
        get() = KoinJavaComponent.getKoin().get<WorkspaceRepository>()
    private val toolApprovalPreferences: ToolApprovalPreferences
        get() = KoinJavaComponent.getKoin().get<ToolApprovalPreferences>()

    private val instanceId = UUID.randomUUID().toString()
    val activeConversation = MutableStateFlow<Uuid?>(null)
    private val sessionRevision = MutableStateFlow(1)
    private val draftFolder = MutableStateFlow<Uuid?>(null)
    private val tick = MutableStateFlow(0L)
    private val uploads = MutableStateFlow<List<WebAccessUpload>>(emptyList())
    private val version = AtomicLong(0)
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val yoloState = MutableStateFlow<Boolean?>(null)

    private val idCounter = AtomicLong(1)
    private val idForward = ConcurrentHashMap<String, Long>()
    private val idBackward = ConcurrentHashMap<Long, String>()

    private val mediaCounter = AtomicLong(1)
    private val mediaById = ConcurrentHashMap<String, WebAccessMedia>()
    private val mediaBySource = ConcurrentHashMap<String, String>()
    private val uploadDir = File(context.filesDir, "web-access-uploads").apply { mkdirs() }

    @Synchronized
    private fun idOf(key: String): Long = idForward[key] ?: run {
        val id = idCounter.getAndIncrement()
        idForward[key] = id
        idBackward[id] = key
        id
    }

    @Synchronized
    private fun rawOf(id: Long): String? = idBackward[id]

    private fun uuidOf(id: Long, prefix: String): Uuid? {
        val raw = rawOf(id) ?: return null
        if (!raw.startsWith("$prefix:")) return null
        return runCatching { Uuid.parse(raw.removePrefix("$prefix:")) }.getOrNull()
    }

    private fun bump() {
        tick.value += 1
    }

    // ---------- 附件 ----------

    suspend fun upload(name: String, mime: String, bytes: ByteArray): JSONObject {
        val display = name.ifBlank { "file" }
        val uri = "upload:${UUID.randomUUID()}"
        val target = File(uploadDir, "${UUID.randomUUID()}-$display")
        target.writeBytes(bytes)
        uploads.value = uploads.value + WebAccessUpload(uri, display, bytes.size.toLong(), mime, target)
        bump()
        return JSONObject().put("ok", true).put("name", display)
    }

    private fun clearUploads() {
        uploads.value.forEach { runCatching { it.file.delete() } }
        uploads.value = emptyList()
    }

    private fun attachmentTag(name: String, uri: String, mime: String, size: Long): String {
        val meta = JSONObject().put("name", name).put("uri", uri).put("mime_type", mime).put("size", size)
        return "<claude_attachment_v1>$meta</claude_attachment_v1>"
    }

    // ---------- 媒体 ----------

    fun media(id: String): WebAccessMedia? = mediaById[id]

    private fun registerMedia(source: String): String? {
        if (source.isBlank() || source.startsWith("http://", true) || source.startsWith("https://", true) ||
            source.startsWith("data:", true)
        ) {
            return null
        }
        mediaBySource[source]?.let { return it }
        val path = source.removePrefix("file://")
        val file = File(path)
        if (!file.isFile) return null
        val id = "m${mediaCounter.getAndIncrement()}"
        val mime = when (file.extension.lowercase()) {
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "mp4" -> "video/mp4"
            "webm" -> "video/webm"
            "mp3" -> "audio/mpeg"
            "wav" -> "audio/wav"
            "ogg" -> "audio/ogg"
            else -> "application/octet-stream"
        }
        mediaById[id] = WebAccessMedia(id, file, mime, file.name)
        mediaBySource[source] = id
        return id
    }

    // ---------- 状态 ----------

    suspend fun locale(): JSONObject {
        val chinese = java.util.Locale.getDefault().language.startsWith("zh")
        val labels = JSONObject()
        ReasoningLevel.entries.forEach { level ->
            labels.put(level.serial(), levelLabel(level, chinese))
        }
        return JSONObject()
            .put("language", if (chinese) "zh-CN" else "en")
            .put("reasoningLabels", labels)
            .put("reasoningTitle", if (chinese) "推理档位" else "Reasoning")
            .put("reasoningHint", if (chinese) "和手机上的助手设置一致" else "Synced with the assistant on your phone")
    }

    private fun ReasoningLevel.serial(): String = name.lowercase()

    private fun levelLabel(level: ReasoningLevel, chinese: Boolean): String = when (level) {
        ReasoningLevel.OFF -> if (chinese) "关闭" else "Off"
        ReasoningLevel.AUTO -> if (chinese) "自动" else "Auto"
        ReasoningLevel.LOW -> if (chinese) "低" else "Low"
        ReasoningLevel.MEDIUM -> if (chinese) "中" else "Medium"
        ReasoningLevel.HIGH -> if (chinese) "高" else "High"
        ReasoningLevel.XHIGH -> if (chinese) "很高" else "XHigh"
        ReasoningLevel.MAX -> if (chinese) "最高" else "Max"
    }

    private fun themeJson(settings: Settings): JSONObject {
        val dark = when (settings.colorModePref(context)) {
            "LIGHT" -> false
            "DARK" -> true
            else -> (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
        }
        val scheme = findThemeById(settings.themeId, settings.customThemes)
            ?.getColorScheme(dark)
            ?: PresetThemes[0].getColorScheme(dark)
        val amoled = context.getSharedPreferences("rikkahub.preferences", Context.MODE_PRIVATE)
            .getBoolean("amoledDark", false)
        val colors = JSONObject()
        fun put(name: String, argb: Int) {
            colors.put(name, String.format("#%06x", argb and 0xFFFFFF))
        }
        val background = if (dark && amoled) 0xFF000000.toInt() else scheme.background.toArgb()
        val surface = if (dark && amoled) 0xFF000000.toInt() else scheme.surface.toArgb()
        put("background", background)
        put("on-background", scheme.onBackground.toArgb())
        put("surface", surface)
        put("surface-low", scheme.surfaceContainerLow.toArgb())
        put("surface-high", scheme.surfaceContainerHigh.toArgb())
        put("surface-highest", scheme.surfaceContainerHighest.toArgb())
        put("on-surface", scheme.onSurface.toArgb())
        put("on-surface-variant", scheme.onSurfaceVariant.toArgb())
        put("outline", scheme.outline.toArgb())
        put("outline-variant", scheme.outlineVariant.toArgb())
        put("primary", scheme.primary.toArgb())
        put("on-primary", scheme.onPrimary.toArgb())
        put("secondary", scheme.secondary.toArgb())
        put("error", scheme.error.toArgb())
        put("error-container", scheme.errorContainer.toArgb())
        put("on-error-container", scheme.onErrorContainer.toArgb())
        put("inverse-surface", scheme.inverseSurface.toArgb())
        put("inverse-on-surface", scheme.inverseOnSurface.toArgb())
        return JSONObject().put("dark", dark).put("colors", colors)
            .put("surfaceVariant", String.format("#%06x", scheme.surfaceVariant.toArgb() and 0xFFFFFF))
    }

    private fun Settings.colorModePref(context: Context): String {
        // 和 rememberCurrentColorMode 同一份 shared preference
        val prefs = context.getSharedPreferences("rikkahub.preferences", Context.MODE_PRIVATE)
        return prefs.getString("colorMode", "SYSTEM") ?: "SYSTEM"
    }

    suspend fun snapshot(): JSONObject {
        val settings = settingsStore.awaitLoaded()
        val allConversations = runCatching {
            conversationRepo.getConversationsOfAssistant(settings.assistantId).first()
        }.getOrDefault(emptyList())
        val allFolders = runCatching {
            folderRepo.getFoldersOfAssistant(settings.getCurrentAssistant().id).first()
        }.getOrDefault(emptyList())
        val subAgentFolderIds = allFolders
            .filter { it.name == SubAgentDefaults.CONVERSATION_FOLDER_NAME }
            .map { it.id }
            .toSet()
        // 子代理的文件夹/会话照常显示，只是默认选中的会话优先普通对话，不选子代理项目里的
        val visibleConversations = allConversations
        val visibleFolders = allFolders
        if (activeConversation.value == null) {
            val preferred = allConversations.firstOrNull { c ->
                !c.isSubAgentRun && c.folderId !in subAgentFolderIds
            } ?: allConversations.firstOrNull()
            preferred?.let { latest ->
                activeConversation.value = latest.id
                sessionRevision.value += 1
            }
        }
        val conversation = activeConversation.value?.let { id ->
            runCatching { chatService.getConversation(id) }.getOrNull()
        }
        val assistant = conversation?.let { settings.getAssistantOf(it) } ?: settings.getCurrentAssistant()
        val model = conversation?.let { settings.getChatModelOf(it) } ?: settings.findModelById(
            assistant.chatModelId ?: settings.chatModelId
        )
        val jobs = runCatching { chatService.getConversationJobs().first() }.getOrDefault(emptyMap())
        val activeId = activeConversation.value ?: conversation?.id
        val running = activeId != null && jobs[activeId] != null
        val conversations = visibleConversations
        val folders = visibleFolders
        val workspaces = runCatching { workspaceRepository.listFlow().first() }.getOrDefault(emptyList())

        val workspaceId = conversation?.workspaceIdOverride ?: assistant.workspaceId
        val workspace = workspaces.firstOrNull { it.id == workspaceId?.toString() }
        val workspaceJson = JSONObject()
            .put("uri", workspace?.let { "workspace:${it.id}" } ?: "")
            .put("name", workspace?.name ?: "")
            .put("path", workspace?.root ?: "")

        val contextUsage = if (conversation != null) {
            val estimate = runCatching { chatService.estimateContextTools(conversation.id) }.getOrNull()
            runCatching {
                buildContextUsage(
                    conversation = conversation,
                    model = model,
                    assistant = assistant,
                    settings = settings,
                    autoCompressThreshold = settings.autoCompressThreshold,
                    toolEstimate = estimate,
                )
            }.getOrNull()
        } else {
            null
        }
        val pendingTool = conversation?.pendingToolCalls?.firstOrNull()
        val pendingApproval = pendingTool?.let { tool ->
            JSONObject()
                .put("id", idOf("t:${tool.toolCallId}"))
                .put("tool", tool.toolName)
                .put("summary", "等待审批 · ${tool.toolName}")
                .put("arguments", tool.input)
                .put("risk", "需要你确认")
        } ?: JSONObject.NULL

        val contextLength = (model?.contextLength ?: 1_000_000).coerceAtLeast(64_000)
        val thresholdTokens = (contextLength * settings.autoCompressThreshold).toLong()
        val usageTurns = conversation?.currentMessages?.count { it.role == MessageRole.USER } ?: 0

        val conversationsJson = JSONArray()
        conversations.forEach { c ->
            conversationsJson.put(
                JSONObject()
                    .put("id", idOf("c:${c.id}"))
                    .put("title", c.title.ifBlank { context.getString(R.string.chat_page_new_chat) })
                    .put("projectId", c.folderId?.let { idOf("f:$it") } ?: JSONObject.NULL)
                    .put("status", if (jobs[c.id] != null) "running" else "idle")
                    .put("pinned", c.isPinned)
                    .put("archived", false)
                    .put("updatedAt", c.updateAt.toEpochMilli())
            )
        }
        val projectsJson = JSONArray()
        folders.forEach { f ->
            projectsJson.put(
                JSONObject()
                    .put("id", idOf("f:${f.id}"))
                    .put("name", f.name)
                    .put("workspaceUri", "folder:${f.id}")
                    .put("pinned", false)
                    .put("archived", false)
            )
        }

        // profiles = 服务商（模型选择 / 压缩 / 子代理表单里的「服务商」都是它）
        val providers = settings.providers.filter { provider -> provider.models.any { it.type == ModelType.CHAT } }
        val profilesJson = JSONArray()
        providers.forEach { provider ->
            val modelsJson = JSONArray()
            provider.models.filter { it.type == ModelType.CHAT }.forEach { m ->
                modelsJson.put(JSONObject().put("id", m.id.toString()).put("name", m.displayName.ifBlank { m.modelId }))
            }
            profilesJson.put(
                JSONObject()
                    .put("id", provider.id.toString())
                    .put("name", provider.name.ifBlank { "Provider" })
                    .put("models", modelsJson)
            )
        }
        val activeProviderId = providers.firstOrNull { provider ->
            model != null && provider.models.any { it.id == model.id }
        }?.id?.toString() ?: ""
        val modelsJson = JSONArray()
        providers.forEach { provider ->
            provider.models.filter { it.type == ModelType.CHAT }.forEach { m ->
                modelsJson.put(
                    JSONObject()
                        .put("id", m.id.toString())
                        .put("name", m.displayName.ifBlank { m.modelId })
                        .put("providerId", provider.id.toString())
                        .put("providerName", provider.name.ifBlank { "Provider" }),
                )
            }
        }

        val promptsJson = JSONArray()
        settings.assistants.forEach { a ->
            promptsJson.put(
                JSONObject()
                    .put("id", a.id.toString())
                    .put("name", a.name.ifBlank { "Assistant" })
                    .put("prompt", a.systemPrompt)
                    .put("messageTemplate", a.messageTemplate)
                    .put("exampleConversation", "")
                    .put("builtIn", false)
            )
        }

        val subAgentsJson = JSONArray()
        (SubAgentPresets.all() + settings.subAgents).forEach { p ->
            subAgentsJson.put(
                JSONObject()
                    .put("id", p.id.toString())
                    .put("name", p.name)
                    .put("profileId", assistant.id.toString())
                    .put("model", p.modelId?.let { id -> settings.findModelById(id)?.displayName } ?: "")
                    .put("description", p.whenToUse ?: p.description)
                    .put("enabled", p.enabled)
            )
        }

        val toolsJson = JSONArray()
        localToolsCatalog(context).forEach { (option, name, title, desc) ->
            toolsJson.put(
                JSONObject()
                    .put("name", name)
                    .put("title", title)
                    .put("description", desc)
                    .put("locked", false)
                    .put("enabled", option in assistant.localTools)
            )
        }

        val mcpJson = JSONArray()
        settings.mcpServers.forEach { server ->
            val tools = JSONArray()
            server.commonOptions.tools.forEach { tool ->
                tools.put(
                    JSONObject()
                        .put("name", tool.name)
                        .put("description", tool.description ?: "")
                        .put("inputSchema", tool.inputSchema?.toString() ?: "")
                )
            }
            mcpJson.put(
                JSONObject()
                    .put("id", server.id.toString())
                    .put("name", server.commonOptions.name.ifBlank { server.serverUrl })
                    .put("url", server.serverUrl)
                    .put("enabled", server.commonOptions.enable)
                    .put("rawJson", JSONObject().put("url", server.serverUrl).toString(2))
                    .put("timeoutSeconds", 60)
                    .put("tools", tools)
            )
        }

        val uploadsJson = JSONArray()
        uploads.value.forEachIndexed { index, upload ->
            uploadsJson.put(
                JSONObject()
                    .put("index", index)
                    .put("uri", upload.uri)
                    .put("name", upload.name)
                    .put("size", upload.size)
                    .put("kind", upload.mime.substringBefore('/'))
            )
        }

        val messagesArray = messagesJson(conversation)
        val mediaJson = JSONArray()
        mediaBySource.forEach { (source, id) ->
            mediaJson.put(JSONObject().put("source", source).put("id", id))
        }

        val title = conversation?.title?.takeIf { it.isNotBlank() }
            ?: context.getString(R.string.chat_page_new_chat)

        return JSONObject()
            .put("instanceId", instanceId)
            .put("version", version.incrementAndGet())
            .put("theme", themeJson(settings))
            .put("media", mediaJson)
            .put("motionEnabled", true)
            .put("streamingAnimationMode", "fade")
            .put("canContinue", false)
            .put("composerDelivery", JSONObject().put("enabled", false).put("queued", 0).put("parked", 0))
            .put("locale", locale())
            .put("sessionRevision", sessionRevision.value)
            .put("conversationId", activeId?.let { idOf("c:$it") } ?: 0L)
            .put("projectId", (conversation?.folderId ?: draftFolder.value)?.let { idOf("f:$it") } ?: JSONObject.NULL)
            .put("title", title)
            .put("running", running)
            .put("loading", false)
            .put("generating", running)
            .put("compressing", false)
            .put("status", if (running) context.getString(R.string.notification_web_server_running) else "")
            .put("profileId", activeProviderId)
            .put("model", model?.id?.toString() ?: "")
            .put("modelName", model?.displayName?.ifBlank { model.modelId } ?: "")
            .put("workspace", workspaceJson)
            .put("conversations", conversationsJson)
            .put("projects", projectsJson)
            .put("messages", messagesArray)
            .put("uploads", uploadsJson)
            .put("profiles", profilesJson)
            .put("models", modelsJson)
            .put(
                "autoApproval",
                yoloState.value ?: runCatching { toolApprovalPreferences.currentYolo() }.getOrNull()?.also {
                    yoloState.value = it
                } ?: false
            )
            .put("reasoning", (conversation?.config?.reasoningLevel ?: assistant.reasoningLevel).serial())
            .put("reasoningOptions", JSONArray(ReasoningLevel.entries.map { it.serial() }))
            .put("promptId", assistant.id.toString())
            .put("purePrompt", assistant.pureMode)
            .put("prompts", promptsJson)
            .put("subAgentsEnabled", LocalToolOption.SubAgents in assistant.localTools)
            .put("subAgents", subAgentsJson)
            .put("tools", toolsJson)
            .put("mcpServers", mcpJson)
            .put(
                "context",
                JSONObject()
                    .put("tokens", contextUsage?.used ?: 0)
                    .put("messages", conversation?.currentMessages?.size ?: 0)
                    .put("turns", usageTurns)
                    .put("compressed", conversation?.currentMessages?.any { it.isContextCheckpoint } == true)
                    .put("updating", false)
            )
            .put(
                "compression",
                JSONObject()
                    .put("mode", "tokens")
                    .put("turns", 1)
                    .put("tokens", thresholdTokens)
                    .put("chunks", 1)
                    .put("minChunks", 1)
                    .put("maxChunks", 1)
                    .put("profileId", "")
                    .put("model", "")
            )
            .put("approval", pendingApproval)
            .put("question", JSONObject.NULL)
            .put("assistantName", assistant.name.ifBlank { "Assistant" })
            .put("planMode", assistant.collaborationMode == "plan")
            .put("goal", goalJson(activeId?.toString() ?: settings.assistantId.toString()))
    }

    private fun isChinese(): Boolean = java.util.Locale.getDefault().language.startsWith("zh")

    private fun goalStatusLabel(status: GoalStatus, chinese: Boolean): String = when (status) {
        GoalStatus.ACTIVE -> if (chinese) "进行中" else "Active"
        GoalStatus.PAUSED -> if (chinese) "已暂停" else "Paused"
        GoalStatus.BLOCKED -> if (chinese) "受阻" else "Blocked"
        GoalStatus.USAGE_LIMITED -> if (chinese) "额度用尽" else "Usage limited"
        GoalStatus.BUDGET_LIMITED -> if (chinese) "预算用尽" else "Budget limited"
        GoalStatus.COMPLETE -> if (chinese) "已完成" else "Completed"
    }

    private fun goalJson(key: String): Any {
        val g = GoalStore.get(key) ?: return JSONObject.NULL
        val chinese = isChinese()
        val endMs = if (g.status.isLive) System.currentTimeMillis() else g.updatedAtMs
        return JSONObject()
            .put("objective", g.objective)
            .put("status", g.status.name.lowercase())
            .put("displayName", goalStatusLabel(g.status, chinese))
            .put("note", g.note)
            .put("tokensUsed", g.tokensUsed)
            .put("seconds", ((endMs - g.createdAtMs) / 1000).coerceAtLeast(0))
            .put("revision", g.revision)
            .put("continuedRounds", GoalStore.continuationCountOf(key))
    }

    private fun goalKey(): String =
        activeConversation.value?.toString() ?: settingsStore.settingsFlow.value.assistantId.toString()

    private suspend fun ensureActiveConversation(): Uuid {
        val conv = activeConversation.value ?: run {
            val settings = settingsStore.awaitLoaded()
            val latest = runCatching {
                val assistant = settings.getCurrentAssistant()
                val subAgentFolders = folderRepo.getFoldersOfAssistant(assistant.id).first()
                    .filter { it.name == SubAgentDefaults.CONVERSATION_FOLDER_NAME }
                    .map { it.id }
                    .toSet()
                conversationRepo.getConversationsOfAssistant(settings.assistantId).first()
                    .firstOrNull { !it.isSubAgentRun && it.folderId !in subAgentFolders }
            }.getOrNull()
            (latest?.id ?: Uuid.random()).also {
                activeConversation.value = it
                sessionRevision.value += 1
            }
        }
        if (runCatching { chatService.getConversation(conv) }.getOrNull() == null) {
            chatService.initializeConversation(conv)
        }
        return conv
    }

    private suspend fun resumeGoal() {
        val key = goalKey()
        val goal = GoalStore.get(key) ?: error("还没有目标")
        GoalStore.set(
            key,
            goal.copy(status = GoalStatus.ACTIVE, updatedAtMs = System.currentTimeMillis()),
        )
        GoalStore.resetCounters(key)
        val conv = ensureActiveConversation()
        chatService.sendMessage(
            conv,
            listOf(UIMessagePart.Text(context.getString(R.string.goal_resume_prompt))),
            answer = true,
        )
    }

    private fun messagesJson(conversation: Conversation?): JSONArray {
        val arr = JSONArray()
        conversation?.currentMessages?.forEach { message ->
            val texts = mutableListOf<String>()
            val thoughts = mutableListOf<String>()
            message.parts.forEach { part ->
                when (part) {
                    is UIMessagePart.Text -> texts += part.text
                    is UIMessagePart.Reasoning -> thoughts += part.reasoning
                    is UIMessagePart.Image -> {
                        val id = registerMedia(part.url)
                        val media = id?.let { mediaById[it] }
                        texts += attachmentTag(
                            name = media?.name ?: "image",
                            uri = part.url,
                            mime = media?.mime ?: "image/*",
                            size = media?.file?.length() ?: 0L,
                        )
                    }
                    is UIMessagePart.Document -> texts += attachmentTag(
                        name = part.fileName,
                        uri = part.url,
                        mime = part.mime,
                        size = 0L
                    )
                    is UIMessagePart.Video -> texts += attachmentTag("video", part.url, "video/*", 0L)
                    is UIMessagePart.Audio -> texts += attachmentTag("audio", part.url, "audio/*", 0L)
                    is UIMessagePart.Tool -> if (part.toolName.isNotBlank()) {
                        val outputs = part.output.mapNotNull { output ->
                            when (output) {
                                is UIMessagePart.Text -> output.text
                                is UIMessagePart.Image -> {
                                    val mediaId = registerMedia(output.url)
                                    val media = mediaId?.let { mediaById[it] }
                                    attachmentTag(
                                        name = media?.name ?: "image",
                                        uri = output.url,
                                        mime = media?.mime ?: "image/*",
                                        size = media?.file?.length() ?: 0L,
                                    )
                                }
                                is UIMessagePart.Document -> attachmentTag(
                                    name = output.fileName,
                                    uri = output.url,
                                    mime = output.mime,
                                    size = 0L
                                )
                                is UIMessagePart.Video -> attachmentTag("video", output.url, "video/*", 0L)
                                is UIMessagePart.Audio -> attachmentTag("audio", output.url, "audio/*", 0L)
                                else -> null
                            }
                        }.joinToString("\n\n")
                        arr.put(
                            JSONObject()
                                .put("id", idOf("tool:${part.toolCallId}"))
                                .put("role", "tool")
                                .put("content", outputs)
                                .put("thinking", "")
                                .put("toolName", part.toolName)
                                .put("toolInput", part.input)
                                .put(
                                    "toolState",
                                    when {
                                        part.output.isNotEmpty() -> "done"
                                        part.approvalState is ToolApprovalState.Pending -> "pending"
                                        part.approvalState is ToolApprovalState.Denied -> "denied"
                                        else -> "running"
                                    }
                                )
                                .put("model", "")
                                .put("tokensPerSecond", 0.0)
                                .put("deepSeekCacheHitRate", JSONObject.NULL)
                        )
                    }
                    else -> Unit
                }
            }
            val content = texts.joinToString("\n\n")
            val thinking = thoughts.joinToString("\n\n")
            if (content.isBlank() && thinking.isBlank()) return@forEach
            arr.put(
                JSONObject()
                    .put("id", idOf("m:${message.id}"))
                    .put("role", if (message.role == MessageRole.USER) "user" else "assistant")
                    .put("content", content)
                    .put("thinking", thinking)
                    .put("toolName", "")
                    .put("toolInput", "")
                    .put("model", message.modelSnapshot?.displayName ?: "")
                    .put("tokensPerSecond", message.lastUsage?.let { usage ->
                        val ms = message.generationTimeMs ?: 0L
                        if (ms > 0) usage.completionTokens * 1000.0 / ms else 0.0
                    } ?: 0.0)
                    .put("deepSeekCacheHitRate", JSONObject.NULL)
            )
        }
        return arr
    }

    fun stateFlow(): Flow<JSONObject> {
        val conversationFlow = activeConversation.flatMapLatest { id ->
            if (id == null) {
                flowOf<Conversation?>(null)
            } else {
                flow {
                    // 拿一个会话引用并加载好，避免空闲回收把 session 清掉后这里还盯着旧的 StateFlow，
                    // 表现就是发完消息网页一直不更新（App 那边正常回话）
                    chatService.addConversationReference(id)
                    try {
                        runCatching { chatService.initializeConversation(id) }
                        emitAll(chatService.getConversationFlow(id).map<Conversation, Conversation?> { it })
                    } finally {
                        chatService.removeConversationReference(id)
                    }
                }
            }
        }
        val meta = combine(
            settingsStore.settingsFlow,
            activeConversation,
            sessionRevision,
            tick,
            uploads,
        ) { _, _, _, _, _ -> Unit }
        return combine(meta, conversationFlow) { _, _ -> snapshot() }
    }

    // ---------- 动作 ----------

    suspend fun action(args: JSONObject): JSONObject {
        val name = args.optString("action")
        when (name) {
            "send" -> send(args)
            "stop" -> activeConversation.value?.let { chatService.stopGeneration(it) }
            "continue" -> error("手机端暂不支持续写")
            "new" -> {
                clearUploads()
                activeConversation.value = Uuid.random()
                draftFolder.value = null
                sessionRevision.value += 1
            }
            "select" -> {
                val id = uuidOf(args.optLong("id"), "c") ?: error("会话不存在")
                clearUploads()
                activeConversation.value = id
                draftFolder.value = null
                sessionRevision.value += 1
            }
            "newProjectChat" -> {
                val folder = uuidOf(args.optLong("id"), "f") ?: error("项目不存在")
                clearUploads()
                activeConversation.value = Uuid.random()
                draftFolder.value = folder
                sessionRevision.value += 1
            }
            "projectCreate" -> {
                val settings = settingsStore.awaitLoaded()
                val suffix = args.optString("uri").substringAfterLast(':').ifBlank { "新项目" }
                folderRepo.createFolder(settings.assistantId, suffix.take(24))
            }
            "projectRename" -> {
                val folder = uuidOf(args.optLong("id"), "f") ?: error("项目不存在")
                val title = args.optString("name").ifBlank { args.optString("title") }
                require(title.isNotBlank()) { "名称不能为空" }
                folderRepo.renameFolder(folder, title)
            }
            "projectPin", "projectArchive", "projectRestore" -> Unit
            "workspace" -> {
                val ws = args.optString("uri").removePrefix("workspace:")
                val workspaceId = runCatching { Uuid.parse(ws) }.getOrNull()
                val conv = ensureActiveConversation()
                chatService.updateWorkspaceOverride(conv, workspaceId)
            }
            "browseWorkspace" -> return browseWorkspace()
            "autoApproval" -> {
                val enabled = args.optBoolean("enabled")
                yoloState.value = enabled
                ioScope.launch { runCatching { toolApprovalPreferences.setYolo(enabled) } }
            }
            "model" -> applyModel(args)
            "reasoning" -> applyReasoning(args)
            "approval" -> approve(args)
            "question" -> error("手机端暂不支持问答")
            "removeUpload" -> {
                val uri = args.optString("uri")
                uploads.value = uploads.value.filterNot { it.uri == uri }
            }
            "planMode" -> {
                val enabled = args.optBoolean("enabled")
                updateCurrentAssistant { assistant ->
                    assistant.copy(collaborationMode = if (enabled) "plan" else "default")
                }
            }
            "promptSelect" -> {
                val id = runCatching { Uuid.parse(args.optString("id")) }.getOrNull() ?: error("助手不存在")
                settingsStore.selectAssistant(id)
                activeConversation.value = null
                clearUploads()
                sessionRevision.value += 1
            }
            "purePrompt" -> {
                val enabled = args.optBoolean("enabled")
                val settings = settingsStore.awaitLoaded()
                val current = settings.getCurrentAssistant()
                settingsStore.update { s ->
                    s.copy(assistants = s.assistants.map {
                        if (it.id ==
                            current.id) {
                            it.copy(pureMode = enabled)
                        } else {
                            it
                        }
                    })
                }
            }
            "promptSave" -> savePrompt(args)
            "promptDelete" -> deletePrompt(args)
            "subAgentsEnabled" -> updateCurrentAssistant { assistant ->
                val tools = if (args.optBoolean("enabled")) {
                    if (LocalToolOption.SubAgents in assistant.localTools) {
                        assistant.localTools
                    } else {
                        assistant.localTools + LocalToolOption.SubAgents
                    }
                } else {
                    assistant.localTools - LocalToolOption.SubAgents
                }
                assistant.copy(localTools = tools)
            }
            "subAgentSave" -> saveSubAgent(args)
            "subAgentDelete" -> deleteSubAgent(args)
            "tool" -> toggleTool(args)
            "mcpSave" -> saveMcp(args)
            "mcpDelete" -> {
                val id = args.optString("id")
                settingsStore.update { s ->
                    s.copy(mcpServers = s.mcpServers.filterNot { it.id.toString() == id })
                }
            }
            "mcpEnabled" -> {
                val id = args.optString("id")
                val enabled = args.optBoolean("enabled")
                settingsStore.update { s ->
                    s.copy(mcpServers = s.mcpServers.map { server ->
                        if (server.id.toString() == id) {
                            server.clone(commonOptions = server.commonOptions.copy(enable = enabled))
                        } else {
                            server
                        }
                    })
                }
            }
            "mcpRefresh", "refreshContext" -> Unit
            "compression" -> {
                val mode = args.optString("mode", "tokens")
                val tokens = args.optLong("tokens", 0L)
                val settings = settingsStore.awaitLoaded()
                val model = settings.findModelById(settings.getCurrentAssistant().chatModelId ?: settings.chatModelId)
                val contextLength = (model?.contextLength ?: 1_000_000).coerceAtLeast(64_000)
                val threshold = if (mode == "off") 0.5f else (tokens.toFloat() / contextLength).coerceIn(0.5f, 0.95f)
                settingsStore.update { it.copy(autoCompressThreshold = threshold) }
            }
            "compress" -> {
                val conv = activeConversation.value ?: error("当前没有会话")
                chatService.compressConversation(
                    conversationId = conv,
                    additionalPrompt = args.optString("instruction"),
                ).getOrThrow()
            }
            "rename" -> {
                val id = args.optLong("id")
                val conv = uuidOf(id, "c") ?: activeConversation.value ?: error("会话不存在")
                chatService.updateTitle(conv, args.optString("title").ifBlank { args.optString("name") })
            }
            "pin" -> {
                val conv = uuidOf(args.optLong("id"), "c") ?: error("会话不存在")
                val enabled = args.optBoolean("enabled")
                val current = chatService.getConversation(conv)
                if (current != null && current.isPinned != enabled) chatService.toggleConversationPinned(conv)
            }
            "archive", "restore" -> Unit
            "branch" -> {
                val conv = activeConversation.value ?: error("当前没有会话")
                val message = uuidOf(args.optLong("id"), "m") ?: error("消息不存在")
                val fork = chatService.forkConversationAtMessage(conv, message)
                activeConversation.value = fork.id
                sessionRevision.value += 1
            }
            "goalCreate" -> {
                val objective = args.optString("objective").trim()
                require(objective.isNotEmpty()) { "目标不能为空" }
                val conv = ensureActiveConversation()
                val key = conv.toString()
                GoalStore.set(key, Goal(objective = objective))
                GoalStore.clearBlocked(key)
                GoalStore.resetContinuation(key)
            }
            "goalEdit" -> {
                val objective = args.optString("objective").trim()
                require(objective.isNotEmpty()) { "目标不能为空" }
                GoalStore.editObjective(goalKey(), objective) ?: error("还没有目标")
            }
            "goalPause" -> {
                val key = goalKey()
                val goal = GoalStore.get(key) ?: error("还没有目标")
                GoalStore.set(
                    key,
                    goal.copy(status = GoalStatus.PAUSED, updatedAtMs = System.currentTimeMillis()),
                )
            }
            "goalResume" -> resumeGoal()
            "goalClear" -> GoalStore.clear(goalKey())
            "editMessage" -> {
                val conv = activeConversation.value ?: error("当前没有会话")
                val message = uuidOf(args.optLong("id"), "m") ?: error("消息不存在")
                val text = args.optString("text")
                require(text.isNotBlank()) { "内容不能为空" }
                chatService.initializeConversation(conv)
                chatService.editMessage(conv, message, listOf(UIMessagePart.Text(text)))
            }
            "regenerate" -> {
                val conv = activeConversation.value ?: error("当前没有会话")
                val message = uuidOf(args.optLong("id"), "m") ?: error("消息不存在")
                chatService.initializeConversation(conv)
                chatService.regenerateAtMessage(conv, message)
                sessionRevision.value += 1
            }
            else -> error("未知操作：$name")
        }
        bump()
        return JSONObject().put("ok", true)
    }

    private suspend fun send(args: JSONObject) {
        val text = args.optString("text")
        val pending = uploads.value
        require(text.isNotBlank() || pending.isNotEmpty()) { "请输入消息或上传文件" }
        val settings = settingsStore.awaitLoaded()
        val convId = activeConversation.value ?: Uuid.random().also { activeConversation.value = it }
        chatService.initializeConversation(convId)
        draftFolder.value?.let { folder ->
            chatService.updateDraftConversationFolder(convId, folder)
            draftFolder.value = null
        }
        val parts = mutableListOf<UIMessagePart>()
        if (text.isNotBlank()) parts += UIMessagePart.Text(text)
        pending.forEach { upload ->
            parts += when {
                upload.mime.startsWith("image/") -> UIMessagePart.Image(upload.file.absolutePath)
                upload.mime.startsWith("video/") -> UIMessagePart.Video(upload.file.absolutePath)
                upload.mime.startsWith("audio/") -> UIMessagePart.Audio(upload.file.absolutePath)
                else -> UIMessagePart.Document(
                    url = upload.file.absolutePath,
                    fileName = upload.name,
                    mime = upload.mime,
                )
            }
        }
        chatService.sendMessage(convId, parts, answer = true)
        uploads.value.forEach { runCatching { it.file.delete() } }
        uploads.value = emptyList()
        sessionRevision.value += 1
    }

    private suspend fun browseWorkspace(): JSONObject {
        val workspaces = runCatching { workspaceRepository.listFlow().first() }.getOrDefault(emptyList())
        val entries = JSONArray()
        workspaces.forEach { ws ->
            entries.put(
                JSONObject()
                    .put("uri", "workspace:${ws.id}")
                    .put("name", ws.name)
                    .put("browsable", false)
            )
        }
        return JSONObject().put("entries", entries).put("uri", "").put("needsStoragePermission", false)
    }

    private suspend fun applyModel(args: JSONObject) {
        val modelId = runCatching { Uuid.parse(args.optString("model")) }.getOrNull() ?: error("模型不存在")
        val conv = activeConversation.value
        if (conv != null && runCatching { chatService.getConversation(conv) }.getOrNull() != null) {
            chatService.updateChatAssistant(conv) { it.copy(chatModelId = modelId) }
        } else {
            updateCurrentAssistant { it.copy(chatModelId = modelId) }
        }
    }

    private suspend fun applyReasoning(args: JSONObject) {
        val value = args.optString("value")
        val level = ReasoningLevel.entries.firstOrNull { it.serial() == value.lowercase() } ?: ReasoningLevel.AUTO
        val conv = activeConversation.value
        if (conv != null && runCatching { chatService.getConversation(conv) }.getOrNull() != null) {
            chatService.updateChatAssistant(conv) { it.copy(reasoningLevel = level) }
        } else {
            updateCurrentAssistant { it.copy(reasoningLevel = level) }
        }
    }

    private suspend fun approve(args: JSONObject) {
        val conv = activeConversation.value ?: error("当前没有会话")
        val conversation = chatService.getConversation(conv) ?: error("会话不存在")
        val pending = conversation.pendingToolCalls.firstOrNull() ?: error("审批已处理")
        val key = rawOf(args.optLong("id"))
        if (key != null && key != "t:${pending.toolCallId}") error("审批请求已更新")
        val approved = args.optBoolean("approved")
        val feedback = args.optString("feedback").takeIf { it.isNotBlank() }
        chatService.handleToolApproval(
            conversationId = conv,
            toolCallId = pending.toolCallId,
            approved = approved,
            reason = feedback.orEmpty(),
            answer = if (approved) feedback else null,
        )
    }

    private suspend fun savePrompt(args: JSONObject) {
        val name = args.optString("name").trim()
        require(name.isNotEmpty()) { "名称不能为空" }
        val prompt = args.optString("prompt")
        val template = args.optString("messageTemplate").trim()
            .takeIf { "{{ message }}" in it }
        val rawId = args.optString("id").trim()
        val settings = settingsStore.awaitLoaded()
        if (rawId.isEmpty()) {
            val base = settings.getCurrentAssistant()
            val id = Uuid.random()
            val newAssistant = base.copy(
                id = id,
                name = name,
                systemPrompt = prompt,
                messageTemplate = template ?: "{{ message }}",
                chatModelId = base.chatModelId,
            )
            settingsStore.update { s -> s.copy(assistants = s.assistants + newAssistant) }
        } else {
            val id = runCatching { Uuid.parse(rawId) }.getOrNull() ?: error("助手不存在")
            settingsStore.update { s ->
                s.copy(assistants = s.assistants.map { a ->
                    if (a.id == id) {
                        a.copy(
                            name = name,
                            systemPrompt = prompt,
                            messageTemplate = template ?: a.messageTemplate,
                        )
                    } else {
                        a
                    }
                })
            }
        }
    }

    private suspend fun deletePrompt(args: JSONObject) {
        val id = runCatching { Uuid.parse(args.optString("id")) }.getOrNull() ?: error("助手不存在")
        val settings = settingsStore.awaitLoaded()
        require(id != settings.assistantId) { "不能删除正在使用的助手" }
        require(settings.assistants.size > 1) { "至少要保留一个助手" }
        settingsStore.update { s -> s.copy(assistants = s.assistants.filterNot { it.id == id }) }
    }

    private suspend fun updateCurrentAssistant(transform: (Assistant) -> Assistant) {
        val settings = settingsStore.awaitLoaded()
        val current = settings.getCurrentAssistant()
        settingsStore.update { s ->
            s.copy(assistants = s.assistants.map { if (it.id == current.id) transform(it) else it })
        }
    }

    private suspend fun saveSubAgent(args: JSONObject) {
        val rawId = args.optString("id").trim()
        val builtinIds = SubAgentPresets.all().map { it.id.toString() }.toSet()
        if (rawId in builtinIds) error("内置预设不能修改")
        val name = args.optString("name").trim()
        require(name.isNotEmpty()) { "名称不能为空" }
        val modelInput = args.optString("model").trim()
        val settings = settingsStore.awaitLoaded()
        val modelId = resolveModelId(settings, modelInput)
        val profile = SubAgentProfile(
            id = rawId.takeIf { it.isNotEmpty() }?.let { runCatching { Uuid.parse(it) }.getOrNull() } ?: Uuid.random(),
            name = name,
            description = args.optString("description"),
            modelId = modelId,
            enabled = args.optBoolean("enabled", true),
        )
        settingsStore.update { s ->
            s.copy(subAgents = s.subAgents.filterNot { it.id == profile.id } + profile)
        }
    }

    private suspend fun deleteSubAgent(args: JSONObject) {
        val rawId = args.optString("id")
        if (rawId in SubAgentPresets.all().map { it.id.toString() }) error("内置预设不能删除")
        settingsStore.update { s ->
            s.copy(subAgents = s.subAgents.filterNot { it.id.toString() == rawId })
        }
    }

    private fun resolveModelId(settings: Settings, input: String): Uuid? {
        if (input.isBlank()) return null
        runCatching { Uuid.parse(input) }.getOrNull()?.let { uuid ->
            settings.findModelById(uuid)?.let { return it.id }
        }
        val all = settings.providers.flatMap { it.models }
        return all.firstOrNull { it.displayName == input || it.modelId == input }?.id
    }

    private suspend fun toggleTool(args: JSONObject) {
        val name = args.optString("name")
        val enabled = args.optBoolean("enabled")
        val option = localToolsCatalog(context).firstOrNull { it.name == name }?.option ?: error("未知工具：$name")
        updateCurrentAssistant { assistant ->
            val tools = if (enabled) {
                if (option in assistant.localTools) assistant.localTools else assistant.localTools + option
            } else {
                assistant.localTools - option
            }
            assistant.copy(localTools = tools)
        }
    }

    private suspend fun saveMcp(args: JSONObject) {
        val id = args.optString("id").trim().takeIf { it.isNotEmpty() }
            ?.let { runCatching { Uuid.parse(it) }.getOrNull() } ?: Uuid.random()
        val name = args.optString("name").trim().ifBlank { "MCP" }
        val raw = args.optString("rawJson")
        val parsed = runCatching { JSONObject(raw) }.getOrNull() ?: error("连接配置不是合法 JSON")
        val url = parsed.optString("url").trim()
        require(url.startsWith("http://") || url.startsWith("https://")) { "url 必须是 http(s) 地址" }
        val type = parsed.optString("type", "streamableHttp")
        val settings = settingsStore.awaitLoaded()
        val old = settings.mcpServers.firstOrNull { it.id == id }
        val options = (old?.commonOptions ?: McpCommonOptions()).copy(
            enable = args.optBoolean("enabled", true),
            name = name,
        )
        val server: McpServerConfig = if (type.contains("sse", true) && !type.contains("http", true)) {
            McpServerConfig.SseTransportServer(id = id, commonOptions = options, url = url)
        } else {
            McpServerConfig.StreamableHTTPServer(id = id, commonOptions = options, url = url)
        }
        settingsStore.update { s ->
            s.copy(mcpServers = s.mcpServers.filterNot { it.id == id } + server)
        }
    }

    private data class ToolEntry(
        val option: LocalToolOption,
        val name: String,
        val title: String,
        val desc: String,
    )

    private fun localToolsCatalog(context: Context): List<ToolEntry> {
        data class Spec(val option: LocalToolOption, val name: String, val title: Int, val desc: Int)
        val specs = listOf(
            Spec(
                LocalToolOption.JavascriptEngine,
                "javascript_engine",
                R.string.assistant_page_local_tools_javascript_engine_title,
                R.string.assistant_page_local_tools_javascript_engine_desc
            ),
            Spec(
                LocalToolOption.TimeInfo,
                "time_info",
                R.string.assistant_page_local_tools_time_info_title,
                R.string.assistant_page_local_tools_time_info_desc
            ),
            Spec(
                LocalToolOption.Clipboard,
                "clipboard",
                R.string.assistant_page_local_tools_clipboard_title,
                R.string.assistant_page_local_tools_clipboard_desc
            ),
            Spec(
                LocalToolOption.Tts,
                "tts",
                R.string.assistant_page_local_tools_tts_title,
                R.string.assistant_page_local_tools_tts_desc
            ),
            Spec(
                LocalToolOption.AskUser,
                "ask_user",
                R.string.assistant_page_local_tools_ask_user_title,
                R.string.assistant_page_local_tools_ask_user_desc
            ),
            Spec(
                LocalToolOption.ScreenTime,
                "screen_time",
                R.string.assistant_page_local_tools_screen_time_title,
                R.string.assistant_page_local_tools_screen_time_desc
            ),
            Spec(
                LocalToolOption.Calendar,
                "calendar",
                R.string.assistant_page_local_tools_calendar_title,
                R.string.assistant_page_local_tools_calendar_desc
            ),
            Spec(
                LocalToolOption.ChartDisplay,
                "chart_display",
                R.string.assistant_page_local_tools_chart_display_title,
                R.string.assistant_page_local_tools_chart_display_desc
            ),
            Spec(
                LocalToolOption.Root,
                "root",
                R.string.assistant_page_local_tools_root_shell_title,
                R.string.assistant_page_local_tools_root_shell_desc
            ),
            Spec(
                LocalToolOption.RootPty,
                "root_pty",
                R.string.assistant_page_local_tools_root_pty_title,
                R.string.assistant_page_local_tools_root_pty_desc
            ),
            Spec(
                LocalToolOption.Shizuku,
                "shizuku",
                R.string.assistant_page_local_tools_shizuku_title,
                R.string.assistant_page_local_tools_shizuku_desc
            ),
            Spec(
                LocalToolOption.Termux,
                "termux",
                R.string.assistant_page_local_tools_termux_title,
                R.string.assistant_page_local_tools_termux_desc
            ),
            Spec(
                LocalToolOption.Workflows,
                "workflows",
                R.string.assistant_page_local_tools_workflows_title,
                R.string.assistant_page_local_tools_workflows_desc
            ),
            Spec(
                LocalToolOption.SubAgents,
                "sub_agents",
                R.string.assistant_page_local_tools_sub_agents_title,
                R.string.assistant_page_local_tools_sub_agents_desc
            ),
            Spec(
                LocalToolOption.HistorySearch,
                "history_search",
                R.string.assistant_page_local_tools_history_search_title,
                R.string.assistant_page_local_tools_history_search_desc
            ),
            Spec(
                LocalToolOption.WebFetch,
                "web_fetch",
                R.string.assistant_page_local_tools_web_fetch_title,
                R.string.assistant_page_local_tools_web_fetch_desc
            ),
            Spec(
                LocalToolOption.Browser,
                "browser",
                R.string.assistant_page_local_tools_browser_title,
                R.string.assistant_page_local_tools_browser_desc
            ),
            Spec(
                LocalToolOption.Files,
                "files",
                R.string.assistant_page_local_tools_files_title,
                R.string.assistant_page_local_tools_files_desc
            ),
            Spec(
                LocalToolOption.VirtualScreen,
                "virtual_screen",
                R.string.assistant_page_local_tools_virtual_screen_title,
                R.string.assistant_page_local_tools_virtual_screen_desc
            ),
            Spec(
                LocalToolOption.SkillAuthoring,
                "skill_authoring",
                R.string.assistant_page_local_tools_skill_authoring_title,
                R.string.assistant_page_local_tools_skill_authoring_desc
            ),
            Spec(
                LocalToolOption.PhoneUse,
                "phone_use",
                R.string.assistant_page_local_tools_phone_use_title,
                R.string.assistant_page_local_tools_phone_use_desc
            ),
        )
        return specs.map {
            ToolEntry(it.option, it.name, context.getString(it.title), context.getString(it.desc))
        }
    }
}
