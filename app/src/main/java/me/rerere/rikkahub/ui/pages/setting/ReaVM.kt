package me.rerere.rikkahub.ui.pages.setting

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.getCurrentAssistant
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.workspace.WorkspaceBackgroundCommand
import me.rerere.workspace.WorkspaceStorageArea
import java.io.InputStream

data class ReaUiState(
    val workspaceId: String? = null,
    val workspaceName: String = "",
    val installed: Boolean = false,
    val running: Boolean = false,
    val busy: Boolean = false,
    val message: String? = null,
    val log: String = "",
)

/**
 * REA 便携包（`rea-portable-6.10.1.tar.xz`）的安装与启停。
 *
 * 装进当前助手绑定工作区的 rootfs：`/opt/rea/rea-portable/`，
 * 启动就是跑包里的 `start.sh`（听 127.0.0.1:8788 的 streamable HTTP MCP）。
 */
class ReaVM(
    private val settingsStore: SettingsStore,
    private val workspaceRepository: WorkspaceRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(ReaUiState())
    val state: StateFlow<ReaUiState> = _state.asStateFlow()
    private var handle: WorkspaceBackgroundCommand? = null

    init {
        refresh()
    }

    private fun currentWorkspaceId(): String? =
        settingsStore.settingsFlow.value.getCurrentAssistant().workspaceId?.toString()

    fun refresh() {
        viewModelScope.launch {
            val id = currentWorkspaceId()
            if (id == null) {
                _state.update {
                    it.copy(workspaceId = null, workspaceName = "", installed = false, running = false)
                }
                return@launch
            }
            val workspace = workspaceRepository.getById(id)
            _state.update { it.copy(workspaceId = id, workspaceName = workspace?.name.orEmpty()) }
            probe()
        }
    }

    fun probe() {
        val id = _state.value.workspaceId ?: return
        viewModelScope.launch {
            val out = runCatching {
                workspaceRepository.executeCommand(
                    id = id,
                    command = INSTALLED_PROBE + "; " + RUNNING_PROBE,
                    timeoutMillis = 20000,
                )
            }.getOrNull()?.let { it.stdout + it.stderr }.orEmpty()
            _state.update {
                it.copy(
                    installed = out.contains(MARK_INSTALLED),
                    running = out.contains(MARK_RUNNING),
                    log = out.takeLast(2000),
                )
            }
        }
    }

    /** 导入 rea-portable tar.xz：写进 rootfs /opt/rea 再解压。 */
    fun importBundle(open: () -> InputStream) {
        val id = _state.value.workspaceId ?: return
        if (_state.value.busy) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true, message = null) }
            runCatching {
                withContext(Dispatchers.IO) {
                    open().use { stream ->
                        workspaceRepository.importFile(
                            id = id,
                            area = WorkspaceStorageArea.LINUX,
                            destinationPath = "/opt/rea",
                            fileName = BUNDLE_NAME,
                            inputStream = stream,
                        )
                    }
                }
                workspaceRepository.executeCommand(
                    id = id,
                    command = "cd /opt/rea && tar -xJf $BUNDLE_NAME && chmod +x rea-portable/start.sh && echo REA_READY",
                    timeoutMillis = 300_000,
                )
            }.onSuccess { result ->
                if (result.stdout.contains("REA_READY")) {
                    _state.update { it.copy(message = "便携包已解压到 /opt/rea/rea-portable") }
                } else {
                    _state.update {
                        it.copy(message = "解压失败：" + (result.stderr.ifBlank { result.stdout }).take(300))
                    }
                }
            }.onFailure { e ->
                _state.update { it.copy(message = "导入失败：" + (e.message ?: e.javaClass.simpleName)) }
            }
            _state.update { it.copy(busy = false) }
            probe()
        }
    }

    /** 后台起 `start.sh`（streamable HTTP MCP，127.0.0.1:8788）。 */
    fun start() {
        val id = _state.value.workspaceId ?: return
        if (_state.value.busy) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true, message = null) }
            runCatching {
                handle = workspaceRepository.startBackgroundCommand(
                    id = id,
                    command = "cd /opt/rea/rea-portable && bash start.sh",
                    cwd = "/",
                    taskId = "rea-mcp",
                )
            }.onFailure { e ->
                _state.update { it.copy(message = "启动失败：" + (e.message ?: e.javaClass.simpleName)) }
            }
            delay(8000)
            probe()
            _state.update { it.copy(busy = false) }
        }
    }

    /** 停掉 REA（关 handle + pkill 兜底）。 */
    fun stop() {
        val id = _state.value.workspaceId ?: return
        viewModelScope.launch {
            _state.update { it.copy(busy = true, message = null) }
            withContext(Dispatchers.IO) {
                runCatching { handle?.kill() }
            }
            handle = null
            runCatching {
                workspaceRepository.executeCommand(
                    id = id,
                    command = "pkill -f 'rea.mjs mcp' || true",
                    timeoutMillis = 15000,
                )
            }
            delay(1000)
            probe()
            _state.update { it.copy(busy = false) }
        }
    }

    fun consumeMessage() = _state.update { it.copy(message = null) }

    companion object {
        const val BUNDLE_NAME = "rea-portable-6.10.1.tar.xz"
        private const val MARK_INSTALLED = "REA_INSTALLED"
        private const val MARK_RUNNING = "REA_OPEN"
        private const val INSTALLED_PROBE =
            "test -f /opt/rea/rea-portable/start.sh && echo $MARK_INSTALLED || echo REA_MISSING"
        private const val RUNNING_PROBE =
            "(timeout 2 bash -c '</dev/tcp/127.0.0.1/8788' 2>/dev/null && echo $MARK_RUNNING) || echo REA_CLOSED"
    }
}
