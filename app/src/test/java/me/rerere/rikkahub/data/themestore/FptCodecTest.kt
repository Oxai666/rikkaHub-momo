package me.rerere.rikkahub.data.themestore

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class FptCodecTest {
    private val manifest = """{"meta_name":"T","customColor":"indigo","isBackgroundEnabled":true}""".toByteArray()

    private fun zipOf(vararg pairs: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            pairs.forEach { (name, bytes) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    @Test
    fun `fpt round trip`() {
        val plain = zipOf("theme.json" to manifest, "background.jpg" to ByteArray(32) { 1 })
        val iv = ByteArray(16) { it.toByte() }
        val fpt = FptCodec.encrypt(plain, iv)

        val entries = FptCodec.unpack(fpt)

        assertEquals(setOf("theme.json", "background.jpg"), entries.keys)
        val parsed = FptCodec.readManifest(entries)
        assertEquals("T", parsed.name)
        assertEquals("indigo", parsed.customColor)
        assertTrue(parsed.backgroundEnabled)
    }

    @Test
    fun `plain zip also accepted`() {
        val plain = zipOf("theme.json" to manifest)
        assertEquals(setOf("theme.json"), FptCodec.unpack(plain).keys)
    }

    @Test(expected = FptCodec.ThemePackageException::class)
    fun `nested path rejected`() {
        val bad = zipOf("theme.json" to manifest, "sub/background.jpg" to byteArrayOf(1))
        FptCodec.unpack(bad)
    }

    @Test(expected = FptCodec.ThemePackageException::class)
    fun `missing theme json rejected`() {
        FptCodec.unpack(zipOf("background.jpg" to byteArrayOf(1)))
    }

    @Test(expected = FptCodec.ThemePackageException::class)
    fun `garbage rejected`() {
        FptCodec.unpack(ByteArray(100) { 7 })
    }
}
