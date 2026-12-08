package me.rerere.rikkahub.ui.pages.setting.root

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.root.RootDiagnostics
import me.rerere.rikkahub.data.root.RootDiagnostics.PhantomLimitState
import me.rerere.rikkahub.data.root.RootDiagnostics.PhantomLimitStatus
import me.rerere.rikkahub.data.pty.RootPtySessionRegistry
import org.koin.compose.koinInject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Root 页的保活与诊断区。
 *
 * 真正的保活是 RootPtyForegroundService + WakeLock；这里只提供服务状态之外的系统配置入口：
 * 电池优化豁免、OEM 自启动页、Android 12 Phantom Process 限制。
 */
@Composable
fun RootKeepAliveSection(rootAvailable: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var batteryExempt by remember { mutableStateOf(RootDiagnostics.isIgnoringBatteryOptimizations(context)) }
    var phantom by remember { mutableStateOf<PhantomLimitStatus?>(null) }
    var phantomBusy by remember { mutableStateOf(false) }
    var phantomMessage by remember { mutableStateOf<String?>(null) }
    val romLabel = remember { RootDiagnostics.romLabel() }
    val registry: RootPtySessionRegistry = koinInject()
    val auditEntries by registry.auditLog.entries.collectAsStateWithLifecycle()
    val timeFormat = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        batteryExempt = RootDiagnostics.isIgnoringBatteryOptimizations(context)
    }

    LaunchedEffect(rootAvailable) {
        if (rootAvailable) {
            phantomBusy = true
            phantom = withContext(Dispatchers.IO) { RootDiagnostics.queryPhantomLimit() }
            phantomBusy = false
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(R.string.setting_root_keepalive_title),
            style = MaterialTheme.typography.titleSmall,
        )
        OutlinedButton(
            onClick = {
                if (!batteryExempt) {
                    RootDiagnostics.requestIgnoreBatteryOptimizations(context)
                } else {
                    RootDiagnostics.openAppDetails(context)
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                if (batteryExempt) stringResource(R.string.setting_root_battery_exempt)
                else stringResource(R.string.setting_root_battery_not_exempt)
            )
        }
        if (romLabel != null) {
            OutlinedButton(
                onClick = { RootDiagnostics.openAutostartSettings(context) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.setting_root_oem_autostart, romLabel))
            }
        }

        if (rootAvailable) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        if (!phantomBusy) {
                            scope.launch {
                                phantomBusy = true
                                phantomMessage = null
                                phantom = withContext(Dispatchers.IO) { RootDiagnostics.queryPhantomLimit() }
                                phantomBusy = false
                            }
                        }
                    },
                    enabled = !phantomBusy,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(R.string.setting_root_phantom_query))
                }
                Button(
                    onClick = {
                        if (!phantomBusy) {
                            scope.launch {
                                phantomBusy = true
                                phantomMessage = null
                                val ok = withContext(Dispatchers.IO) { RootDiagnostics.removePhantomLimit() }
                                phantom = withContext(Dispatchers.IO) { RootDiagnostics.queryPhantomLimit() }
                                phantomBusy = false
                                if (!ok) {
                                    phantomMessage = context.getString(R.string.setting_root_phantom_failed)
                                }
                            }
                        }
                    },
                    enabled = !phantomBusy && phantom?.state != PhantomLimitState.REMOVED &&
                        phantom?.state != PhantomLimitState.UNSUPPORTED,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        if (phantomBusy) stringResource(R.string.setting_root_phantom_busy)
                        else stringResource(R.string.setting_root_phantom_remove)
                    )
                }
            }
            phantom?.let { status ->
                Text(
                    text = when (status.state) {
                        PhantomLimitState.REMOVED -> stringResource(R.string.setting_root_phantom_removed)
                        PhantomLimitState.ACTIVE -> stringResource(R.string.setting_root_phantom_active)
                        PhantomLimitState.UNSUPPORTED -> stringResource(R.string.setting_root_phantom_unsupported)
                        PhantomLimitState.UNAVAILABLE -> stringResource(R.string.setting_root_phantom_unavailable)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (status.state == PhantomLimitState.REMOVED) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
                if (status.details.isNotBlank()) {
                    Text(
                        text = status.details,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            phantomMessage?.let { message ->
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Text(
                text = stringResource(R.string.setting_root_phantom_adb_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = RootDiagnostics.PHANTOM_ADB_COMMAND,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Text(
                text = stringResource(R.string.setting_root_audit_title),
                style = MaterialTheme.typography.titleSmall,
            )
            auditEntries.takeLast(5).forEach { entry ->
                Text(
                    text = "${timeFormat.format(Date(entry.timestampMillis))}  ${entry.action}  ${entry.sessionId}  ${entry.detail}",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (auditEntries.isNotEmpty()) {
                TextButton(onClick = { scope.launch { registry.auditLog.clear() } }) {
                    Text(stringResource(R.string.setting_root_audit_clear))
                }
            }
        }
    }
}
