package me.rerere.rikkahub.workflow.trigger

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import androidx.core.content.ContextCompat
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
    private var knownGeofenceIds: Set<String> = emptySet()

    fun start() {
        scope.launch {
            repository.observeAll().collectLatest { workflows ->
                val enabledTimeIds = mutableSetOf<String>()
                val enabledGeofenceIds = mutableSetOf<String>()
                workflows.forEach { loaded ->
                    val id = loaded.entity.id
                    if (loaded.entity.enabled && loaded.definition.trigger is TriggerSpec.TimeCron) {
                        if (schedule(id, loaded.definition)) enabledTimeIds += id
                    }
                    if (loaded.entity.enabled &&
                        (loaded.definition.trigger is TriggerSpec.GeofenceEnter ||
                            loaded.definition.trigger is TriggerSpec.GeofenceExit)
                    ) {
                        if (scheduleGeofence(id, loaded.definition)) enabledGeofenceIds += id
                    }
                }
                // Cancel schedules for workflows that were deleted, disabled, or no longer time-based.
                workflows.forEach { loaded ->
                    if (loaded.entity.id !in enabledTimeIds) cancel(loaded.entity.id)
                }
                (knownIds - enabledTimeIds).forEach(::cancel)
                knownIds = enabledTimeIds
                (knownGeofenceIds - enabledGeofenceIds).forEach(::removeGeofence)
                knownGeofenceIds = enabledGeofenceIds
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

    @Suppress("DEPRECATION")
    private fun scheduleGeofence(workflowId: String, definition: WorkflowDefinition): Boolean {
        val (lat, lng, radiusM) = when (val t = definition.trigger) {
            is TriggerSpec.GeofenceEnter -> Triple(t.lat, t.lng, t.radiusM)
            is TriggerSpec.GeofenceExit -> Triple(t.lat, t.lng, t.radiusM)
            else -> return false
        }
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return false
        val intent = Intent(context, WorkflowGeofenceReceiver::class.java)
            .putExtra(WorkflowGeofenceReceiver.EXTRA_WORKFLOW_ID, workflowId)
        val pending = PendingIntent.getBroadcast(
            context,
            workflowId.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return runCatching {
            manager.addProximityAlert(
                lat,
                lng,
                radiusM.toFloat(),
                -1L,
                pending,
            )
            true
        }.getOrDefault(false)
    }

    @Suppress("DEPRECATION")
    private fun removeGeofence(workflowId: String) {
        val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
        val intent = Intent(context, WorkflowGeofenceReceiver::class.java)
            .putExtra(WorkflowGeofenceReceiver.EXTRA_WORKFLOW_ID, workflowId)
        val pending = PendingIntent.getBroadcast(
            context,
            workflowId.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        runCatching { manager.removeProximityAlert(pending) }
    }

    private fun cancel(workflowId: String) {
        workManager.cancelUniqueWork(workName(workflowId))
    }

    private fun workName(workflowId: String) = "workflow_time_$workflowId"
}
