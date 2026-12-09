package me.rerere.rikkahub.workflow.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.ui.theme.AppShapes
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
    ) { padding ->
        if (workflows.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(24.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = stringResource(R.string.workflows_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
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
}

private fun summary(loaded: WorkflowRepository.Loaded): String {
    val trigger = loaded.definition.trigger::class.simpleName ?: "manual"
    val actions = loaded.definition.actions.size + loaded.definition.nodes.size
    return "$trigger · $actions step(s)"
}
