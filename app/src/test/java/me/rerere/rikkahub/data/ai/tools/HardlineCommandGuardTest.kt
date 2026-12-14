package me.rerere.rikkahub.data.ai.tools

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 硬底线的两道防线：工具名到参数位的映射（[HardlineCommandGuard.checkToolParsed]），
 * 以及装配工具表时统一包的 [guardHardline]。
 *
 * 回归点：`root_shell` 曾经不在 SHELL_COMMAND_TOOLS 里，chat 链路也没人调 checkToolParsed，
 * 等于这三条最常用的 shell 入口没有底线。
 */
class HardlineCommandGuardTest {

    private fun blockedInputFor(toolName: String) = when (toolName) {
        "pty_write" -> buildJsonObject { put("data", "rm -rf /") }
        "termux_session_send" -> buildJsonObject { put("input", "rm -rf /") }
        else -> buildJsonObject { put("command", "rm -rf /") }
    }

    @Test
    fun `every shell surface blocks the root filesystem wipe`() {
        val shellSurfaces = listOf(
            "workspace_shell",
            "workspace_run_background",
            "root_shell",
            "shizuku_exec",
            "termux_run_command",
            "termux_session_start",
            "termux_session_send",
            "pty_write",
        )
        for (name in shellSurfaces) {
            assertNotNull(
                "$name 必须拦下 rm -rf /",
                HardlineCommandGuard.checkToolParsed(name, blockedInputFor(name)),
            )
        }
    }

    @Test
    fun `ordinary commands are not blocked`() {
        assertNull(
            HardlineCommandGuard.checkToolParsed(
                "workspace_shell",
                buildJsonObject { put("command", "ls -la /workspace/tmp") },
            )
        )
        // 「echo reboot」不处在命令位，不该被 shutdown/reboot 规则误伤
        assertNull(
            HardlineCommandGuard.checkToolParsed(
                "root_shell",
                buildJsonObject { put("command", "echo reboot") },
            )
        )
    }

    @Test
    fun `guardHardline refuses before the wrapped execute is reached`() = runBlocking {
        var executed = false
        val tool = Tool(
            name = "workspace_shell",
            description = "",
            execute = {
                executed = true
                listOf(UIMessagePart.Text("ran"))
            },
        )

        val parts = guardHardline(tool).execute(blockedInputFor("workspace_shell"))

        assertFalse("被拒的调用不该跑到原 execute", executed)
        val text = (parts.single() as UIMessagePart.Text).text
        assertTrue("应回 hardline_blocked 信封，实际：$text", text.contains(ToolErrors.HARDLINE_BLOCKED))
    }

    @Test
    fun `guardHardline lets safe commands through`() = runBlocking {
        var executed = false
        val tool = Tool(
            name = "workspace_shell",
            description = "",
            execute = {
                executed = true
                listOf(UIMessagePart.Text("ran"))
            },
        )

        val parts = guardHardline(tool).execute(buildJsonObject { put("command", "ls -la") })

        assertTrue(executed)
        assertEquals("ran", (parts.single() as UIMessagePart.Text).text)
    }
}
