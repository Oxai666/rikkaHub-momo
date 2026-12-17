package me.rerere.rikkahub.data.sync

import java.io.DataInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.CipherOutputStream
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * 备份包的密码加密。
 *
 * 备份里现在要带 API key / OAuth token / 访问密码这些凭据（[me.rerere.rikkahub.data.datastore.Settings]
 * 里的明文），所以整包用密码加密后再落盘 / 上传：
 *
 * ```
 * [MAGIC 4B "RKBK"][版本 1B = 1][salt 16B][iv 12B][AES-256-GCM 密文（含 16B tag）]
 * ```
 *
 *  - 密钥：PBKDF2WithHmacSHA256(password, salt, 200000 次) → 256 bit
 *  - 加密：AES/GCM/NoPadding，12 字节随机 iv，128 bit tag
 *  - 打开时先看 MAGIC：没有 MAGIC 的是老的明文 zip 备份，仍按老路恢复（不需要密码）
 *  - 密码不对 → GCM 校验失败（AEADBadTagException），报 [WrongBackupPasswordException]
 */
object BackupCrypto {

    private val MAGIC = byteArrayOf(0x52, 0x4B, 0x42, 0x4B) // "RKBK"
    private const val VERSION: Byte = 1
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128
    private const val ITERATIONS = 200_000
    private const val KEY_BITS = 256

    /** 密码不对 / 备份被改过 */
    class WrongBackupPasswordException : IllegalArgumentException("wrong backup password")

    /** 算上 MAGIC + 版本 + salt + iv 的头长度 */
    private const val HEADER_BYTES = 4 + 1 + SALT_BYTES + IV_BYTES

    /** 这个文件是不是密码加密过的备份（老的明文 zip 没有这个头） */
    fun isEncrypted(file: File): Boolean {
        if (file.length() < HEADER_BYTES) return false
        val head = ByteArray(4)
        DataInputStream(FileInputStream(file)).use { it.readFully(head) }
        return head.contentEquals(MAGIC)
    }

    fun encrypt(zipFile: File, out: File, password: CharArray) {
        require(password.isNotEmpty()) { "backup password must not be empty" }
        val random = SecureRandom()
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val iv = ByteArray(IV_BYTES).also(random::nextBytes)
        val key = deriveKey(password, salt)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, iv))
        }
        FileOutputStream(out).use { fos ->
            fos.write(MAGIC)
            fos.write(VERSION.toInt())
            fos.write(salt)
            fos.write(iv)
            fos.flush()
            CipherOutputStream(fos, cipher).use { cos ->
                FileInputStream(zipFile).use { input -> input.copyTo(cos) }
            }
        }
    }

    /** 解密到 [out]。密码不对或文件被改过抛 [WrongBackupPasswordException] */
    fun decrypt(input: File, out: File, password: CharArray) {
        require(password.isNotEmpty()) { "backup password must not be empty" }
        val stream = DataInputStream(FileInputStream(input))
        stream.use { dis ->
            val magic = ByteArray(4).also(dis::readFully)
            if (!magic.contentEquals(MAGIC)) throw IllegalArgumentException("not an encrypted backup")
            val version = dis.readByte()
            require(version == VERSION) { "unsupported backup format version: $version" }
            val salt = ByteArray(SALT_BYTES).also(dis::readFully)
            val iv = ByteArray(IV_BYTES).also(dis::readFully)
            val key = deriveKey(password, salt)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, iv))
            }
            try {
                CipherInputStream(dis, cipher).use { cis ->
                    FileOutputStream(out).use { fos -> cis.copyTo(fos) }
                }
            } catch (e: Exception) {
                // GCM 校验失败在流关闭/读到末尾时才抛，统一当密码不对
                out.delete()
                throw WrongBackupPasswordException().also { it.initCause(e) }
            }
        }
    }

    private fun deriveKey(password: CharArray, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(password, salt, ITERATIONS, KEY_BITS)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }
}
