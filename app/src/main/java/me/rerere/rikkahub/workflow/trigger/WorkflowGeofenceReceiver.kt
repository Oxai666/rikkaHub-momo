package me.rerere.rikkahub.workflow.trigger

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.location.LocationManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import me.rerere.rikkahub.workflow.execution.WorkflowEngine
import me.rerere.rikkahub.workflow.model.TriggerSpec
import me.rerere.rikkahub.workflow.repository.WorkflowRepository
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

class WorkflowGeofenceReceiver : BroadcastReceiver(), KoinComponent {
    private val repository: WorkflowRepository by inject()
    private val engine: WorkflowEngine by inject()

    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(EXTRA_WORKFLOW_ID) ?: return
        val entering = intent.getBooleanExtra(LocationManager.KEY_PROXIMITY_ENTERING, false)
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val loaded = repository.getById(id) ?: return@launch
                if (!loaded.entity.enabled) return@launch
                val matched = when (val trigger = loaded.definition.trigger) {
                    is TriggerSpec.GeofenceEnter -> entering
                    is TriggerSpec.GeofenceExit -> !entering
                    else -> false
                }
                if (matched) engine.fire(id)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val EXTRA_WORKFLOW_ID = "workflow_id"
    }
}
