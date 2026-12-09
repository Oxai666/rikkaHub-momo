package me.rerere.rikkahub.workflow.trigger

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Process
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import me.rerere.rikkahub.workflow.execution.WorkflowEngine
import me.rerere.rikkahub.workflow.model.TriggerSpec
import me.rerere.rikkahub.workflow.repository.WorkflowRepository

/**
 * Best-effort foreground-app trigger monitor.
 *
 * UsageStats events are only visible while this process is alive, so app_launched /
 * app_closed are not as reliable as the broadcast triggers. A future batch can move this
 * into a small foreground service if long-term monitoring is required.
 */
class WorkflowAppMonitor(
    private val context: Context,
    private val repository: WorkflowRepository,
    private val engine: WorkflowEngine,
    private val scope: CoroutineScope,
) {
    private var lastForeground: String? = null

    fun start() {
        if (!hasUsageAccess(context)) return
        scope.launch(Dispatchers.IO) {
            lastForeground = currentForeground()
            while (isActive) {
                delay(3_000)
                val current = currentForeground() ?: continue
                val previous = lastForeground
                if (current == previous) continue
                lastForeground = current
                if (previous != null) fire(previous, launched = false)
                fire(current, launched = true)
            }
        }
    }

    private suspend fun fire(packageName: String, launched: Boolean) {
        if (packageName == context.packageName) return
        repository.listEnabled().forEach { loaded ->
            val spec = loaded.definition.trigger
            val matches = when (spec) {
                is TriggerSpec.AppLaunched -> launched && spec.packageName == packageName
                is TriggerSpec.AppClosed -> !launched && spec.packageName == packageName
                else -> false
            }
            if (matches) engine.fire(loaded.entity.id)
        }
    }

    private fun currentForeground(): String? {
        val manager = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager ?: return null
        val now = System.currentTimeMillis()
        val events = manager.queryEvents(now - 15_000, now)
        var latest: Pair<Long, String>? = null
        val event = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            if (event.eventType == UsageEvents.Event.ACTIVITY_RESUMED) {
                val current = latest
                if (current == null || event.timeStamp >= current.first) {
                    latest = event.timeStamp to event.packageName
                }
            }
        }
        return latest?.second
    }

    companion object {
        fun hasUsageAccess(context: Context): Boolean {
            val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
            val mode = appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName,
            )
            return mode == AppOpsManager.MODE_ALLOWED
        }
    }
}
