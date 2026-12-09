package me.rerere.rikkahub.workflow.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.ui.theme.AppShapes
import me.rerere.rikkahub.workflow.model.WorkflowAction
import me.rerere.rikkahub.workflow.model.WorkflowDefinition
import me.rerere.rikkahub.workflow.repository.WorkflowRepository
import me.rerere.rikkahub.workflow.model.TriggerSpec
import me.rerere.rikkahub.workflow.trigger.WorkflowAppMonitor
import me.rerere.rikkahub.workflow.trigger.WorkflowNotificationAccess
import org.koin.androidx.compose.koinViewModel

@Composable
fun WorkflowsScreen(vm: WorkflowsViewModel = koinViewModel()) {
    val workflows by vm.workflows.collectAsStateWithLifecycle()
    val nav = LocalNavController.current
    val context = LocalContext.current
    var accessTick by remember { mutableIntStateOf(0) }
    var showCreate by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val locationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { accessTick++ }
    val notificationAccess = WorkflowNotificationAccess.isEnabled(context)
    val locationGranted = remember(accessTick) {
        androidx.core.content.ContextCompat.checkSelfPermission(
            context,
            android.Manifest.permission.ACCESS_FINE_LOCATION,
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
    }
    val usageGranted = remember(accessTick) { WorkflowAppMonitor.hasUsageAccess(context) }
    val needsNotificationAccess =
        workflows.any { it.definition.trigger is TriggerSpec.NotificationReceived }
    val needsLocation =
        workflows.any {
            it.definition.trigger is TriggerSpec.GeofenceEnter ||
                it.definition.trigger is TriggerSpec.GeofenceExit
        }
    val needsUsage =
        workflows.any {
            it.definition.trigger is TriggerSpec.AppLaunched ||
                it.definition.trigger is TriggerSpec.AppClosed
        }
    val scrollBehavior =
        androidx.compose.material3.TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text(stringResource(R.string.workflows_title)) },
                navigationIcon = { BackButton() },
                scrollBehavior = scrollBehavior,
                colors = CustomColors.topBarColors,
            )
        },
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = CustomColors.topBarColors.containerColor,
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { showCreate = true },
                icon = { Icon(Icons.Rounded.Add, contentDescription = null) },
                text = { Text(stringResource(R.string.workflows_create)) },
            )
        },
    ) { padding ->
        if (workflows.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
            ) {
                Text(
                    text = stringResource(R.string.workflows_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(
                    onClick = { showCreate = true },
                    modifier = Modifier.padding(top = 16.dp),
                ) {
                    Text(stringResource(R.string.workflows_create))
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    top = padding.calculateTopPadding() + 8.dp,
                    bottom = padding.calculateBottomPadding() + 16.dp,
                    start = 16.dp,
                    end = 16.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (needsNotificationAccess && !notificationAccess) {
                    item(key = "notification-access") {
                        Surface(
                            shape = AppShapes.CardLarge,
                            color = MaterialTheme.colorScheme.errorContainer,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Text(
                                    text = stringResource(R.string.workflows_notification_access),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                TextButton(
                                    onClick = { WorkflowNotificationAccess.openSettings(context) },
                                ) {
                                    Text(stringResource(R.string.workflows_notification_access_action))
                                }
                            }
                        }
                    }
                }
                if (needsLocation && !locationGranted) {
                    item(key = "location-access") {
                        Surface(
                            shape = AppShapes.CardLarge,
                            color = MaterialTheme.colorScheme.errorContainer,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Text(
                                    text = stringResource(R.string.workflows_location_access),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                TextButton(
                                    onClick = {
                                        locationPermission.launch(android.Manifest.permission.ACCESS_FINE_LOCATION)
                                    },
                                ) {
                                    Text(stringResource(R.string.workflows_location_access_action))
                                }
                            }
                        }
                    }
                }
                if (needsUsage && !usageGranted) {
                    item(key = "usage-access") {
                        Surface(
                            shape = AppShapes.CardLarge,
                            color = MaterialTheme.colorScheme.errorContainer,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Text(
                                    text = stringResource(R.string.workflows_usage_access),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                TextButton(
                                    onClick = {
                                        runCatching {
                                            context.startActivity(
                                                android.content.Intent(
                                                    android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS,
                                                ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                                            )
                                        }
                                    },
                                ) {
                                    Text(stringResource(R.string.workflows_usage_access_action))
                                }
                            }
                        }
                    }
                }
                items(workflows, key = { it.entity.id }) { loaded ->
                    Surface(
                        onClick = { nav.navigate(Screen.WorkflowDetail(loaded.entity.id)) },
                        shape = AppShapes.CardLarge,
                        color = CustomColors.listItemColors.containerColor,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        ListItem(
                            colors = CustomColors.listItemColors,
                            headlineContent = { Text(loaded.entity.name) },
                            supportingContent = {
                                Text(
                                    text = summary(loaded),
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 2,
                                )
                            },
                            trailingContent = {
                                Switch(
                                    checked = loaded.entity.enabled,
                                    onCheckedChange = { vm.setEnabled(loaded.entity.id, it) },
                                )
                            },
                        )
                    }
                }
            }
        }
    }

    if (showCreate) {
        CreateWorkflowDialog(
            onDismiss = { showCreate = false },
            onCreate = { definition ->
                scope.launch {
                    val bound = if (definition.authoringAssistantId == null) {
                        definition.copy(
                            authoringAssistantId = vm.assistantsWithWorkflows()
                                .firstOrNull()?.id?.toString(),
                        )
                    } else definition
                    vm.save(bound)
                    showCreate = false
                }
            },
        )
    }
}

@Composable
private fun summary(loaded: WorkflowRepository.Loaded): String {
    val steps = loaded.definition.actions.size + loaded.definition.nodes.size
    val trigger = stringResource(
        R.string.workflows_summary_line,
        workflowTriggerLabel(loaded.definition.trigger),
        steps,
    )
    val last = loaded.entity.lastRunAtMs
    val run = if (last == null) {
        stringResource(R.string.workflows_list_never_run)
    } else {
        val time = java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault())
            .format(java.util.Date(last))
        stringResource(
            R.string.workflows_list_last_run,
            workflowRunStatusLabel(loaded.entity.lastRunStatus),
            time,
        )
    }
    return "$trigger\n$run"
}

@Composable
private fun CreateWorkflowDialog(
    onDismiss: () -> Unit,
    onCreate: (WorkflowDefinition) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var daily by remember { mutableStateOf(false) }
    var time by remember { mutableStateOf("08:00") }
    var tool by remember { mutableStateOf("get_time_info") }
    var args by remember { mutableStateOf("{}") }
    var error by remember { mutableStateOf<String?>(null) }
    val nameRequired = stringResource(R.string.workflow_error_name)
    val toolRequired = stringResource(R.string.workflow_error_tool)
    val timeRequired = stringResource(R.string.workflow_error_time)
    val jsonRequired = stringResource(R.string.workflow_error_json)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.workflows_create)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.workflows_create_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !daily,
                        onClick = { daily = false },
                        label = { Text(stringResource(R.string.workflows_create_manual)) },
                    )
                    FilterChip(
                        selected = daily,
                        onClick = { daily = true },
                        label = { Text(stringResource(R.string.workflows_create_daily)) },
                    )
                }
                if (daily) {
                    OutlinedTextField(
                        value = time,
                        onValueChange = { time = it },
                        label = { Text(stringResource(R.string.workflows_create_time)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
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
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                )
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (name.isBlank()) {
                        error = nameRequired
                        return@TextButton
                    }
                    if (tool.isBlank()) {
                        error = toolRequired
                        return@TextButton
                    }
                    if (daily && runCatching { java.time.LocalTime.parse(time) }.isFailure) {
                        error = timeRequired
                        return@TextButton
                    }
                    val parsed = runCatching { Json.parseToJsonElement(args) as? JsonObject }
                        .getOrNull()
                    if (parsed == null) {
                        error = jsonRequired
                        return@TextButton
                    }
                    onCreate(
                        WorkflowDefinition(
                            id = java.util.UUID.randomUUID().toString(),
                            name = name.trim(),
                            enabled = true,
                            trigger = if (daily) {
                                TriggerSpec.TimeCron(timeOfDay = time.trim())
                            } else {
                                TriggerSpec.Manual
                            },
                            actions = listOf(
                                WorkflowAction(
                                    tool = tool.trim(),
                                    args = parsed,
                                    timeoutSeconds = 60,
                                ),
                            ),
                        ),
                    )
                },
            ) { Text(stringResource(R.string.workflows_create_confirm)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
        },
    )
}
