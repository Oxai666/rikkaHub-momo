package me.rerere.rikkahub.data.themestore

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * `.fpt` 容器（FinaSU / FolkPatch 主题包）的解码。
 *
 * 格式：`[16 字节 IV][AES-CBC/PKCS5 密文]`，明文是一个**平铺**的 ZIP（不允许目录），
 * 里面必须有 `theme.json`，外加 `background.jpg`、`font.ttf` 这类资源。
 * 密钥是固定字符串的 SHA-256 —— 只防普通解压工具，不是签名。
 */
object FptCodec {
    private const val SECRET = "FolkPatchThemeSecretKey2025"
    private const val IV_LENGTH = 16

    /** 容器限制：条目数、总解密后大小、theme.json 大小。 */
    const val MAX_ENTRIES = 128
    const val MAX_TOTAL_BYTES: Long = 1073741824L // 1 GiB
    const val MAX_MANIFEST_BYTES: Long = 1048576L // 1 MiB

    class ThemePackageException(message: String) : Exception(message)

    private val key: ByteArray by lazy {
        MessageDigest.getInstance("SHA-256").digest(SECRET.toByteArray(Charsets.UTF_8))
    }

    fun encrypt(plainZip: ByteArray, iv: ByteArray): ByteArray {
        require(iv.size == IV_LENGTH) { "IV 必须是 16 字节" }
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(key, "AES"),
            IvParameterSpec(iv),
        )
        return iv + cipher.doFinal(plainZip)
    }

    fun decrypt(data: ByteArray): ByteArray {
        if (data.size <= IV_LENGTH) throw ThemePackageException("主题包太短")
        return try {
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec(key, "AES"),
                IvParameterSpec(data, 0, IV_LENGTH),
            )
            cipher.doFinal(data, IV_LENGTH, data.size - IV_LENGTH)
        } catch (e: Exception) {
            throw ThemePackageException("主题包解密失败：${e.message ?: e.javaClass.simpleName}")
        }
    }

    private fun isZip(bytes: ByteArray): Boolean =
        bytes.size >= 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()

    /**
     * 把主题包字节解成「文件名 → 内容」。
     *
     * 先按 `.fpt` 解密再读 ZIP；不是 fpt 的话直接当 ZIP 读（SukiSU 的 `.sukisu` 是普通 zip）。
     */
    fun unpack(data: ByteArray): Map<String, ByteArray> {
        if (isZip(data)) return readZip(data)
        return readZip(decrypt(data))
    }

    fun readZip(zipBytes: ByteArray): Map<String, ByteArray> {
        val result = LinkedHashMap<String, ByteArray>()
        var total = 0L
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                val name = entry.name
                if (entry.isDirectory) continue
                validateName(name, result.keys)
                if (result.size >= MAX_ENTRIES) throw ThemePackageException("主题包条目过多（上限 $MAX_ENTRIES）")
                val content = zis.readBytes()
                if (content.isEmpty()) throw ThemePackageException("主题包里有空文件：$name")
                total += content.size
                if (total > MAX_TOTAL_BYTES) throw ThemePackageException("主题包解压后超过 1 GiB")
                result[name] = content
            }
        }
        if (result.isEmpty()) throw ThemePackageException("主题包是空的")
        if ("theme.json" !in result) throw ThemePackageException("主题包缺少 theme.json")
        val manifest = result.getValue("theme.json")
        if (manifest.size > MAX_MANIFEST_BYTES) throw ThemePackageException("theme.json 太大")
        return result
    }

    private fun validateName(name: String, seen: Set<String>) {
        if (name.isEmpty()) throw ThemePackageException("主题包里有空文件名")
        if ('/' in name || '\\' in name || '\u0000' in name) {
            throw ThemePackageException("主题包条目必须是平铺文件：$name")
        }
        if (name == "." || name == ".." || name == "original.json" || name == "applied.json") {
            throw ThemePackageException("主题包含非法文件名：$name")
        }
        if (name in seen) throw ThemePackageException("主题包条目不唯一：$name")
    }

    fun readManifest(entries: Map<String, ByteArray>): ThemeManifest {
        val bytes = entries["theme.json"] ?: throw ThemePackageException("主题包缺少 theme.json")
        return try {
            me.rerere.rikkahub.utils.JsonInstant.decodeFromString(
                ThemeManifest.serializer(),
                bytes.toString(Charsets.UTF_8).removePrefix("\uFEFF"),
            )
        } catch (e: Exception) {
            throw ThemePackageException("theme.json 解析失败：${e.message ?: e.javaClass.simpleName}")
        }
    }

    fun bytesOf(entries: Map<String, ByteArray>, name: String): ByteArray? = entries[name]
    fun toByteArray(entries: Map<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        val zip = java.util.zip.ZipOutputStream(out)
        entries.forEach { (name, bytes) ->
            zip.putNextEntry(java.util.zip.ZipEntry(name))
            zip.write(bytes)
            zip.closeEntry()
        }
        zip.close()
        return out.toByteArray()
    }
}
