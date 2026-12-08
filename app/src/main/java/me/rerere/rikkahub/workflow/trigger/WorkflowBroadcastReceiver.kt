package me.rerere.rikkahub.workflow.trigger

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.BatteryManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import me.rerere.rikkahub.workflow.execution.WorkflowEngine
import me.rerere.rikkahub.workflow.model.TriggerSpec
import me.rerere.rikkahub.workflow.repository.WorkflowRepository
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * Fires workflows for manifest/dynamic broadcasts we can observe without extra permissions.
 *
 * Currently wired: boot, charger plug/unplug, battery threshold transitions, screen on/off.
 * WiFi / Bluetooth / notification / geofence / app foreground triggers need their own
 * long-lived listeners and are intentionally left for the next batch.
 */
class WorkflowBroadcastReceiver : BroadcastReceiver(), KoinComponent {
    private val repository: WorkflowRepository by inject()
    private val engine: WorkflowEngine by inject()

    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                handle(appContext, intent)
            } finally {
                pending.finish()
            }
        }
    }

    private suspend fun handle(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val batteryLevel = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            .takeIf { it in 0..100 }
        val previous = BatteryTransitionStore.previous(context)
        if (batteryLevel != null) BatteryTransitionStore.remember(context, batteryLevel)
        if (action == Intent.ACTION_BATTERY_CHANGED && previous == null) return

        val workflows = repository.listEnabled()
        workflows.forEach { loaded ->
            val spec = loaded.definition.trigger
            if (!WorkflowTriggerMatcher.matches(spec, action, batteryLevel, previous)) return@forEach
            engine.fire(loaded.entity.id)
        }
    }
}

private object BatteryTransitionStore {
    private const val PREFS = "workflow_battery"
    private const val KEY = "last_level"

    fun previous(context: Context): Int? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getInt(KEY, -1)
            .takeIf { it in 0..100 }

    fun remember(context: Context, level: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY, level)
            .apply()
    }
}

object WorkflowTriggerMatcher {
    fun matches(
        spec: TriggerSpec,
        action: String,
        batteryLevel: Int?,
        previousLevel: Int?,
    ): Boolean = when (spec) {
        TriggerSpec.BootCompleted -> action == Intent.ACTION_BOOT_COMPLETED
        TriggerSpec.PowerConnected -> action == Intent.ACTION_POWER_CONNECTED
        TriggerSpec.PowerDisconnected -> action == Intent.ACTION_POWER_DISCONNECTED
        TriggerSpec.ScreenOn -> action == Intent.ACTION_SCREEN_ON
        TriggerSpec.ScreenOff -> action == Intent.ACTION_SCREEN_OFF
        is TriggerSpec.BatteryBelow -> {
            action == Intent.ACTION_BATTERY_CHANGED &&
                batteryLevel != null &&
                previousLevel != null &&
                previousLevel >= spec.thresholdPercent &&
                batteryLevel < spec.thresholdPercent
        }
        is TriggerSpec.BatteryAbove -> {
            action == Intent.ACTION_BATTERY_CHANGED &&
                batteryLevel != null &&
                previousLevel != null &&
                previousLevel < spec.thresholdPercent &&
                batteryLevel >= spec.thresholdPercent
        }
        else -> false
    }
}
