package me.rerere.rikkahub.data.pty

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.termux.terminal.RootPtyTransport
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import com.termux.view.TerminalView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.data.ai.tools.HardlineCommandGuard
import me.rerere.rikkahub.data.root.RootShell
import me.rerere.rikkahub.service.RootPtyForegroundService

/**
 * In-memory root PTY sessions. Deliberately root-only for the first version: the existing
 * WorkspaceTerminalSessionManager still owns proot/SSH terminals, so we do not create a second
 * owner for them.
 */
class RootPtySessionRegistry(
    private val context: Context,
) {
    companion object {
        private const val TAG = "RootPtyRegistry"
        private const val DEFAULT_COLS = 80
        private const val DEFAULT_ROWS = 24
        private const val MAX_DATA_BYTES = 2 * 1024
        private const val MAX_WAIT_MS = 5_000L
        private const val OPEN_TIMEOUT_MS = 12_000L
        private const val CLOSE_TIMEOUT_MS = 3_000L
    }

    data class Info(
        val id: String,
        val kind: String = "root",
        val cols: Int,
        val rows: Int,
        val createdAtMillis: Long,
        val running: Boolean,
        val holder: String = "AI",
        val hasUnread: Boolean = false,
    )

    data class OpenResult(
        val info: Info,
        val screen: String,
        val promptSeen: Boolean,
    )

    data class Row(val row: Int, val text: String)

    data class ReadResult(
        val info: Info,
        val changedRows: List<Row>,
        val cursorRow: Int,
        val cursorCol: Int,
        val truncated: Boolean = false,
    )

    data class WriteResult(val bytesWritten: Int)

    data class CloseResult(val closed: Boolean, val exitCode: Int?)

    class PtyException(
        val code: String,
        override val message: String,
    ) : Exception(message)

    private data class Entry(
        val id: String,
        val transport: RootPtyTransport,
        val session: TerminalSession,
        val client: SessionClient,
        val cols: Int,
        val rows: Int,
        val createdAtMillis: Long,
        var lastReadAtMillis: Long = createdAtMillis,
        var hasUnread: Boolean = false,
        val lastHashes: MutableMap<Int, Long> = mutableMapOf(),
    )

    val auditLog = RootPtyAuditLog(context)
    private val sessions = linkedMapOf<String, Entry>()
    private var nextId = 1
    private val _infos = MutableStateFlow<List<Info>>(emptyList())
    val infos: StateFlow<List<Info>> = _infos.asStateFlow()

    suspend fun open(
        kind: String = "root",
        cols: Int = DEFAULT_COLS,
        rows: Int = DEFAULT_ROWS,
        cwd: String? = null,
    ): OpenResult = withContext(Dispatchers.Main.immediate) {
        if (kind != "root") {
            throw PtyException("pty_unsupported", "Only root PTY is supported in this version")
        }
        val safeCols = cols.coerceIn(20, 300)
        val safeRows = rows.coerceIn(5, 100)
        val invocation = RootShell.ptyInvocation(cwd)
            ?: throw PtyException("pty_root_unavailable", "su not found: ${RootShell.displayCommand()}")
        val transport = RootPtyTransport(
            invocation.shellPath,
            cwd?.takeIf { it.isNotBlank() } ?: "/",
            invocation.args,
            buildEnv(),
        )
        val client = SessionClient()
        val session = TerminalSession(transport, 2_000, client)
        session.updateSize(safeCols, safeRows)

        val startedAt = SystemClock.elapsedRealtime()
        var screen = ""
        while (SystemClock.elapsedRealtime() - startedAt < OPEN_TIMEOUT_MS && session.isRunning) {
            delay(100)
            screen = snapshotText(session)
            if (screen.isNotBlank()) break
            if (client.finished) break
        }
        if (!session.isRunning) {
            terminate(transport, session)
            throw PtyException(
                "pty_start_failed",
                client.failureMessage ?: "root shell exited during startup",
            )
        }
        if (screen.isBlank()) {
            // A shell without a prompt can still be alive; make one read attempt and let the
            // model decide. Only a dead transport is a hard failure.
            screen = snapshotText(session)
        }

        val id = "pty-${nextId++}"
        val info = Info(
            id = id,
            cols = safeCols,
            rows = safeRows,
            createdAtMillis = System.currentTimeMillis(),
            running = session.isRunning,
        )
        val entry = Entry(
            id = id,
            transport = transport,
            session = session,
            client = client,
            cols = safeCols,
            rows = safeRows,
            createdAtMillis = info.createdAtMillis,
        )
        sessions[id] = entry
        client.onOutput = {
            // Only flip the unread flag once; tab clicks clear it. Avoid publishing on
            // every terminal frame (frida/top can produce thousands per second).
            if (client.terminalView == null && !entry.hasUnread) {
                entry.hasUnread = true
                publish()
            }
        }
        client.onFinished = { publish() }
        publish()
        RootPtyForegroundService.acquire(context, id, "root")
        auditLog.append("open", id, "kind=root cols=$safeCols rows=$safeRows cwd=${cwd ?: "/"}")
        OpenResult(info = info, screen = screen.take(8 * 1024), promptSeen = screen.isNotBlank())
    }

    suspend fun write(id: String, data: String?, keys: List<String>?): WriteResult =
        withContext(Dispatchers.Main.immediate) {
            val entry = requireEntry(id)
            if (entry.client.holder == "USER") {
                throw PtyException("pty_takeover", "User is currently controlling this PTY")
            }
            val bytes = when {
                !data.isNullOrEmpty() && !keys.isNullOrEmpty() ->
                    throw PtyException("pty_invalid_argument", "Pass either data or keys, not both")
                !data.isNullOrEmpty() -> {
                    HardlineCommandGuard.checkCommand(data)?.let { reason ->
                        throw PtyException("pty_hardline_blocked", reason)
                    }
                    data.toByteArray(Charsets.UTF_8)
                }
                !keys.isNullOrEmpty() -> keysToBytes(keys)
                else -> throw PtyException("pty_invalid_argument", "data or keys is required")
            }
            if (bytes.size > MAX_DATA_BYTES) {
                throw PtyException(
                    "pty_payload_too_large",
                    "Input is ${bytes.size} bytes; limit is $MAX_DATA_BYTES",
                )
            }
            if (bytes.isEmpty()) return@withContext WriteResult(0)
            entry.session.write(bytes, 0, bytes.size)
            entry.lastReadAtMillis = System.currentTimeMillis()
            auditLog.append(
                "write",
                id,
                if (!data.isNullOrEmpty()) "data(${bytes.size})=$data" else "keys=$keys",
            )
            WriteResult(bytes.size)
        }

    suspend fun read(id: String, mode: String = "diff", waitMs: Long = 0): ReadResult =
        withContext(Dispatchers.Main.immediate) {
            val entry = requireEntry(id)
            val safeWait = waitMs.coerceIn(0, MAX_WAIT_MS)
            var rows = snapshot(entry.session)
            val initialHash = rows.fold(17L) { acc, row -> 31 * acc + row.hash }
            if (safeWait > 0) {
                val until = SystemClock.elapsedRealtime() + safeWait
                while (SystemClock.elapsedRealtime() < until) {
                    delay(100)
                    val next = snapshot(entry.session)
                    val nextHash = next.fold(17L) { acc, row -> 31 * acc + row.hash }
                    rows = next
                    if (nextHash != initialHash) break
                }
            }
            if (mode != "diff" && mode != "full") {
                throw PtyException("pty_invalid_argument", "mode must be diff or full")
            }
            val changed = if (mode == "full") {
                rows.map { Row(it.row, it.text) }
            } else {
                rows.filter { entry.lastHashes[it.row] != it.hash }
                    .map { Row(it.row, it.text) }
            }
            rows.forEach { entry.lastHashes[it.row] = it.hash }
            entry.lastReadAtMillis = System.currentTimeMillis()
            val emulator = entry.session.emulator
            ReadResult(
                info = infoOf(entry),
                changedRows = changed,
                cursorRow = emulator?.cursorRow ?: 0,
                cursorCol = emulator?.cursorCol ?: 0,
            )
        }

    suspend fun close(id: String): CloseResult = withContext(Dispatchers.Main.immediate) {
        val entry = sessions.remove(id)
            ?: throw PtyException("pty_no_session", "No such PTY session: $id")
        publish()
        val pid = entry.transport.pid
        entry.session.finishIfRunning()
        if (entry.session.isRunning && pid > 0) {
            // App UID cannot SIGKILL a root process; ask root to terminate the whole session.
            withContext(Dispatchers.IO) {
                RootShell.exec(
                    "kill -TERM -$pid 2>/dev/null; sleep 0.2; kill -KILL -$pid 2>/dev/null || true",
                    4_000,
                )
            }
        }
        val until = SystemClock.elapsedRealtime() + CLOSE_TIMEOUT_MS
        while (entry.session.isRunning && SystemClock.elapsedRealtime() < until) {
            delay(50)
        }
        val exitCode = if (entry.session.isRunning) null else entry.session.exitStatus
        RootPtyForegroundService.release(context, id)
        auditLog.append("close", id, "exit=${exitCode ?: "running"}")
        CloseResult(closed = !entry.session.isRunning, exitCode = exitCode)
    }

    suspend fun closeAll() = withContext(Dispatchers.Main.immediate) {
        val ids = sessions.keys.toList()
        ids.forEach { id ->
            runCatching { close(id) }
                .onFailure { Log.w(TAG, "Failed to close $id", it) }
        }
    }

    fun info(id: String): Info? = sessions[id]?.let(::infoOf)

    /** The live Termux session for the full-screen terminal page. */
    fun session(id: String): TerminalSession? = sessions[id]?.session

    fun attachView(id: String, view: TerminalView) {
        val entry = sessions[id] ?: return
        entry.client.terminalView = view
        entry.hasUnread = false
        entry.lastReadAtMillis = System.currentTimeMillis()
        publish()
        view.onScreenUpdated()
    }

    fun detachView(id: String, view: TerminalView) {
        val entry = sessions[id] ?: return
        if (entry.client.terminalView === view) entry.client.terminalView = null
    }

    fun takeOver(id: String) {
        val entry = sessions[id] ?: return
        entry.client.holder = "USER"
        publish()
    }

    fun handBackToAi(id: String) {
        val entry = sessions[id] ?: return
        entry.client.holder = "AI"
        publish()
    }

    private fun requireEntry(id: String): Entry =
        sessions[id] ?: throw PtyException("pty_no_session", "No such PTY session: $id")

    private fun infoOf(entry: Entry): Info = Info(
        id = entry.id,
        cols = entry.cols,
        rows = entry.rows,
        createdAtMillis = entry.createdAtMillis,
        running = entry.session.isRunning,
        holder = entry.client.holder,
        hasUnread = entry.hasUnread,
    )

    private fun publish() {
        _infos.value = sessions.values.map(::infoOf)
    }

    private data class SnapshotRow(val row: Int, val text: String, val hash: Long)

    private fun snapshot(session: TerminalSession): List<SnapshotRow> {
        val emulator = session.emulator ?: return emptyList()
        return emulator.screen.snapshotVisibleRows().map {
            SnapshotRow(it.row, it.text, it.styleHash)
        }
    }

    private fun snapshotText(session: TerminalSession): String =
        snapshot(session).joinToString("\n") { it.text }.trimEnd()

    private suspend fun terminate(transport: RootPtyTransport, session: TerminalSession) {
        val pid = transport.pid
        session.finishIfRunning()
        if (session.isRunning && pid > 0) {
            // Startup failure path usually exits by itself; the root-side kill is best effort.
            withContext(Dispatchers.IO) {
                RootShell.exec(
                    "kill -TERM -$pid 2>/dev/null; sleep 0.2; kill -KILL -$pid 2>/dev/null || true",
                    3_000,
                )
            }
        }
    }

    private fun keysToBytes(keys: List<String>): ByteArray {
        if (keys.size > 32) {
            throw PtyException("pty_payload_too_large", "At most 32 keys are allowed")
        }
        val builder = StringBuilder()
        keys.forEach { key ->
            val value = when (key.uppercase()) {
                "ENTER", "RETURN" -> "\r"
                "TAB" -> "\t"
                "ESC", "ESCAPE" -> "\u001b"
                "UP" -> "\u001b[A"
                "DOWN" -> "\u001b[B"
                "RIGHT" -> "\u001b[C"
                "LEFT" -> "\u001b[D"
                "HOME" -> "\u001b[H"
                "END" -> "\u001b[F"
                "PGUP", "PAGE_UP" -> "\u001b[5~"
                "PGDN", "PAGE_DOWN" -> "\u001b[6~"
                "BS", "BACKSPACE" -> "\u007f"
                "DEL", "DELETE" -> "\u001b[3~"
                "CTRL_C", "C-C" -> "\u0003"
                "CTRL_D", "C-D" -> "\u0004"
                "CTRL_L", "C-L" -> "\u000c"
                "SPACE" -> " "
                else -> key
            }
            builder.append(value)
        }
        return builder.toString().toByteArray(Charsets.UTF_8)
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

    private class SessionClient : TerminalSessionClient {
        @Volatile
        var finished = false

        @Volatile
        var terminalView: TerminalView? = null

        @Volatile
        var failureMessage: String? = null

        @Volatile
        var holder: String = "AI"

        @Volatile
        var onOutput: (() -> Unit)? = null

        @Volatile
        var onFinished: (() -> Unit)? = null

        override fun onTextChanged(changedSession: TerminalSession) {
            terminalView?.onScreenUpdated()
            onOutput?.invoke()
        }

        override fun onTitleChanged(changedSession: TerminalSession) = Unit
        override fun onSessionFinished(finishedSession: TerminalSession) {
            finished = true
            onFinished?.invoke()
        }

        override fun onCopyTextToClipboard(session: TerminalSession, text: String) = Unit
        override fun onPasteTextFromClipboard(session: TerminalSession) = Unit
        override fun onBell(session: TerminalSession) = Unit
        override fun onColorsChanged(session: TerminalSession) {
            terminalView?.invalidate()
        }

        override fun onTerminalCursorStateChange(state: Boolean) {
            terminalView?.invalidate()
        }
        override fun getTerminalCursorStyle(): Int = 0
        override fun logError(tag: String, message: String) {
            Log.e(tag, message)
            failureMessage = message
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
            failureMessage = message
        }

        override fun logStackTrace(tag: String, e: Exception) {
            Log.e(tag, "terminal error", e)
        }
    }
}
