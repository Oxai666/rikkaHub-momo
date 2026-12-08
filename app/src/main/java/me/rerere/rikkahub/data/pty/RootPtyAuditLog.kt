package me.rerere.rikkahub.data.pty

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.utils.LogRedactor
import java.io.File

/**
 * Small append-only audit trail for root PTY actions.
 *
 * The file is deliberately app-private and line-oriented; entries are truncated and passed
 * through LogRedactor before they touch disk. Only the last [MAX_ENTRIES] are kept.
 */
class RootPtyAuditLog(context: Context) {
    companion object {
        private const val FILE_NAME = "root_pty_audit.log"
        private const val MAX_ENTRIES = 500
        private const val MAX_DETAIL = 200
        private const val COMPACT_BYTES = 128 * 1024
    }

    data class Entry(
        val timestampMillis: Long,
        val action: String,
        val sessionId: String,
        val detail: String,
    )

    private val file = File(context.filesDir, FILE_NAME)
    private val mutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _entries = MutableStateFlow<List<Entry>>(emptyList())
    val entries: StateFlow<List<Entry>> = _entries.asStateFlow()

    init {
        scope.launch {
            mutex.withLock {
                _entries.value = readEntries()
            }
        }
    }

    suspend fun append(action: String, sessionId: String, detail: String) {
        val entry = Entry(
            timestampMillis = System.currentTimeMillis(),
            action = action,
            sessionId = sessionId,
            detail = redact(detail),
        )
        withContext(Dispatchers.IO) {
            mutex.withLock {
                runCatching {
                    if (file.length() > COMPACT_BYTES) {
                        val compacted = (readEntries() + entry).takeLast(MAX_ENTRIES)
                        file.writeText(compacted.joinToString("\n", postfix = "\n") { it.encode() })
                        _entries.value = compacted
                    } else {
                        file.appendText(entry.encode() + "\n")
                        _entries.update { (it + entry).takeLast(MAX_ENTRIES) }
                    }
                }
            }
        }
    }

    suspend fun clear() = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching { file.delete() }
            _entries.value = emptyList()
        }
    }

    private fun readEntries(): List<Entry> {
        if (!file.exists()) return emptyList()
        return runCatching {
            file.readLines()
                .asSequence()
                .mapNotNull(::decode)
                .toList()
                .takeLast(MAX_ENTRIES)
        }.getOrDefault(emptyList())
    }

    private fun Entry.encode(): String =
        "$timestampMillis\t${action.replace('\t', ' ')}\t${sessionId.replace('\t', ' ')}\t$detail"

    private fun decode(line: String): Entry? {
        val parts = line.split('\t', limit = 4)
        if (parts.size != 4) return null
        val timestamp = parts[0].toLongOrNull() ?: return null
        return Entry(timestamp, parts[1], parts[2], parts[3])
    }

    private fun redact(detail: String): String {
        val oneLine = detail.replace('\n', ' ').replace('\r', ' ').replace('\t', ' ')
        return LogRedactor.maskText(oneLine.take(MAX_DETAIL))
    }
}
