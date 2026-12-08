package me.rerere.rikkahub.workflow.trigger

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import me.rerere.rikkahub.workflow.execution.WorkflowEngine
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/** Fires a workflow at its time_of_day schedule. */
class WorkflowTimeWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params), KoinComponent {
    private val engine: WorkflowEngine by inject()
    private val scheduler: WorkflowScheduler by inject()

    override suspend fun doWork(): Result {
        val id = inputData.getString(KEY_WORKFLOW_ID) ?: return Result.success()
        return runCatching {
            engine.fire(id)
            scheduler.scheduleById(id)
            Result.success()
        }.getOrElse {
            // Still roll the schedule forward; a failed fire is recorded in workflow_runs.
            runCatching { scheduler.scheduleById(id) }
            Result.success()
        }
    }

    companion object {
        const val KEY_WORKFLOW_ID = "workflow_id"
    }
}
