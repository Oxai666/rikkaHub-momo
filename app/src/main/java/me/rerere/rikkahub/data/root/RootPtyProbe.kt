package me.rerere.rikkahub.data.root

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.termux.terminal.RootPtyTransport
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import me.rerere.rikkahub.service.RootPtyForegroundService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * S0 smoke test for the root PTY: open one headless terminal, show its visible screen, then close
 * it. This deliberately does not register a session or expose a tool yet; it verifies the
 * transport, su template, TERM and the screen snapshot API on a real device first.
 */
object RootPtyProbe {
    private const val TAG = "RootPtyProbe"
    private const val COLS = 80
    private const val ROWS = 24
    private const val MAX_OUTPUT_CHARS = 8 * 1024

    suspend fun run(context: Context, timeoutMs: Long = 15_000): String = withContext(Dispatchers.Main.immediate) {
        val invocation = RootShell.ptyInvocation()
            ?: return@withContext "su not found: ${RootPreferences.suCommand()}"
        val client = ProbeClient()
        val transport = RootPtyTransport(
            invocation.shellPath,
            "/",
            invocation.args,
            buildEnv(),
        )
        val session = TerminalSession(transport, 2_000, client)
        val serviceSessionId = "probe-${System.currentTimeMillis()}"
        RootPtyForegroundService.acquire(context, serviceSessionId, "root probe")
        val startedAt = SystemClock.elapsedRealtime()
        var finalScreen = ""
        var exit = "running"
        try {
            session.updateSize(COLS, ROWS)
            var screen = ""
            while (SystemClock.elapsedRealtime() - startedAt < timeoutMs && session.isRunning) {
                delay(100)
                screen = snapshot(session)
                // su may print a prompt or the shell may already be ready. Any visible line is
                // enough for the smoke test; the caller sees the actual screen below.
                if (screen.isNotBlank()) break
                if (client.finished) break
            }
            // 首屏出现后送一条 id，确认拿到的确实是 uid=0 的交互式 shell。
            val idCommand = "id\n".toByteArray(Charsets.UTF_8)
            session.write(idCommand, 0, idCommand.size)
            delay(700)
            finalScreen = snapshot(session).ifBlank { screen }
        } finally {
            val pid = transport.pid
            session.finishIfRunning()
            // App 进程通常没有权限 SIGKILL root 子进程；再用 root 杀一次整个 session。
            if (session.isRunning && pid > 0) {
                // TERM first, then KILL. The child is a session leader after setsid(), so the
                // negative pid targets the whole root shell process group.
                RootShell.exec(
                    "kill -TERM -$pid 2>/dev/null; sleep 0.2; kill -KILL -$pid 2>/dev/null || true",
                    4_000,
                )
            }
            val waitUntil = SystemClock.elapsedRealtime() + 3_000
            while (session.isRunning && SystemClock.elapsedRealtime() < waitUntil) {
                delay(50)
            }
            exit = if (session.isRunning) "running" else session.exitStatus.toString()
            RootPtyForegroundService.release(context, serviceSessionId)
        }
        buildString {
            append("$ ")
            append(invocation.display)
            append('\n')
            append(finalScreen.ifBlank { "(no screen output)" }.take(MAX_OUTPUT_CHARS))
            append("\n[exit ")
            append(exit)
            append(']')
        }
    }

    private fun snapshot(session: TerminalSession): String {
        val emulator = session.emulator ?: return ""
        val rows = emulator.screen.snapshotVisibleRows()
        return rows.joinToString("\n") { it.text }.trimEnd()
    }

    private fun buildEnv(): Array<String> {
        val env = System.getenv().toMutableMap()
        env["TERM"] = "xterm-256color"
        env["COLORTERM"] = "truecolor"
        env["HOME"] = "/"
        if (env["PATH"].isNullOrBlank()) {
            env["PATH"] = "/system/bin:/system/xbin:/vendor/bin:/sbin"
        }
        return env.map { (key, value) -> "$key=$value" }.toTypedArray()
    }

    private class ProbeClient : TerminalSessionClient {
        @Volatile
        var finished = false

        override fun onTextChanged(changedSession: TerminalSession) = Unit
        override fun onTitleChanged(changedSession: TerminalSession) = Unit
        override fun onSessionFinished(finishedSession: TerminalSession) {
            finished = true
        }

        override fun onCopyTextToClipboard(session: TerminalSession, text: String) = Unit
        override fun onPasteTextFromClipboard(session: TerminalSession) = Unit
        override fun onBell(session: TerminalSession) = Unit
        override fun onColorsChanged(session: TerminalSession) = Unit
        override fun onTerminalCursorStateChange(state: Boolean) = Unit
        override fun getTerminalCursorStyle(): Int = 0
        override fun logError(tag: String, message: String) {
            Log.e(tag, message)
        }

        override fun logWarn(tag: String, message: String) {
            Log.w(tag, message)
        }

        override fun logInfo(tag: String, message: String) {
            Log.i(tag, message)
        }

        override fun logDebug(tag: String, message: String) {
            Log.d(tag, message)
        }

        override fun logVerbose(tag: String, message: String) {
            Log.v(tag, message)
        }

        override fun logStackTraceWithMessage(tag: String, message: String, e: Exception) {
            Log.e(tag, message, e)
        }

        override fun logStackTrace(tag: String, e: Exception) {
            Log.e(tag, "terminal error", e)
        }
    }
}
