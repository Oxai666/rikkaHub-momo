package me.rerere.rikkahub.workflow.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import me.rerere.rikkahub.R
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.theme.AppShapes
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.workflow.model.TriggerSpec
import me.rerere.rikkahub.workflow.model.WorkflowAction
import me.rerere.rikkahub.workflow.model.WorkflowDefinition
import org.koin.androidx.compose.koinViewModel
import java.time.LocalTime

private data class TriggerChoice(
    val key: String,
    val label: String,
    val factory: () -> TriggerSpec,
)

private val TRIGGER_CHOICES = listOf(
    TriggerChoice("manual", "Manual", { TriggerSpec.Manual }),
    TriggerChoice("daily", "Every day", { TriggerSpec.TimeCron(timeOfDay = "08:00") }),
    TriggerChoice("power_connected", "Charger connected", { TriggerSpec.PowerConnected }),
    TriggerChoice("power_disconnected", "Charger disconnected", { TriggerSpec.PowerDisconnected }),
    TriggerChoice("battery_below", "Battery below", { TriggerSpec.BatteryBelow(20) }),
    TriggerChoice("battery_above", "Battery above", { TriggerSpec.BatteryAbove(80) }),
    TriggerChoice("wifi_connected", "WiFi connected", { TriggerSpec.WifiConnected() }),
    TriggerChoice("wifi_disconnected", "WiFi disconnected", { TriggerSpec.WifiDisconnected() }),
    TriggerChoice("notification", "Notification received", { TriggerSpec.NotificationReceived() }),
    TriggerChoice("boot", "Device booted", { TriggerSpec.BootCompleted }),
    TriggerChoice("screen_on", "Screen on", { TriggerSpec.ScreenOn }),
    TriggerChoice("screen_off", "Screen off", { TriggerSpec.ScreenOff }),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkflowEditorScreen(
    workflowId: String,
    vm: WorkflowsViewModel = koinViewModel(),
) {
    val nav = LocalNavController.current
    val scope = rememberCoroutineScope()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    var loaded by remember { mutableStateOf<me.rerere.rikkahub.workflow.repository.WorkflowRepository.Loaded?>(null) }
    var name by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var trigger by remember { mutableStateOf<TriggerSpec>(TriggerSpec.Manual) }
    val actions = remember { mutableStateListOf<WorkflowAction>() }
    var editingAction by remember { mutableStateOf<WorkflowAction?>(null) }
    var addingAction by remember { mutableStateOf(false) }
    var showTriggerMenu by remember { mutableStateOf(false) }

    LaunchedEffect(workflowId) {
        val item = vm.get(workflowId) ?: return@LaunchedEffect
        loaded = item
        name = item.definition.name
        description = item.definition.description.orEmpty()
        trigger = item.definition.trigger
        actions.clear()
        actions.addAll(item.definition.actions)
    }

    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text(stringResource(R.string.workflows_edit)) },
                navigationIcon = { BackButton() },
                actions = {
                    TextButton(onClick = {
                        val item = loaded ?: return@TextButton
                        if (name.isBlank()) return@TextButton
                        val definition = item.definition.copy(
                            name = name.trim(),
                            description = description.trim().ifBlank { null },
                            trigger = trigger,
                            actions = actions.toList(),
                            updatedAtMs = System.currentTimeMillis(),
                        )
                        scope.launch {
                            vm.save(definition)
                            nav.popBackStack()
                        }
                    }) {
                        Text(stringResource(R.string.workflows_save))
                    }
                },
                scrollBehavior = scrollBehavior,
                colors = CustomColors.topBarColors,
            )
        },
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = CustomColors.topBarColors.containerColor,
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(stringResource(R.string.workflows_create_name)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = description,
                onValueChange = { description = it },
                label = { Text(stringResource(R.string.workflows_edit_description)) },
                modifier = Modifier.fillMaxWidth(),
            )

            Surface(
                shape = AppShapes.CardLarge,
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Text(
                            text = stringResource(R.string.workflows_edit_trigger),
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.weight(1f),
                        )
                        androidx.compose.foundation.layout.Box {
                            TextButton(onClick = { showTriggerMenu = true }) {
                                Text(triggerLabel(trigger))
                            }
                            DropdownMenu(
                                expanded = showTriggerMenu,
                                onDismissRequest = { showTriggerMenu = false },
                            ) {
                                TRIGGER_CHOICES.forEach { choice ->
                                    DropdownMenuItem(
                                        text = { Text(choice.label) },
                                        onClick = {
                                            trigger = choice.factory()
                                            showTriggerMenu = false
                                        },
                                    )
                                }
                            }
                        }
                    }
                    TriggerFields(trigger) { trigger = it }
                }
            }

            if (loaded?.definition?.nodes?.isNotEmpty() == true) {
                Text(
                    text = stringResource(R.string.workflows_edit_graph_notice),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Text(
                    text = stringResource(R.string.workflows_edit_actions),
                    style = MaterialTheme.typography.titleSmall,
                )
                actions.forEachIndexed { index, action ->
                    Surface(
                        shape = AppShapes.CardMedium,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(action.tool, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    action.args.toString(),
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                )
                            }
                            TextButton(onClick = { editingAction = action }) {
                                Text(stringResource(R.string.workflows_canvas_edit))
                            }
                            TextButton(onClick = { actions.removeAt(index) }) {
                                Text("×", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
                Button(onClick = { addingAction = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.workflows_edit_add_action))
                }
            }
        }
    }

    if (addingAction || editingAction != null) {
        ActionDialog(
            action = editingAction,
            onDismiss = { addingAction = false; editingAction = null },
            onSave = { action, isNew ->
                if (isNew) actions.add(action)
                else {
                    val index = actions.indexOf(editingAction)
                    if (index >= 0) actions[index] = action
                }
                addingAction = false
                editingAction = null
            },
        )
    }
}

