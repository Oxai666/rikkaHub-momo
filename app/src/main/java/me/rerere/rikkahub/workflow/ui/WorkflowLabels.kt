package me.rerere.rikkahub.workflow.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import me.rerere.rikkahub.R
import me.rerere.rikkahub.workflow.model.TriggerSpec

@Composable
fun workflowTriggerLabel(trigger: TriggerSpec): String = when (trigger) {
    TriggerSpec.Manual -> stringResource(R.string.workflow_trigger_manual)
    is TriggerSpec.TimeCron -> trigger.timeOfDay?.let {
        stringResource(R.string.workflow_trigger_daily_at, it)
    } ?: stringResource(R.string.workflow_trigger_cron, trigger.cron.orEmpty())
    is TriggerSpec.WifiConnected -> stringResource(R.string.workflow_trigger_wifi_connected) +
        (trigger.ssid?.let { " · $it" } ?: "")
    is TriggerSpec.WifiDisconnected -> stringResource(R.string.workflow_trigger_wifi_disconnected) +
        (trigger.ssid?.let { " · $it" } ?: "")
    is TriggerSpec.BluetoothDeviceConnected -> stringResource(R.string.workflow_trigger_bluetooth_connected)
    is TriggerSpec.BluetoothDeviceDisconnected -> stringResource(R.string.workflow_trigger_bluetooth_disconnected)
    TriggerSpec.HeadphonesPlugged -> stringResource(R.string.workflow_trigger_headphones_plugged)
    TriggerSpec.HeadphonesUnplugged -> stringResource(R.string.workflow_trigger_headphones_unplugged)
    TriggerSpec.PowerConnected -> stringResource(R.string.workflow_trigger_power_connected)
    TriggerSpec.PowerDisconnected -> stringResource(R.string.workflow_trigger_power_disconnected)
    is TriggerSpec.BatteryBelow -> stringResource(R.string.workflow_trigger_battery_below, trigger.thresholdPercent)
    is TriggerSpec.BatteryAbove -> stringResource(R.string.workflow_trigger_battery_above, trigger.thresholdPercent)
    is TriggerSpec.GeofenceEnter -> stringResource(R.string.workflow_trigger_geofence_enter)
    is TriggerSpec.GeofenceExit -> stringResource(R.string.workflow_trigger_geofence_exit)
    is TriggerSpec.AppLaunched -> stringResource(R.string.workflow_trigger_app_launched, trigger.packageName)
    is TriggerSpec.AppClosed -> stringResource(R.string.workflow_trigger_app_closed, trigger.packageName)
    is TriggerSpec.NotificationReceived -> stringResource(R.string.workflow_trigger_notification)
    TriggerSpec.BootCompleted -> stringResource(R.string.workflow_trigger_boot)
    TriggerSpec.ScreenOn -> stringResource(R.string.workflow_trigger_screen_on)
    TriggerSpec.ScreenOff -> stringResource(R.string.workflow_trigger_screen_off)
}

@Composable
fun workflowNodeTypeLabel(type: String): String = when (type) {
    "action", "execute" -> stringResource(R.string.workflow_node_action)
    "condition" -> stringResource(R.string.workflow_node_condition)
    "logic" -> stringResource(R.string.workflow_node_logic)
    "extract" -> stringResource(R.string.workflow_node_extract)
    "trigger" -> stringResource(R.string.workflow_node_trigger)
    else -> type
}

@Composable
fun workflowRunStatusLabel(status: String?): String = when (status?.uppercase()) {
    "SUCCESS" -> stringResource(R.string.workflow_status_success)
    "FAILED" -> stringResource(R.string.workflow_status_failed)
    null -> stringResource(R.string.workflows_list_never_run)
    else -> stringResource(R.string.workflow_status_skipped)
}

@Composable
fun workflowConditionLabel(condition: String?): String = when (condition?.lowercase()) {
    null, "", "success", "ok", "on_success" -> stringResource(R.string.workflow_condition_success)
    "error", "failed", "on_error" -> stringResource(R.string.workflow_condition_error)
    "true" -> stringResource(R.string.workflow_condition_true)
    "false" -> stringResource(R.string.workflow_condition_false)
    else -> condition
}

fun workflowConditionText(context: android.content.Context, condition: String?): String =
    when (condition?.lowercase()) {
        null, "", "success", "ok", "on_success" -> context.getString(R.string.workflow_condition_success)
        "error", "failed", "on_error" -> context.getString(R.string.workflow_condition_error)
        "true" -> context.getString(R.string.workflow_condition_true)
        "false" -> context.getString(R.string.workflow_condition_false)
        else -> condition
    }
