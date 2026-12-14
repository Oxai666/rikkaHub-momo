package me.rerere.rikkahub.ui.pages.setting

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.getCurrentAssistant
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.workspace.WorkspaceStorageArea
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

data class ApkToolsUiState(
    val workspaceId: String? = null,
    val workspaceName: String = "",
    val installed: Boolean = false,
    val busy: Boolean = false,
    val progress: Float = 0f,
    val message: String? = null,
    val log: String = "",
)

/**
 * APK 分析工具链（jadx / apktool / APKEditor / smali / baksmali / cstool / file_editor）的安装。
 *
 * 5 个官方 artifact 在 Kotlin 侧下载并校验 sha256，连同两个 py 与 install.sh 一起
 * 传进 rootfs 的 `/tmp/apk-tools`，再跑 `sh /tmp/apk-tools/install.sh` 铺到
 * `/opt/eta/apk-analysis/current` 并建 `/usr/local/bin` 软链。
 */
class ApkToolsVM(
    private val context: Context,
    private val settingsStore: SettingsStore,
    private val workspaceRepository: WorkspaceRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(ApkToolsUiState())
    val state: StateFlow<ApkToolsUiState> = _state.asStateFlow()

    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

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
                    it.copy(workspaceId = null, workspaceName = "", installed = false)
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
                    command = "test -f /.eta-apk-analysis-ready && echo APK_TOOLS_INSTALLED || echo APK_TOOLS_MISSING",
                    timeoutMillis = 20000,
                )
            }.getOrNull()?.let { it.stdout + it.stderr }.orEmpty()
            _state.update { it.copy(installed = out.contains("APK_TOOLS_INSTALLED"), log = out.takeLast(2000)) }
        }
    }

    fun install() {
        val id = _state.value.workspaceId ?: return
        if (_state.value.busy) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true, progress = 0f, message = null) }
            runCatching {
                val cacheDir = File(context.cacheDir, "apk-tools").apply {
                    deleteRecursively()
                    mkdirs()
                }
                var doneBytes = 0L
                val totalBytes = ARTIFACTS.sumOf { it.sizeBytes }
                for (artifact in ARTIFACTS) {
                    val file = File(cacheDir, artifact.fileName)
                    withContext(Dispatchers.IO) {
                        download(artifact, file) { bytes ->
                            val p = (doneBytes + bytes).toFloat() / totalBytes
                            _state.update { it.copy(progress = p.coerceIn(0f, 1f)) }
                        }
                    }
                    val actual = sha256Of(file)
                    if (!actual.equals(artifact.sha256, ignoreCase = true)) {
                        throw IllegalStateException("${artifact.fileName} 校验失败")
                    }
                    withContext(Dispatchers.IO) {
                        file.inputStream().use { input ->
                            workspaceRepository.importFile(
                                id = id,
                                area = WorkspaceStorageArea.LINUX,
                                destinationPath = REMOTE_DIR,
                                fileName = artifact.fileName,
                                inputStream = input,
                            )
                        }
                    }
                    doneBytes += artifact.sizeBytes
                    _state.update { it.copy(progress = (doneBytes.toFloat() / totalBytes).coerceIn(0f, 1f)) }
                }
                for (name in ASSET_FILES) {
                    withContext(Dispatchers.IO) {
                        context.assets.open("apk-tools/$name").use { input ->
                            workspaceRepository.importFile(
                                id = id,
                                area = WorkspaceStorageArea.LINUX,
                                destinationPath = REMOTE_DIR,
                                fileName = name,
                                inputStream = input,
                            )
                        }
                    }
                }
                val result = workspaceRepository.executeCommand(
                    id = id,
                    command = "sh $REMOTE_DIR/install.sh",
                    timeoutMillis = 900_000,
                )
                if (!result.stdout.contains("APK_TOOLS_READY")) {
                    throw IllegalStateException(
                        "安装失败：" + (result.stderr.ifBlank { result.stdout }).take(400)
                    )
                }
                _state.update { it.copy(message = "APK 分析工具链已安装", log = result.stdout.takeLast(2000)) }
            }.onFailure { e ->
                _state.update { it.copy(message = "安装失败：" + (e.message ?: e.javaClass.simpleName)) }
            }
            _state.update { it.copy(busy = false) }
            probe()
        }
    }

    fun uninstall() {
        val id = _state.value.workspaceId ?: return
        if (_state.value.busy) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true, message = null) }
            runCatching {
                workspaceRepository.executeCommand(
                    id = id,
                    command = "rm -rf /opt/eta/apk-analysis /.eta-apk-analysis-ready " +
                        "/usr/local/bin/java /usr/local/bin/jadx /usr/local/bin/apktool " +
                        "/usr/local/bin/apkeditor /usr/local/bin/smali /usr/local/bin/baksmali " +
                        "/usr/local/bin/cstool /usr/local/bin/file_editor && echo APK_TOOLS_REMOVED",
                    timeoutMillis = 60000,
                )
            }.onSuccess { _state.update { it.copy(message = "已卸载") } }
                .onFailure { e -> _state.update { it.copy(message = "卸载失败：" + (e.message ?: "")) } }
            _state.update { it.copy(busy = false) }
            probe()
        }
    }

    fun consumeMessage() = _state.update { it.copy(message = null) }

    private fun sha256Of(file: File): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun download(artifact: Artifact, target: File, onProgress: (Long) -> Unit) {
        val request = Request.Builder().url(artifact.url).header("User-Agent", "RikkaHub-MoMo").build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IllegalStateException("${artifact.fileName} 下载失败 HTTP ${response.code}")
            val body = response.body ?: throw IllegalStateException("${artifact.fileName} 空响应")
            body.byteStream().use { input ->
                target.outputStream().use { out ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        out.write(buffer, 0, read)
                        total += read
                        onProgress(total)
                    }
                }
            }
        }
    }

    private data class Artifact(
        val fileName: String,
        val url: String,
        val sha256: String,
        val sizeBytes: Long,
    )

    companion object {
        private const val REMOTE_DIR = "/tmp/apk-tools"
        private val ASSET_FILES = listOf("cstool.py", "file_editor.py", "install.sh")

        private val ARTIFACTS = listOf(
            Artifact(
                fileName = "jadx-1.5.6.zip",
                url = "https://github.com/skylot/jadx/releases/download/v1.5.6/jadx-1.5.6.zip",
                sha256 = "545ea2be9c242511bc145755cf4bda2485ade42966e096f8b4d3da2a230e8974",
                sizeBytes = 72646741,
            ),
            Artifact(
                fileName = "apktool_3.0.3.jar",
                url = "https://github.com/iBotPeaches/Apktool/releases/download/v3.0.3/apktool_3.0.3.jar",
                sha256 = "dbf930b076c6b9be08d57c449cacefc3bdd6b71ebd59b3066fc0e1f5b14f9423",
                sizeBytes = 15478013,
            ),
            Artifact(
                fileName = "APKEditor-1.4.9.jar",
                url = "https://github.com/REAndroid/APKEditor/releases/download/V1.4.9/APKEditor-1.4.9.jar",
                sha256 = "a9cd40df818845456be6d696de6110c89edf4b0a0580cb83438ed6b25a366e67",
                sizeBytes = 7733037,
            ),
            Artifact(
                fileName = "smali-3.0.10-fat-release.jar",
                url = "https://github.com/baksmali/smali/releases/download/3.0.10/smali-3.0.10-fat-release.jar",
                sha256 = "32fa0e88a6c397b3922201adf5f3e534fbaed5a663c71d0c558c3ddce0af844a",
                sizeBytes = 5384623,
            ),
            Artifact(
                fileName = "baksmali-3.0.10-fat-release.jar",
                url = "https://github.com/baksmali/smali/releases/download/3.0.10/baksmali-3.0.10-fat-release.jar",
                sha256 = "37ae4a41a8886e15c20b8362fa4250f96bbdb55e1a608199ad8b5dff068b588f",
                sizeBytes = 4447943,
            ),
        )
    }
}
