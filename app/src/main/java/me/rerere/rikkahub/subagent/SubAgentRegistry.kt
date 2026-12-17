package me.rerere.rikkahub.subagent

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.ConcurrentHashMap

/**
 * Phase 11 — in-memory store of sub-agent runs + their associated coroutine [Job]s.
 *
 * The map of runs is a [StateFlow] so the chat UI's chip row can collect it; the map of
 * jobs is private since callers shouldn't be cancelling Jobs through random handles.
 * Capped at [SubAgentDefaults.REGISTRY_LRU_CAP] entries — when the cap is reached, the
 * oldest TERMINAL run gets evicted; if none is terminal, the oldest STALE active run
 * (RUNNING/PENDING past its timeout) gets evicted instead. A healthy running run is
 * never evicted.
 *
 * The registry intentionally does NOT enforce concurrency caps on its own — that's the
 * engine's job, since the engine has access to per-assistant configuration. This object
 * is just a typed mutable map with cancel hooks.
 */
class SubAgentRegistry {

    private val _runs = MutableStateFlow<Map<String, SubAgentRun>>(emptyMap())
    val runs: StateFlow<Map<String, SubAgentRun>> = _runs

    /**
     * Side-table of cancellable Jobs for currently RUNNING runs. Removed once the run
     * reaches a terminal status. Kept separate from the StateFlow because [Job] is not
     * serialisable and we don't want UI consumers re-collecting on Job-pointer churn.
     */
    private val activeJobs: ConcurrentHashMap<String, Job> = ConcurrentHashMap()

    /**
     * 前台派发的「别再等了」信号：前台 dispatch 在 await 它，
     * 子代理跑完（job 结束）或用户点「转到后台」都会让它完成。
     */
    private val detachSignals: ConcurrentHashMap<String, CompletableDeferred<Unit>> = ConcurrentHashMap()

    fun setDetachSignal(id: String, signal: CompletableDeferred<Unit>) {
        detachSignals[id] = signal
    }

    fun clearDetachSignal(id: String) {
        detachSignals.remove(id)
    }

    /**
     * 把还在前台等结果的 run 挪到后台：主对话立刻继续（dispatch 返回当前快照），
     * 子代理照常跑，跑完由 postRunResultToParent 把结果送回父会话。
     *
     * 返回 false 表示它已经结束 / 本来就在后台 / 没这个 id —— 这时什么都不会改，
     * 调用方据此提示「没有转到后台，子代理仍在前台运行」。
     */
    fun moveToBackground(id: String): Boolean {
        val run = get(id) ?: return false
        if (run.status != SubAgentStatus.RUNNING && run.status != SubAgentStatus.PENDING) return false
        if (run.runInBackground) return false
        // 转后台的 run 结束时不发回执（见 SubAgentRun.suppressReceipt）
        update(id) { it.copy(runInBackground = true, suppressReceipt = true) }
        detachSignals.remove(id)?.complete(Unit)
        return true
    }

    /** 把所有还在前台跑的 run 都挪到后台（UI 上没有具体 id，只知道「现在在跑的这个」）。返回挪了几个。 */
    fun moveAllForegroundToBackground(): Int =
        _runs.value.values
            .filter {
                !it.runInBackground &&
                    (it.status == SubAgentStatus.RUNNING || it.status == SubAgentStatus.PENDING)
            }
            .count { moveToBackground(it.id) }

    fun addPending(run: SubAgentRun, job: Job? = null) {
        var evictedActiveId: String? = null
        _runs.update { current ->
            val (pruned, evictedId) = pruneIfNeeded(current)
            // 只有超龄的运行中 run 才带 job 需要取消；终态 run 没有 job。
            evictedActiveId = evictedId?.takeIf { id ->
                val evicted = current[id]
                evicted?.status == SubAgentStatus.RUNNING || evicted?.status == SubAgentStatus.PENDING
            }
            pruned + (run.id to run)
        }
        // 被驱逐的超龄运行中 run 若还有活 job，一并取消，免得它继续烧 token；
        // C4 泄漏遗留的 run job 早已结束，cancel 是 no-op。
        evictedActiveId?.let { activeJobs.remove(it)?.cancel() }
        if (job != null) activeJobs[run.id] = job
    }