@Composable
private fun TriggerFields(trigger: TriggerSpec, onChange: (TriggerSpec) -> Unit) {
    when (trigger) {
        is TriggerSpec.TimeCron -> {
            var time by remember(trigger) { mutableStateOf(trigger.timeOfDay ?: "08:00") }
            OutlinedTextField(
                value = time,
                onValueChange = {
                    time = it
                    runCatching { LocalTime.parse(it) }.getOrNull()?.let { parsed ->
                        onChange(trigger.copy(timeOfDay = parsed.toString(), cron = null))
                    }
                },
                label = { Text(stringResource(R.string.workflows_create_time)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        is TriggerSpec.BatteryBelow -> {
            var value by remember(trigger) { mutableStateOf(trigger.thresholdPercent.toString()) }
            OutlinedTextField(
                value = value,
                onValueChange = {
                    value = it
                    it.toIntOrNull()?.takeIf { v -> v in 1..100 }?.let { v ->
                        onChange(trigger.copy(thresholdPercent = v))
                    }
                },
                label = { Text("threshold %") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        is TriggerSpec.BatteryAbove -> {
            var value by remember(trigger) { mutableStateOf(trigger.thresholdPercent.toString()) }
            OutlinedTextField(
                value = value,
                onValueChange = {
                    value = it
                    it.toIntOrNull()?.takeIf { v -> v in 1..100 }?.let { v ->
                        onChange(trigger.copy(thresholdPercent = v))
                    }
                },
                label = { Text("threshold %") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        is TriggerSpec.WifiConnected -> {
            var ssid by remember(trigger) { mutableStateOf(trigger.ssid.orEmpty()) }
            OutlinedTextField(
                value = ssid,
                onValueChange = { ssid = it; onChange(trigger.copy(ssid = it.ifBlank { null })) },
                label = { Text("SSID (optional)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        is TriggerSpec.WifiDisconnected -> {
            var ssid by remember(trigger) { mutableStateOf(trigger.ssid.orEmpty()) }
            OutlinedTextField(
                value = ssid,
                onValueChange = { ssid = it; onChange(trigger.copy(ssid = it.ifBlank { null })) },
                label = { Text("SSID (optional)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        is TriggerSpec.NotificationReceived -> {
            var packageName by remember(trigger) { mutableStateOf(trigger.packageName.orEmpty()) }
            var contains by remember(trigger) { mutableStateOf(trigger.textContains.orEmpty()) }
            OutlinedTextField(
                value = packageName,
                onValueChange = { packageName = it; onChange(trigger.copy(packageName = it.ifBlank { null })) },
                label = { Text("package (optional)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = contains,
                onValueChange = { contains = it; onChange(trigger.copy(textContains = it.ifBlank { null })) },
                label = { Text("text contains (optional)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        else -> Text(
            text = triggerLabel(trigger),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ActionDialog(
    action: WorkflowAction?,
    onDismiss: () -> Unit,
    onSave: (WorkflowAction, Boolean) -> Unit,
) {
    var tool by remember { mutableStateOf(action?.tool.orEmpty()) }
    var args by remember { mutableStateOf(action?.args?.toString() ?: "{}") }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (action == null) stringResource(R.string.workflows_edit_add_action) else stringResource(R.string.workflows_canvas_edit)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = tool,
                    onValueChange = { tool = it },
                    label = { Text(stringResource(R.string.workflows_create_tool)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = args,
                    onValueChange = { args = it },
                    label = { Text(stringResource(R.string.workflows_create_args)) },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (tool.isBlank()) {
                    error = "tool is required"
                    return@TextButton
                }
                val parsed = runCatching { Json.parseToJsonElement(args) as? JsonObject }.getOrNull()
                if (parsed == null) {
                    error = "args must be a JSON object"
                    return@TextButton
                }
                onSave(WorkflowAction(tool = tool.trim(), args = parsed), action == null)
            }) { Text(stringResource(R.string.workflows_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
        },
    )
}

private fun triggerLabel(trigger: TriggerSpec): String = when (trigger) {
    TriggerSpec.Manual -> "Manual"
    is TriggerSpec.TimeCron -> trigger.timeOfDay?.let { "Daily $it" } ?: "Cron"
    TriggerSpec.PowerConnected -> "Charger connected"
    TriggerSpec.PowerDisconnected -> "Charger disconnected"
    is TriggerSpec.BatteryBelow -> "Battery < ${trigger.thresholdPercent}%"
    is TriggerSpec.BatteryAbove -> "Battery > ${trigger.thresholdPercent}%"
    is TriggerSpec.WifiConnected -> "WiFi connected"
    is TriggerSpec.WifiDisconnected -> "WiFi disconnected"
    is TriggerSpec.NotificationReceived -> "Notification"
    TriggerSpec.BootCompleted -> "Boot"
    TriggerSpec.ScreenOn -> "Screen on"
    TriggerSpec.ScreenOff -> "Screen off"
    else -> trigger::class.simpleName ?: "Trigger"
}
