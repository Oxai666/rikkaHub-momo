package me.rerere.rikkahub.workflow.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material3.Switch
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
import me.rerere.rikkahub.workflow.model.ConditionSpec
import me.rerere.rikkahub.workflow.model.TriggerSpec
import me.rerere.rikkahub.workflow.model.WorkflowAction
import me.rerere.rikkahub.workflow.model.WorkflowDefinition
import org.koin.androidx.compose.koinViewModel
import java.time.LocalTime

private data class TriggerChoice(
    val key: String,
    val labelRes: Int,
    val factory: () -> TriggerSpec,
)

private val TRIGGER_CHOICES = listOf(
    TriggerChoice("manual", R.string.workflow_trigger_manual, { TriggerSpec.Manual }),
    TriggerChoice("daily", R.string.workflow_trigger_daily, { TriggerSpec.TimeCron(timeOfDay = "08:00") }),
    TriggerChoice("power_connected", R.string.workflow_trigger_power_connected, { TriggerSpec.PowerConnected }),
    TriggerChoice("power_disconnected", R.string.workflow_trigger_power_disconnected, { TriggerSpec.PowerDisconnected }),
    TriggerChoice("battery_below", R.string.workflow_trigger_battery_below_short, { TriggerSpec.BatteryBelow(20) }),
    TriggerChoice("battery_above", R.string.workflow_trigger_battery_above_short, { TriggerSpec.BatteryAbove(80) }),
    TriggerChoice("wifi_connected", R.string.workflow_trigger_wifi_connected, { TriggerSpec.WifiConnected() }),
    TriggerChoice("wifi_disconnected", R.string.workflow_trigger_wifi_disconnected, { TriggerSpec.WifiDisconnected() }),
    TriggerChoice("notification", R.string.workflow_trigger_notification, { TriggerSpec.NotificationReceived() }),
    TriggerChoice("boot", R.string.workflow_trigger_boot, { TriggerSpec.BootCompleted }),
    TriggerChoice("screen_on", R.string.workflow_trigger_screen_on, { TriggerSpec.ScreenOn }),
    TriggerChoice("screen_off", R.string.workflow_trigger_screen_off, { TriggerSpec.ScreenOff }),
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
    var assistants by remember { mutableStateOf<List<me.rerere.rikkahub.data.model.Assistant>>(emptyList()) }
    var assistantId by remember { mutableStateOf<String?>(null) }
    var showAssistantMenu by remember { mutableStateOf(false) }
    val actions = remember { mutableStateListOf<WorkflowAction>() }
    val conditions = remember { mutableStateListOf<ConditionSpec>() }
    var editingCondition by remember { mutableStateOf<ConditionSpec?>(null) }
    var addingCondition by remember { mutableStateOf(false) }
    var editingAction by remember { mutableStateOf<WorkflowAction?>(null) }
    var addingAction by remember { mutableStateOf(false) }
    var showTriggerMenu by remember { mutableStateOf(false) }
    var showConversationDialog by remember { mutableStateOf(false) }
    var recentConversations by remember { mutableStateOf<List<me.rerere.rikkahub.data.model.Conversation>>(emptyList()) }
    var conversationSendAllowed by remember { mutableStateOf(false) }

    LaunchedEffect(showConversationDialog) {
        if (showConversationDialog) {
            recentConversations = runCatching { vm.recentConversations() }.getOrDefault(emptyList())
        }
    }

    LaunchedEffect(workflowId, actions.size) {
        conversationSendAllowed = vm.isConversationSendAllowed()
    }

    LaunchedEffect(workflowId) {
        val item = vm.get(workflowId) ?: return@LaunchedEffect
        loaded = item
        name = item.definition.name
        description = item.definition.description.orEmpty()
        trigger = item.definition.trigger
        actions.clear()
        actions.addAll(item.definition.actions)
        conditions.clear()
        conditions.addAll(item.definition.conditions)
        assistants = vm.assistantsWithWorkflows()
        assistantId = item.definition.authoringAssistantId
            ?: assistants.firstOrNull()?.id?.toString()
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
                            conditions = conditions.toList(),
                            authoringAssistantId = assistantId,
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
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.workflows_execution_assistant),
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            text = assistants.firstOrNull { it.id.toString() == assistantId }?.name
                                ?: stringResource(R.string.workflows_no_workflow_assistant),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    androidx.compose.foundation.layout.Box {
                        TextButton(onClick = { showAssistantMenu = true }) {
                            Text(stringResource(R.string.workflows_change))
                        }
                        DropdownMenu(
                            expanded = showAssistantMenu,
                            onDismissRequest = { showAssistantMenu = false },
                        ) {
                            assistants.forEach { assistant ->
                                DropdownMenuItem(
                                    text = { Text(assistant.name) },
                                    onClick = {
                                        assistantId = assistant.id.toString()
                                        showAssistantMenu = false
                                    },
                                )
                            }
                        }
                    }
                }
            }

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
                                        text = { Text(stringResource(choice.labelRes)) },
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

            Text(
                text = stringResource(R.string.workflows_edit_conditions),
                style = MaterialTheme.typography.titleSmall,
            )
            conditions.forEachIndexed { index, condition ->
                Surface(
                    shape = AppShapes.CardMedium,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    ) {
                        Text(
                            text = conditionLabel(condition),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { editingCondition = condition }) {
                            Text(stringResource(R.string.workflows_canvas_edit))
                        }
                        TextButton(onClick = { conditions.removeAt(index) }) {
                            Text("×", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
            Button(onClick = { addingCondition = true }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.workflows_edit_add_condition))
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
                Button(
                    onClick = { showConversationDialog = true },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.workflows_edit_add_conversation_message))
                }
                if (actions.any { it.tool == WorkflowsViewModel.CONVERSATION_SEND_TOOL }) {
                    Surface(
                        shape = AppShapes.CardMedium,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.workflows_allow_background_send),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                Text(
                                    text = stringResource(R.string.workflows_allow_background_send_desc),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(
                                checked = conversationSendAllowed,
                                onCheckedChange = { allowed ->
                                    conversationSendAllowed = allowed
                                    scope.launch { vm.setConversationSendAllowed(allowed) }
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    if (showConversationDialog) {
        ConversationMessageDialog(
            conversations = recentConversations,
            onDismiss = { showConversationDialog = false },
            onSave = { action ->
                actions.add(action)
                showConversationDialog = false
            },
        )
    }

    if (addingCondition || editingCondition != null) {
        ConditionDialog(
            condition = editingCondition,
            onDismiss = { addingCondition = false; editingCondition = null },
            onSave = { condition, isNew ->
                if (isNew) conditions.add(condition)
                else {
                    val index = conditions.indexOf(editingCondition)
                    if (index >= 0) conditions[index] = condition
                }
                addingCondition = false
                editingCondition = null
            },
        )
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
private fun ConversationMessageDialog(
    conversations: List<me.rerere.rikkahub.data.model.Conversation>,
    onDismiss: () -> Unit,
    onSave: (WorkflowAction) -> Unit,
) {
    var selectedId by remember { mutableStateOf(conversations.firstOrNull()?.id?.toString()) }
    var message by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val messageRequired = stringResource(R.string.workflow_error_message_required)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.workflows_edit_add_conversation_message)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.workflows_edit_pick_conversation),
                    style = MaterialTheme.typography.labelMedium,
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 220.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    conversations.take(20).forEach { conversation ->
                        Surface(
                            onClick = { selectedId = conversation.id.toString() },
                            shape = AppShapes.CardSmall,
                            color = if (selectedId == conversation.id.toString()) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceContainer
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text(conversation.title.ifBlank { "未命名对话" }, style = MaterialTheme.typography.bodySmall)
                                Text(
                                    conversation.id.toString(),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
                OutlinedTextField(
                    value = message,
                    onValueChange = { message = it },
                    label = { Text(stringResource(R.string.workflows_edit_message)) },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val id = selectedId
                if (id == null) {
                    error = "请选择一个对话"
                    return@TextButton
                }
                if (message.isBlank()) {
                    error = messageRequired
                    return@TextButton
                }
                onSave(
                    WorkflowAction(
                        tool = "conversation_send_message",
                        args = kotlinx.serialization.json.buildJsonObject {
                            put("conversation_id", kotlinx.serialization.json.JsonPrimitive(id))
                            put("message", kotlinx.serialization.json.JsonPrimitive(message.trim()))
                        },
                    ),
                )
            }) { Text(stringResource(R.string.workflows_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
        },
    )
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
                label = { Text(stringResource(R.string.workflow_field_threshold)) },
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
                label = { Text(stringResource(R.string.workflow_field_threshold)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        is TriggerSpec.WifiConnected -> {
            var ssid by remember(trigger) { mutableStateOf(trigger.ssid.orEmpty()) }
            OutlinedTextField(
                value = ssid,
                onValueChange = { ssid = it; onChange(trigger.copy(ssid = it.ifBlank { null })) },
                label = { Text(stringResource(R.string.workflow_field_ssid_optional)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        is TriggerSpec.WifiDisconnected -> {
            var ssid by remember(trigger) { mutableStateOf(trigger.ssid.orEmpty()) }
            OutlinedTextField(
                value = ssid,
                onValueChange = { ssid = it; onChange(trigger.copy(ssid = it.ifBlank { null })) },
                label = { Text(stringResource(R.string.workflow_field_ssid_optional)) },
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
                label = { Text(stringResource(R.string.workflow_field_package_optional)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = contains,
                onValueChange = { contains = it; onChange(trigger.copy(textContains = it.ifBlank { null })) },
                label = { Text(stringResource(R.string.workflow_field_text_optional)) },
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
    val toolRequired = stringResource(R.string.workflow_error_tool)
    val jsonRequired = stringResource(R.string.workflow_error_json)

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
                    error = toolRequired
                    return@TextButton
                }
                val parsed = runCatching { Json.parseToJsonElement(args) as? JsonObject }.getOrNull()
                if (parsed == null) {
                    error = jsonRequired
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

@Composable
private fun triggerLabel(trigger: TriggerSpec): String = workflowTriggerLabel(trigger)

private data class ConditionChoice(
    val labelRes: Int,
    val factory: () -> ConditionSpec,
)

private val CONDITION_CHOICES = listOf(
    ConditionChoice(R.string.condition_time_between) { ConditionSpec.TimeBetween("22:00", "06:00") },
    ConditionChoice(R.string.condition_after_sunset) { ConditionSpec.TimeAfterSunset() },
    ConditionChoice(R.string.condition_before_sunrise) { ConditionSpec.TimeBeforeSunrise() },
    ConditionChoice(R.string.condition_day_of_week) { ConditionSpec.DayOfWeekIn(listOf(1, 2, 3, 4, 5)) },
    ConditionChoice(R.string.condition_wifi_is) { ConditionSpec.WifiSsidIs("") },
    ConditionChoice(R.string.condition_wifi_in) { ConditionSpec.WifiSsidIn(emptyList()) },
    ConditionChoice(R.string.condition_battery_above) { ConditionSpec.BatteryAbove(80) },
    ConditionChoice(R.string.condition_battery_below) { ConditionSpec.BatteryBelow(20) },
    ConditionChoice(R.string.condition_is_charging) { ConditionSpec.IsCharging() },
    ConditionChoice(R.string.condition_is_not_charging) { ConditionSpec.IsNotCharging() },
    ConditionChoice(R.string.condition_foreground_is) { ConditionSpec.ForegroundAppIs("") },
    ConditionChoice(R.string.condition_foreground_in) { ConditionSpec.ForegroundAppIn(emptyList()) },
    ConditionChoice(R.string.condition_screen_on) { ConditionSpec.ScreenIsOn() },
    ConditionChoice(R.string.condition_screen_off) { ConditionSpec.ScreenIsOff() },
)

@Composable
private fun ConditionDialog(
    condition: ConditionSpec?,
    onDismiss: () -> Unit,
    onSave: (ConditionSpec, Boolean) -> Unit,
) {
    var current by remember {
        mutableStateOf(condition ?: ConditionSpec.TimeBetween("22:00", "06:00"))
    }
    var showMenu by remember { mutableStateOf(false) }
    val typeLabel = conditionLabel(current)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (condition == null) stringResource(R.string.workflows_edit_add_condition)
                else stringResource(R.string.workflows_canvas_edit),
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                androidx.compose.foundation.layout.Box {
                    TextButton(onClick = { showMenu = true }) {
                        Text(typeLabel)
                    }
                    DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                        CONDITION_CHOICES.forEach { choice ->
                            DropdownMenuItem(
                                text = { Text(stringResource(choice.labelRes)) },
                                onClick = {
                                    val invert = current.invert
                                    current = choice.factory().withInvert(invert)
                                    showMenu = false
                                },
                            )
                        }
                    }
                }
                ConditionFields(current) { current = it }
                Row(
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(stringResource(R.string.condition_invert), modifier = Modifier.weight(1f))
                    Switch(
                        checked = current.invert,
                        onCheckedChange = { current = current.withInvert(it) },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(current, condition == null) }) {
                Text(stringResource(R.string.workflows_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
        },
    )
}

@Composable
private fun ConditionFields(condition: ConditionSpec, onChange: (ConditionSpec) -> Unit) {
    when (condition) {
        is ConditionSpec.TimeBetween -> {
            OutlinedTextField(
                value = condition.start,
                onValueChange = { onChange(condition.copy(start = it)) },
                label = { Text(stringResource(R.string.condition_start_time)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = condition.end,
                onValueChange = { onChange(condition.copy(end = it)) },
                label = { Text(stringResource(R.string.condition_end_time)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        is ConditionSpec.TimeAfterSunset -> {
            OutlinedTextField(
                value = condition.offsetMinutes.toString(),
                onValueChange = { it.toIntOrNull()?.let { v -> onChange(condition.copy(offsetMinutes = v)) } },
                label = { Text(stringResource(R.string.condition_offset_minutes)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        is ConditionSpec.TimeBeforeSunrise -> {
            OutlinedTextField(
                value = condition.offsetMinutes.toString(),
                onValueChange = { it.toIntOrNull()?.let { v -> onChange(condition.copy(offsetMinutes = v)) } },
                label = { Text(stringResource(R.string.condition_offset_minutes)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        is ConditionSpec.DayOfWeekIn -> {
            OutlinedTextField(
                value = condition.days.joinToString(","),
                onValueChange = { text ->
                    onChange(condition.copy(days = text.split(',').mapNotNull { it.trim().toIntOrNull() }.filter { it in 1..7 }))
                },
                label = { Text(stringResource(R.string.condition_days)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        is ConditionSpec.WifiSsidIs -> {
            OutlinedTextField(
                value = condition.ssid,
                onValueChange = { onChange(condition.copy(ssid = it)) },
                label = { Text("SSID") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        is ConditionSpec.WifiSsidIn -> {
            OutlinedTextField(
                value = condition.ssids.joinToString(","),
                onValueChange = { onChange(condition.copy(ssids = it.split(',').map(String::trim).filter(String::isNotBlank))) },
                label = { Text("SSID") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        is ConditionSpec.BatteryAbove -> {
            OutlinedTextField(
                value = condition.percent.toString(),
                onValueChange = { it.toIntOrNull()?.takeIf { v -> v in 1..100 }?.let { v -> onChange(condition.copy(percent = v)) } },
                label = { Text(stringResource(R.string.condition_percent)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        is ConditionSpec.BatteryBelow -> {
            OutlinedTextField(
                value = condition.percent.toString(),
                onValueChange = { it.toIntOrNull()?.takeIf { v -> v in 1..100 }?.let { v -> onChange(condition.copy(percent = v)) } },
                label = { Text(stringResource(R.string.condition_percent)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        is ConditionSpec.ForegroundAppIs -> {
            OutlinedTextField(
                value = condition.packageName,
                onValueChange = { onChange(condition.copy(packageName = it)) },
                label = { Text(stringResource(R.string.condition_package)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        is ConditionSpec.ForegroundAppIn -> {
            OutlinedTextField(
                value = condition.packageNames.joinToString(","),
                onValueChange = { onChange(condition.copy(packageNames = it.split(',').map(String::trim).filter(String::isNotBlank))) },
                label = { Text(stringResource(R.string.condition_package)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        is ConditionSpec.IsCharging,
        is ConditionSpec.IsNotCharging,
        is ConditionSpec.ScreenIsOn,
        is ConditionSpec.ScreenIsOff,
        -> Text(
            stringResource(R.string.condition_no_parameters),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun ConditionSpec.withInvert(value: Boolean): ConditionSpec = when (this) {
    is ConditionSpec.TimeBetween -> copy(invert = value)
    is ConditionSpec.TimeAfterSunset -> copy(invert = value)
    is ConditionSpec.TimeBeforeSunrise -> copy(invert = value)
    is ConditionSpec.DayOfWeekIn -> copy(invert = value)
    is ConditionSpec.WifiSsidIs -> copy(invert = value)
    is ConditionSpec.WifiSsidIn -> copy(invert = value)
    is ConditionSpec.BatteryAbove -> copy(invert = value)
    is ConditionSpec.BatteryBelow -> copy(invert = value)
    is ConditionSpec.IsCharging -> copy(invert = value)
    is ConditionSpec.IsNotCharging -> copy(invert = value)
    is ConditionSpec.ForegroundAppIs -> copy(invert = value)
    is ConditionSpec.ForegroundAppIn -> copy(invert = value)
    is ConditionSpec.ScreenIsOn -> copy(invert = value)
    is ConditionSpec.ScreenIsOff -> copy(invert = value)
}

@Composable
private fun conditionLabel(condition: ConditionSpec): String {
    val base = when (condition) {
        is ConditionSpec.TimeBetween -> stringResource(R.string.condition_time_between)
        is ConditionSpec.TimeAfterSunset -> stringResource(R.string.condition_after_sunset)
        is ConditionSpec.TimeBeforeSunrise -> stringResource(R.string.condition_before_sunrise)
        is ConditionSpec.DayOfWeekIn -> stringResource(R.string.condition_day_of_week)
        is ConditionSpec.WifiSsidIs -> stringResource(R.string.condition_wifi_is)
        is ConditionSpec.WifiSsidIn -> stringResource(R.string.condition_wifi_in)
        is ConditionSpec.BatteryAbove -> stringResource(R.string.condition_battery_above)
        is ConditionSpec.BatteryBelow -> stringResource(R.string.condition_battery_below)
        is ConditionSpec.IsCharging -> stringResource(R.string.condition_is_charging)
        is ConditionSpec.IsNotCharging -> stringResource(R.string.condition_is_not_charging)
        is ConditionSpec.ForegroundAppIs -> stringResource(R.string.condition_foreground_is)
        is ConditionSpec.ForegroundAppIn -> stringResource(R.string.condition_foreground_in)
        is ConditionSpec.ScreenIsOn -> stringResource(R.string.condition_screen_on)
        is ConditionSpec.ScreenIsOff -> stringResource(R.string.condition_screen_off)
    }
    return if (condition.invert) stringResource(R.string.condition_inverted_prefix, base) else base
}
