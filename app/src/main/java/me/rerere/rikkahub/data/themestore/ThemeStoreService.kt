package me.rerere.rikkahub.data.themestore

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.utils.JsonInstant
import me.rerere.rikkahub.utils.JsonInstantPretty
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * 主题商店的存储与网络层。
 *
 * 目录结构（都在 `filesDir/themes/` 下，跟 Maple Code 保持同一套语义）：
 * ```
 * themes/
 *   sources.json          自定义来源
 *   active.json           当前应用的主题（停用后删掉）
 *   catalog-cache/        目录缓存
 *   downloads/            下载下来的原始包
 *   installed/<key>/      解包后的主题（theme.json + 资源 + install-record.json）
 * ```
 */
class ThemeStoreService(private val context: Context) {

    private val root: File = File(context.filesDir, "themes").apply { mkdirs() }
    private val downloadsDir: File = File(root, "downloads").apply { mkdirs() }
    private val installedDir: File = File(root, "installed").apply { mkdirs() }
    private val cacheDir: File = File(root, "catalog-cache").apply { mkdirs() }
    private val sourcesFile: File = File(root, "sources.json")
    private val activeFile: File = File(root, "active.json")

    private val prefs = context.getSharedPreferences("theme_store", Context.MODE_PRIVATE)
    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    // ---- 来源 ----

    fun customSources(): List<ThemeSource> = readJson(sourcesFile, emptyList<ThemeSource>())

    fun sources(): List<ThemeSource> = BUILTIN_THEME_SOURCES + customSources()

    fun addCustomSource(name: String, url: String): ThemeSource {
        val clean = url.trim()
        require(clean.startsWith("https://", ignoreCase = true)) { "地址必须是有效的 HTTPS 地址" }
        val list = customSources()
        if (list.any { it.primaryUrl.equals(clean, ignoreCase = true) } ||
            BUILTIN_THEME_SOURCES.any { s -> s.urls.any { it.equals(clean, ignoreCase = true) } }
        ) {
            throw IllegalArgumentException("已有同名或同地址的来源")
        }
        val source = ThemeSource(
            id = "custom:${sha256Hex(clean.toByteArray()).take(8)}",
            name = name.trim().ifEmpty { Uri.parse(clean).host ?: clean },
            urls = listOf(clean),
            kind = ThemeSourceKind.CUSTOM,
        )
        writeJson(sourcesFile, list + source)
        return source
    }

    fun removeCustomSource(id: String) {
        writeJson(sourcesFile, customSources().filterNot { it.id == id })
        File(cacheDir, "$id.json").delete()
    }

    // ---- 访问令牌（SukiSU Nova） ----

    var accessToken: String
        get() = prefs.getString("access_token", "").orEmpty()
        set(value) {
            prefs.edit().putString("access_token", value.trim()).apply()
        }

    // ---- 目录 ----

