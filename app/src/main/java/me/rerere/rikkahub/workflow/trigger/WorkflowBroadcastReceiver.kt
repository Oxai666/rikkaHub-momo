package me.rerere.rikkahub.workflow.trigger

import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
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

        val wifiState = if (action == ConnectivityManager.CONNECTIVITY_ACTION) {
            WifiState(
                connected = isWifiConnected(context),
                ssid = currentWifiSsid(context),
            )
        } else {
            null
        }
        val previousWifi = if (wifiState != null) WifiStateStore.previous(context) else null
        if (wifiState != null) WifiStateStore.remember(context, wifiState)
        val bluetoothAddress = runCatching {
            @Suppress("DEPRECATION")
            (intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE) as? BluetoothDevice)?.address
        }.getOrNull()
        val headsetState = intent.getIntExtra("state", -1).takeIf { it in 0..1 }

        val workflows = repository.listEnabled()
        workflows.forEach { loaded ->
            val spec = loaded.definition.trigger
            if (!WorkflowTriggerMatcher.matches(
                    spec = spec,
                    action = action,
                    batteryLevel = batteryLevel,
                    previousLevel = previous,
                    wifiState = wifiState,
                    previousWifiState = previousWifi,
                    bluetoothAddress = bluetoothAddress,
                    headsetState = headsetState,
                )
            ) {
                return@forEach
            }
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

internal data class WifiState(val connected: Boolean, val ssid: String?)

private object WifiStateStore {
    private const val PREFS = "workflow_wifi"
    private const val KEY_CONNECTED = "connected"
    private const val KEY_SSID = "ssid"

    fun previous(context: Context): WifiState? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.contains(KEY_CONNECTED)) return null
        return WifiState(
            connected = prefs.getBoolean(KEY_CONNECTED, false),
            ssid = prefs.getString(KEY_SSID, null),
        )
    }

    fun remember(context: Context, state: WifiState) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_CONNECTED, state.connected)
            .putString(KEY_SSID, state.ssid)
            .apply()
    }
}

private fun isWifiConnected(context: Context): Boolean {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
    val network = cm.activeNetwork ?: return false
    val caps = cm.getNetworkCapabilities(network) ?: return false
    return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
}

@Suppress("DEPRECATION")
private fun currentWifiSsid(context: Context): String? {
    val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return null
    val raw = wifi.connectionInfo?.ssid ?: return null
    return raw.trim().trim('"').takeIf { it.isNotBlank() && it != "<unknown ssid>" }
}

internal object WorkflowTriggerMatcher {
    fun matches(
        spec: TriggerSpec,
        action: String,
        batteryLevel: Int?,
        previousLevel: Int?,
        wifiState: WifiState? = null,
        previousWifiState: WifiState? = null,
        bluetoothAddress: String? = null,
        headsetState: Int? = null,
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
        is TriggerSpec.WifiConnected -> {
            action == ConnectivityManager.CONNECTIVITY_ACTION &&
                wifiState?.connected == true &&
                previousWifiState?.connected != true &&
                (spec.ssid.isNullOrBlank() || spec.ssid == wifiState.ssid)
        }
        is TriggerSpec.WifiDisconnected -> {
            action == ConnectivityManager.CONNECTIVITY_ACTION &&
                wifiState?.connected == false &&
                previousWifiState?.connected == true &&
                (spec.ssid.isNullOrBlank() || spec.ssid == previousWifiState.ssid)
        }
        is TriggerSpec.BluetoothDeviceConnected -> {
            action == BluetoothDevice.ACTION_ACL_CONNECTED &&
                (spec.deviceAddress.isNullOrBlank() || spec.deviceAddress == bluetoothAddress)
        }
        is TriggerSpec.BluetoothDeviceDisconnected -> {
            action == BluetoothDevice.ACTION_ACL_DISCONNECTED &&
                (spec.deviceAddress.isNullOrBlank() || spec.deviceAddress == bluetoothAddress)
        }
        TriggerSpec.HeadphonesPlugged -> action == AudioManager.ACTION_HEADSET_PLUG && headsetState == 1
        TriggerSpec.HeadphonesUnplugged -> action == AudioManager.ACTION_HEADSET_PLUG && headsetState == 0
        else -> false
    }
}