    fun update(id: String, transform: (SubAgentRun) -> SubAgentRun) {
        _runs.update { current ->
            val existing = current[id] ?: return@update current
            current + (id to transform(existing))
        }
    }

    fun setJob(id: String, job: Job) {
        activeJobs[id] = job
    }

    fun get(id: String): SubAgentRun? = _runs.value[id]

    fun list(activeOnly: Boolean): List<SubAgentRun> {
        val all = _runs.value.values
        return if (activeOnly) {
            all.filter { it.status == SubAgentStatus.RUNNING || it.status == SubAgentStatus.PENDING }
        } else {
            all.toList()
        }
    }

    fun activeCountForAssistant(parentAssistantId: String): Int =
        _runs.value.values.count {
            it.parentAssistantId == parentAssistantId &&
                (it.status == SubAgentStatus.RUNNING || it.status == SubAgentStatus.PENDING)
        }

    fun globalActiveCount(): Int =
        _runs.value.values.count {
            it.status == SubAgentStatus.RUNNING || it.status == SubAgentStatus.PENDING
        }

    /**
     * Cancel a single run by id. Returns true if a cancellable job existed; false if the
     * run was already in a terminal state or if the id is unknown. Marking the status to
     * CANCELLED is the caller's job (typically the engine after the Job's onCompletion
     * fires) so we don't double-write.
     */
    fun requestCancel(id: String): Boolean {
        val job = activeJobs.remove(id) ?: return false
        job.cancel()
        return true
    }

    /**
     * Cancel every currently-active run dispatched from [parentChatId]. Hooked into the
     * Telegram /stop handler and the in-app stop button so a single tick takes down the
     * parent generation AND all of its sub-agents. Returns the count cancelled.
     */
    fun cancelAllForParent(parentChatId: String): Int {
        var count = 0
        val toCancel = _runs.value.values
            .filter {
                it.parentChatId == parentChatId &&
                    (it.status == SubAgentStatus.RUNNING || it.status == SubAgentStatus.PENDING)
            }
            .map { it.id }
        for (runId in toCancel) {
            if (requestCancel(runId)) count++
        }
        return count
    }

    fun clearJob(id: String) {
        activeJobs.remove(id)
    }

    /**
     * LRU eviction: when the cap is reached, the oldest TERMINAL run gets evicted.
     * If no terminal run exists, the oldest STALE active run (RUNNING/PENDING whose
     * startedAt + timeout already passed) gets evicted instead — 深挖-C4: a run whose
     * execution leaked (e.g. a pre-try exception before the fix) stays RUNNING forever
     * and would otherwise pin the global concurrency cap (30) permanently. A healthy
     * (not yet timed out) running run is never evicted. Returns the pruned map plus
     * the evicted run id, or null when nothing was evicted.
     */
    private fun pruneIfNeeded(current: Map<String, SubAgentRun>): Pair<Map<String, SubAgentRun>, String?> {
        if (current.size < SubAgentDefaults.REGISTRY_LRU_CAP) return current to null
        val terminalSorted = current.values
            .filter { it.status != SubAgentStatus.RUNNING && it.status != SubAgentStatus.PENDING }
            .sortedBy { it.finishedAtMs ?: it.startedAtMs }
        val terminalId = terminalSorted.firstOrNull()?.id
        if (terminalId != null) return (current - terminalId) to terminalId
        val now = System.currentTimeMillis()
        val staleId = current.values
            .filter { it.status == SubAgentStatus.RUNNING || it.status == SubAgentStatus.PENDING }
            .filter { it.startedAtMs + it.timeoutSeconds * 1000L <= now }
            .minByOrNull { it.startedAtMs }
            ?.id
        return if (staleId != null) (current - staleId) to staleId else current to null
    }
}
