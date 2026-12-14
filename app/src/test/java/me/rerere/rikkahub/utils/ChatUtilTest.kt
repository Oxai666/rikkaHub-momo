package me.rerere.rikkahub.utils

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatUtilTest {
    @Test
    fun `all file types can be attached`() {
        // isAllowedFileType 现在恒为 true（选文件不再限制类型，见 ChatUtil.kt 的注释）
        assertTrue(isAllowedFileType("camera-config.agc", "application/octet-stream"))
        assertTrue(isAllowedFileType("CAMERA-CONFIG.AGC", "application/octet-stream"))
        assertTrue(isAllowedFileType("archive.unknown", "application/octet-stream"))
    }

    @Test
    fun `binaries and archives are not inlined into the prompt`() {
        // 「能不能读进上下文」由 isInlineReadableFile 判定
        assertFalse(isInlineReadableFile("archive.zip", "application/zip"))
        assertFalse(isInlineReadableFile("dump.bin", "application/octet-stream"))
        assertTrue(isInlineReadableFile("notes.md", "text/markdown"))
    }
}