    /** 按镜像顺序拉目录，第一个成功的为准；成功会写缓存。 */
    suspend fun fetchCatalog(source: ThemeSource): List<StoreTheme> = withContext(Dispatchers.IO) {
        var lastError: Exception? = null
        for ((index, url) in source.urls.withIndex()) {
            try {
                val body = try {
                    httpGet(url, source)
                } catch (e: ThemeCatalogParser.CatalogException) {
                    if (e.unauthorized && source.kind == ThemeSourceKind.SUKISU) {
                        accessToken = ""
                        registerSukiDevice(url.substringBeforeLast('/'))
                        httpGet(url, source)
                    } else {
                        throw e
                    }
                }
                val list = ThemeCatalogParser.parse(source, body)
                File(cacheDir, "${source.id}-$index.json").writeText(body)
                return@withContext list
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw lastError ?: ThemeCatalogParser.CatalogException("无法连接服务器")
    }

    /** 读缓存：取最新的一份镜像缓存。 */
    fun cachedCatalog(source: ThemeSource): List<StoreTheme>? {
        val files = source.urls.indices
            .map { File(cacheDir, "${source.id}-$it.json") }
            .filter { it.isFile }
            .sortedByDescending { it.lastModified() }
        for (file in files) {
            runCatching {
                return ThemeCatalogParser.parse(source, file.readText())
            }
        }
        return null
    }

    private fun httpGet(url: String, source: ThemeSource): String {
        val builder = Request.Builder().url(url).header("User-Agent", "RikkaHub-MoMo")
        if (source.kind == ThemeSourceKind.SUKISU) {
            // SukiSU Nova 的目录接口要带这个头（c08：X-Requested-With: SukiSUThemeAdmin）
            builder.header("X-Requested-With", "SukiSUThemeAdmin")
            if (accessToken.isNotEmpty()) builder.header("Authorization", "Bearer $accessToken")
        }
        http.newCall(builder.build()).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (response.code == 401 || response.code == 403) {
                val message = errorMessageOf(body)
                throw ThemeCatalogParser.CatalogException(
                    "设备访问被拒绝（HTTP ${response.code}）" +
                        (message?.takeIf { it.isNotEmpty() }?.let { "：$it" } ?: ""),
                    unauthorized = true,
                )
            }
            if (!response.isSuccessful) {
                throw ThemeCatalogParser.CatalogException("服务器返回错误（HTTP ${response.code}）")
            }
            return body
        }
    }

    /**
     * SukiSU Nova 设备登记（对应 c08.java）：
     * POST `{base}/client/access`，体 `{"name": 设备名}`，头 `X-Requested-With: SukiSUThemeAdmin`；
     * 返回 `{accessToken, expiresAt, refreshToken, refreshExpiresAt}`。
     */
    private fun registerSukiDevice(baseUrl: String) {
        val url = baseUrl.trimEnd('/') + "/client/access"
        val payload = "{\"name\":\"${deviceName()}\"}"
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "RikkaHub-MoMo")
            .header("X-Requested-With", "SukiSUThemeAdmin")
            .header("Cache-Control", "no-store")
            .post(payload.toRequestBody("application/json".toMediaType()))
            .build()
        http.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val message = errorMessageOf(body)
                throw ThemeCatalogParser.CatalogException(
                    "设备访问被拒绝（HTTP ${response.code}）" +
                        (message?.takeIf { it.isNotEmpty() }?.let { "：$it" } ?: "")
                )
            }
            val token = runCatching {
                val obj = JsonInstant.parseToJsonElement(body) as kotlinx.serialization.json.JsonObject
                obj["accessToken"]?.toString()?.trim('"').orEmpty()
            }.getOrNull().orEmpty()
            if (token.isEmpty()) throw ThemeCatalogParser.CatalogException("设备凭据无效")
            accessToken = token
        }
    }

    private fun deviceName(): String = android.os.Build.MODEL?.takeIf { it.isNotBlank() } ?: "RikkaHub MoMo"

    private fun errorMessageOf(body: String): String? = runCatching {
        JsonInstant.parseToJsonElement(body)
            .let { (it as? kotlinx.serialization.json.JsonObject)?.get("error")?.toString()?.trim('"') }
    }.getOrNull()

    // ---- 下载 ----

    /** 依次尝试 downloadUrl 和 mirrors，成功后校验 sha256，落到 downloads/。 */
    suspend fun download(theme: StoreTheme, onProgress: (Float) -> Unit = {}): File = withContext(Dispatchers.IO) {
        val candidates = (listOf(theme.downloadUrl) + theme.downloadMirrors).filter { it.isNotBlank() }.distinct()
        if (candidates.isEmpty()) throw ThemeStoreException("这个主题没有下载地址")
        var last: Exception? = null
        for (url in candidates) {
            try {
                val file = tryDownload(url, theme.key, onProgress)
                if (theme.sha256.isNotBlank()) {
                    val actual = sha256Hex(file.readBytes())
                    if (!actual.equals(theme.sha256, ignoreCase = true)) {
                        file.delete()
                        throw ThemeStoreException("文件校验不一致")
                    }
                }
                val target = File(downloadsDir, "${keyToFileName(theme.key)}.bin")
                file.copyTo(target, overwrite = true)
                file.delete()
                return@withContext target
            } catch (e: Exception) {
                last = e
            }
        }
        throw last ?: ThemeStoreException("下载失败")
    }

    private fun tryDownload(url: String, key: String, onProgress: (Float) -> Unit): File {
        val request = Request.Builder().url(url).header("User-Agent", "RikkaHub-MoMo").build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw ThemeStoreException("服务器返回错误（HTTP ${response.code}）")
            val body = response.body ?: throw ThemeStoreException("服务器返回空内容")
            val total = body.contentLength().takeIf { it > 0 } ?: -1L
            val temp = File(downloadsDir, "${keyToFileName(key)}.part")
            temp.outputStream().use { out ->
                body.byteStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    var readTotal = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        out.write(buffer, 0, read)
                        readTotal += read
                        if (total > 0) onProgress((readTotal.toFloat() / total).coerceIn(0f, 1f))
                        if (readTotal > MAX_PACKAGE_BYTES) {
                            temp.delete()
                            throw ThemeStoreException("主题包超过大小上限")
                        }
                    }
                }
            }
            onProgress(1f)
            return temp
        }
    }

    // ---- 安装 ----

    /** 解包一个已下载的包并按 key 安装。 */
    fun install(theme: StoreTheme, packageFile: File, sha256: String = ""): InstalledTheme {
        val entries = FptCodec.unpack(packageFile.readBytes())
        val manifest = FptCodec.readManifest(entries)
        val dir = installInto(theme.key, entries, manifest)
        val record = ThemeInstallRecord(
            key = theme.key,
            sourceId = theme.sourceId,
            name = manifest.name.ifEmpty { theme.name },
            author = manifest.author.ifEmpty { theme.author },
            version = manifest.version.ifEmpty { theme.version },
            type = manifest.type,
            sha256 = sha256,
            installedAt = System.currentTimeMillis(),
            sourceUrl = theme.downloadUrl,
        )
        writeJson(File(dir, RECORD_FILE), record)
        return InstalledTheme(theme.key, dir, manifest, entries.keys.toList(), dirSize(dir), record)
    }

    /** 从本地文件 / 下载到的字节导入一个主题包（.fpt / .sukisu / .zip）。 */
    fun importPackage(bytes: ByteArray, fileName: String = "local"): InstalledTheme {
        val entries = FptCodec.unpack(bytes)
        val manifest = FptCodec.readManifest(entries)
        val hash = sha256Hex(bytes)
        val key = "local:${hash.take(12)}"
        val dir = installInto(key, entries, manifest)
        val record = ThemeInstallRecord(
            key = key,
            sourceId = "local",
            name = manifest.name.ifEmpty { fileName },
            author = manifest.author,
            version = manifest.version,
            type = manifest.type,
            sha256 = hash,
            installedAt = System.currentTimeMillis(),
        )
        writeJson(File(dir, RECORD_FILE), record)
        return InstalledTheme(key, dir, manifest, entries.keys.toList(), dirSize(dir), record)
    }

    private fun installInto(key: String, entries: Map<String, ByteArray>, manifest: ThemeManifest): File {
        val dir = File(installedDir, keyToFileName(key))
        if (dir.exists()) dir.deleteRecursively()
        dir.mkdirs()
        entries.forEach { (name, bytes) -> File(dir, name).writeBytes(bytes) }
        writeJson(File(dir, MANIFEST_SNAPSHOT), manifest)
        return dir
    }

    fun installedThemes(): List<InstalledTheme> {
        val dirs = installedDir.listFiles { file -> file.isDirectory } ?: return emptyList()
        return dirs.mapNotNull { dir ->
            runCatching {
                val record = readJsonOrNull<ThemeInstallRecord>(File(dir, RECORD_FILE))
                val manifestFile = File(dir, "theme.json")
                if (!manifestFile.isFile) return@mapNotNull null
                val manifest = readJsonOrNull<ThemeManifest>(manifestFile)
                    ?: FptCodec.readManifest(mapOf("theme.json" to manifestFile.readBytes()))
                val files = dir.listFiles()?.filter { it.isFile }?.map { it.name }.orEmpty()
                InstalledTheme(
                    key = record?.key ?: dir.name,
                    dir = dir,
                    manifest = manifest,
                    files = files,
                    sizeBytes = dirSize(dir),
                    record = record ?: ThemeInstallRecord(key = dir.name, name = manifest.name),
                )
            }.getOrNull()
        }.sortedByDescending { it.record.installedAt }
    }

    fun deleteInstalled(key: String) {
        File(installedDir, keyToFileName(key)).deleteRecursively()
        File(downloadsDir, "${keyToFileName(key)}.bin").delete()
    }

    // ---- 当前生效 ----

    fun activeTheme(): ActiveThemeRecord? = readJsonOrNull(activeFile)

    fun setActive(record: ActiveThemeRecord?) {
        if (record == null) {
            activeFile.delete()
        } else {
            writeJson(activeFile, record)
        }
    }

    // ---- 小工具 ----

    private inline fun <reified T> readJson(file: File, default: T): T {
        if (!file.isFile) return default
        return try {
            JsonInstant.decodeFromString(file.readText())
        } catch (e: Exception) {
            default
        }
    }

    private inline fun <reified T> readJsonOrNull(file: File): T? {
        if (!file.isFile) return null
        return try {
            JsonInstant.decodeFromString<T>(file.readText())
        } catch (e: Exception) {
            null
        }
    }

    private inline fun <reified T> writeJson(file: File, value: T) {
        runCatching {
            file.writeText(JsonInstantPretty.encodeToString(value))
        }
    }

    companion object {
        const val RECORD_FILE = "install-record.json"
        private const val MANIFEST_SNAPSHOT = "manifest-snapshot.json"
        private const val MAX_PACKAGE_BYTES = 1L shl 30

        fun keyToFileName(key: String): String =
            key.map { ch -> if (ch.isLetterOrDigit() || ch == '.' || ch == '-') ch else '_' }.joinToString("")

        fun dirSize(dir: File): Long = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

        fun sha256Hex(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}

class ThemeStoreException(message: String) : Exception(message)
