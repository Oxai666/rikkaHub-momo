package me.rerere.rikkahub.workflow.trigger

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import java.time.Duration
import java.time.LocalTime
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import me.rerere.rikkahub.workflow.model.TriggerSpec
import me.rerere.rikkahub.workflow.model.WorkflowDefinition
import me.rerere.rikkahub.workflow.repository.WorkflowRepository

/**
 * Reconciles WorkManager schedules for time-based workflows. Other triggers (broadcast,
 * notification, geofence) are intentionally not wired yet; their definitions are accepted so
 * they can be added without a schema migration.
 */
class WorkflowScheduler(
    private val context: Context,
    private val repository: WorkflowRepository,
    private val scope: CoroutineScope,
) {
    private val workManager = WorkManager.getInstance(context.applicationContext)
    private var knownIds: Set<String> = emptySet()

    fun start() {
        scope.launch {
            repository.observeAll().collectLatest { workflows ->
                val enabledTimeIds = mutableSetOf<String>()
                workflows.forEach { loaded ->
                    val id = loaded.entity.id
                    if (loaded.entity.enabled && loaded.definition.trigger is TriggerSpec.TimeCron) {
                        if (schedule(id, loaded.definition)) enabledTimeIds += id
                    }
                }
                // Cancel schedules for workflows that were deleted, disabled, or no longer time-based.
                workflows.forEach { loaded ->
                    if (loaded.entity.id !in enabledTimeIds) cancel(loaded.entity.id)
                }
                (knownIds - enabledTimeIds).forEach(::cancel)
                knownIds = enabledTimeIds
            }
        }
    }

    private fun schedule(workflowId: String, definition: WorkflowDefinition): Boolean {
        val trigger = definition.trigger as? TriggerSpec.TimeCron ?: return false
        val time = trigger.timeOfDay?.trim()?.takeIf { it.isNotBlank() }?.let {
            runCatching { LocalTime.parse(it) }.getOrNull()
        }
        if (time != null) {
            val now = ZonedDateTime.now()
            var next = now.withHour(time.hour).withMinute(time.minute).withSecond(0).withNano(0)
            if (!next.isAfter(now)) next = next.plusDays(1)
            val delay = Duration.between(now, next).toMillis().coerceAtLeast(0)
            val request = PeriodicWorkRequestBuilder<WorkflowTimeWorker>(24, TimeUnit.HOURS)
                .setInitialDelay(delay, TimeUnit.MILLISECONDS)
                .setInputData(workDataOf(WorkflowTimeWorker.KEY_WORKFLOW_ID to workflowId))
                .addTag(workflowId)
                .build()
            workManager.enqueueUniquePeriodicWork(
                workName(workflowId),
                ExistingPeriodicWorkPolicy.UPDATE,
                request,
            )
            return true
        }

        val cron = trigger.cron?.trim()?.takeIf { it.isNotBlank() }
        val next = cron?.let { CronSchedule.next(it, ZonedDateTime.now()) }
        if (next == null) {
            cancel(workflowId)
            return false
        }
        val delay = Duration.between(ZonedDateTime.now(), next).toMillis().coerceAtLeast(0)
        val request = OneTimeWorkRequestBuilder<WorkflowTimeWorker>()
            .setInitialDelay(delay, TimeUnit.MILLISECONDS)
            .setInputData(workDataOf(WorkflowTimeWorker.KEY_WORKFLOW_ID to workflowId))
            .addTag(workflowId)
            .build()
        workManager.enqueueUniqueWork(
            workName(workflowId),
            ExistingWorkPolicy.REPLACE,
            request,
        )
        return true
    }

    /** Called by the worker after a fire so a cron/one-shot schedule rolls to the next slot. */
    suspend fun scheduleById(workflowId: String) {
        val loaded = repository.getById(workflowId) ?: return
        if (!loaded.entity.enabled) return
        val trigger = loaded.definition.trigger as? TriggerSpec.TimeCron ?: return
        if (trigger.timeOfDay.isNullOrBlank()) {
            schedule(workflowId, loaded.definition)
        }
    }

    private fun cancel(workflowId: String) {
        workManager.cancelUniqueWork(workName(workflowId))
    }

    private fun workName(workflowId: String) = "workflow_time_$workflowId"
}
