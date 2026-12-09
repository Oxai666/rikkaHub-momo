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
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import me.rerere.rikkahub.R
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.workflow.model.WorkflowJson
import me.rerere.rikkahub.workflow.model.WorkflowRun
import me.rerere.rikkahub.workflow.repository.WorkflowRepository
import me.rerere.rikkahub.workflow.tools.WorkflowApprovalRenderer
import org.koin.androidx.compose.koinViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun WorkflowDetailScreen(
    workflowId: String,
    vm: WorkflowsViewModel = koinViewModel(),
) {
    val nav = LocalNavController.current
    val scope = rememberCoroutineScope()
    var loaded by remember { mutableStateOf<WorkflowRepository.Loaded?>(null) }
    var history by remember { mutableStateOf<List<WorkflowRun>>(emptyList()) }
    var showDelete by remember { mutableStateOf(false) }
    var running by remember { mutableStateOf(false) }
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    LaunchedEffect(workflowId) {
        loaded = vm.get(workflowId)
        history = vm.history(workflowId)
    }

    val current = loaded
    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text(current?.entity?.name ?: stringResource(R.string.workflows_title)) },
                navigationIcon = { BackButton() },
                scrollBehavior = scrollBehavior,
                colors = CustomColors.topBarColors,
            )
        },
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = CustomColors.topBarColors.containerColor,
    ) { padding ->
        if (current == null) {
            Text(
                text = stringResource(R.string.workflows_empty),
                modifier = Modifier.padding(padding).padding(24.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return@Scaffold
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                top = padding.calculateTopPadding() + 8.dp,
                bottom = padding.calculateBottomPadding() + 16.dp,
                start = 16.dp,
                end = 16.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Button(
                    onClick = {
                        scope.launch {
                            running = true
                            vm.runNow(current.entity.id)
                            history = vm.history(current.entity.id)
                            loaded = vm.get(current.entity.id)
                            running = false
                        }
                    },
                    enabled = !running,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.workflows_run_now))
                }
            }
            item {
                OutlinedButton(
                    onClick = { nav.navigate(me.rerere.rikkahub.Screen.WorkflowCanvas(current.entity.id)) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.workflows_open_canvas))
                }
            }
            item {
                OutlinedButton(
                    onClick = { nav.navigate(me.rerere.rikkahub.Screen.WorkflowEditor(current.entity.id)) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.workflows_edit))
                }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(R.string.workflows_summary_trigger),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        text = workflowTriggerLabel(current.definition.trigger),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (current.definition.conditions.isNotEmpty()) {
                        Text(
                            text = stringResource(
                                R.string.workflows_summary_conditions,
                                current.definition.conditions.size,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (current.definition.actions.isNotEmpty()) {
                        Text(
                            text = stringResource(R.string.workflows_summary_actions),
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                        current.definition.actions.forEachIndexed { index, action ->
                            Text(
                                text = "${index + 1}. ${action.tool}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }
            if (current.definition.nodes.isNotEmpty()) {
                item {
                    Text(
                        text = stringResource(
                            R.string.workflows_graph,
                            current.definition.nodes.size,
                            current.definition.connections.size,
                        ),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Column(
                        modifier = Modifier.padding(top = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        current.definition.nodes.take(40).forEach { node ->
                            Text(
                                text = "• ${workflowNodeTypeLabel(node.type)} ${node.name.ifBlank { node.id }}" +
                                    when (node.type) {
                                        "action", "execute" -> " · ${node.actionType}"
                                        "condition" -> " · ${node.left} ${node.operator} ${node.right}"
                                        "extract" -> " · ${node.expression}"
                                        "logic" -> " · ${node.logic}"
                                        else -> ""
                                    },
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        current.definition.connections.take(60).forEach { edge ->
                            Text(
                                text = "  ${edge.sourceNodeId} → ${edge.targetNodeId}" +
                                    (edge.condition?.let { " [${workflowConditionLabel(it)}]" } ?: ""),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            item {
                Text(
                    text = stringResource(R.string.workflows_history),
                    style = MaterialTheme.typography.titleSmall,
                )
            }
            if (history.isEmpty()) {
                item {
                    Text(
                        text = stringResource(R.string.workflows_no_history),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                items(history, key = { it.rowId }) { run ->
                    Text(
                        text = "${formatTime(run.firedAtMs)} · ${statusLabel(run.status)} · ${run.durationMs}ms" +
                            (run.errorMessage?.takeIf { it.isNotBlank() }?.let { "\n$it" } ?: ""),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { showDelete = true }) {
                        Text(
                            text = stringResource(R.string.workflows_delete),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        }
    }

    if (showDelete) {
        AlertDialog(
            onDismissRequest = { showDelete = false },
            title = { Text(stringResource(R.string.workflows_delete_title)) },
            text = { Text(stringResource(R.string.workflows_delete_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDelete = false
                        scope.launch {
                            vm.delete(workflowId)
                            nav.popBackStack()
                        }
                    },
                ) { Text(stringResource(R.string.workflows_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { showDelete = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }
}

private fun formatTime(ms: Long): String =
    SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(ms))

@Composable
private fun statusLabel(status: me.rerere.rikkahub.workflow.model.WorkflowRunStatus): String =
    when (status) {
        me.rerere.rikkahub.workflow.model.WorkflowRunStatus.SUCCESS -> stringResource(R.string.workflow_status_success)
        me.rerere.rikkahub.workflow.model.WorkflowRunStatus.FAILED -> stringResource(R.string.workflow_status_failed)
        else -> stringResource(R.string.workflow_status_skipped)
    }
