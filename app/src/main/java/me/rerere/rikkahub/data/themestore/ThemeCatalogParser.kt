package me.rerere.rikkahub.data.themestore

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * 主题目录解析。
 *
 * - FinaSU（folk.mysqil.com/api/themes）：直接是一个数组
 *   `{id, name, author, version, description, download_url, download_mirrors, download_sha256, preview_url, source, type}`
 * - SukiSU Nova（catalog.json）：`{schema, maintenance, themes: [...]}` 对象，需要访问令牌
 */
object ThemeCatalogParser {
    class CatalogException(message: String, val unauthorized: Boolean = false) : Exception(message)

    private val lenient = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    fun parse(source: ThemeSource, body: String): List<StoreTheme> {
        val text = body.removePrefix("\uFEFF").trim()
        if (text.isEmpty()) throw CatalogException("目录是空的")
        val element = try {
            lenient.parseToJsonElement(text)
        } catch (e: Exception) {
            throw CatalogException("目录格式无法识别：${e.message ?: e.javaClass.simpleName}")
        }
        return when {
            element is JsonArray -> parseEntries(source, element)
            element is JsonObject && "themes" in element -> parseSukisu(source, element)
            element is JsonObject && "message" in element && element["themes"] == null ->
                throw CatalogException(element.str("message").ifEmpty { "来源正在维护" })
            else -> throw CatalogException("目录格式无法识别")
        }
    }

    private fun parseEntries(source: ThemeSource, array: JsonArray): List<StoreTheme> {
        val list = array.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            parseEntry(source, obj)
        }
        if (list.isEmpty()) throw CatalogException("这个来源目前没有主题")
        return list
    }

    private fun parseEntry(source: ThemeSource, obj: JsonObject): StoreTheme? {
        val id = obj.str("id", "package", "slug")
        val name = obj.str("name", "title")
        if (name.isEmpty() && id.isEmpty()) return null
        val download = obj.str("download_url", "downloadUrl", "url")
        val mirrors = obj.strList("download_mirrors", "downloadMirrors", "mirrors")
        val sha = obj.str("download_sha256", "sha256", "hash")
        return StoreTheme(
            key = keyOf(source.id, id.ifEmpty { name }),
            sourceId = source.id,
            id = id.ifEmpty { name },
            name = name.ifEmpty { id },
            author = obj.str("author"),
            version = obj.str("version"),
            description = obj.str("description", "summary"),
            tags = obj.strList("tags"),
            type = obj.str("type").ifEmpty { "phone" },
            sizeBytes = obj.long("size", "sizeBytes", "packageSize"),
            downloadUrl = download,
            downloadMirrors = mirrors,
            sha256 = sha,
            previewUrl = obj.str("preview_url", "previewUrl", "preview", "previewPath"),
            screenshots = obj.strList("screenshots", "screenshotPaths"),
            license = obj.str("license"),
            changelog = obj.str("changelog"),
            updatedAt = obj.str("updatedAt", "updated_at"),
        ).takeIf { it.downloadUrl.isNotEmpty() || it.downloadMirrors.isNotEmpty() }
    }

    private fun parseSukisu(source: ThemeSource, root: JsonObject): List<StoreTheme> {
        if (root.boolOrNull("maintenance") == true) {
            throw CatalogException("来源正在维护")
        }
        val themes = root["themes"] as? JsonArray ?: throw CatalogException("目录格式无法识别")
        val list = themes.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            parseEntry(source, obj)
        }
        if (list.isEmpty()) throw CatalogException("这个来源目前没有主题")
        return list
    }

    fun keyOf(sourceId: String, id: String): String = "$sourceId:$id"

    // ---- JSON 辅助 ----

    private fun JsonObject.at(vararg keys: String): JsonElement? =
        keys.firstNotNullOfOrNull { this[it] }

    private fun JsonObject.str(vararg keys: String): String = at(*keys).asString()

    private fun JsonObject.long(vararg keys: String): Long =
        at(*keys).asString().toLongOrNull() ?: (at(*keys) as? JsonPrimitive)?.contentOrNullLong() ?: 0L

    private fun JsonObject.strList(vararg keys: String): List<String> {
        val element = at(*keys) ?: return emptyList()
        return when (element) {
            is JsonArray -> element.mapNotNull { item -> item.asString().takeIf { it.isNotEmpty() } }
            is JsonPrimitive -> element.asString().split(',').map { it.trim() }.filter { it.isNotEmpty() }
            else -> emptyList()
        }
    }

    private fun JsonObject.boolOrNull(key: String): Boolean? = when (this[key]?.asString()?.lowercase()) {
        "true" -> true
        "false" -> false
        else -> null
    }

    private fun JsonElement?.asString(): String = when (this) {
        null -> ""
        is JsonPrimitive -> content
        is JsonArray -> joinToString(",") { it.asString() }
        is JsonObject -> ""
    }

    private fun JsonPrimitive.contentOrNullLong(): Long? = content.toLongOrNull()
}
