package me.rerere.rikkahub.workflow.ui

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.theme.AppShapes
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.workflow.model.WorkflowConnectionSpec
import me.rerere.rikkahub.workflow.model.WorkflowDefinition
import me.rerere.rikkahub.workflow.model.WorkflowNodeSpec
import me.rerere.rikkahub.workflow.repository.WorkflowRepository
import org.koin.androidx.compose.koinViewModel
import java.util.UUID
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private val NODE_WIDTH = 190.dp
private val NODE_HEIGHT = 96.dp
private val NODE_GAP_X = 250.dp
private val NODE_GAP_Y = 140.dp

private data class NodeType(val id: String, val label: String)

private data class GraphSnapshot(
    val nodes: List<WorkflowNodeSpec>,
    val connections: List<WorkflowConnectionSpec>,
)

private val NODE_TYPES = listOf(
    NodeType("action", "Action"),
    NodeType("condition", "Condition"),
    NodeType("logic", "Logic"),
    NodeType("extract", "Extract"),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkflowCanvasScreen(
    workflowId: String,
    vm: WorkflowsViewModel = koinViewModel(),
) {
    val nav = LocalNavController.current
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    var loaded by remember { mutableStateOf<WorkflowRepository.Loaded?>(null) }
    var nodes by remember { mutableStateOf<List<WorkflowNodeSpec>>(emptyList()) }
    var connections by remember { mutableStateOf<List<WorkflowConnectionSpec>>(emptyList()) }
    var scale by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset(32f, 72f)) }
    var selectedId by remember { mutableStateOf<String?>(null) }
    var connectMode by remember { mutableStateOf(false) }
    var connectFrom by remember { mutableStateOf<String?>(null) }
    var showAdd by remember { mutableStateOf(false) }
    var showEdges by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<WorkflowNodeSpec?>(null) }
    var history by remember { mutableStateOf<List<GraphSnapshot>>(emptyList()) }
    var future by remember { mutableStateOf<List<GraphSnapshot>>(emptyList()) }

    LaunchedEffect(workflowId) {
        val item = vm.get(workflowId)
        loaded = item
        val graph = item?.definition?.nodes.orEmpty()
        nodes = graph
        connections = item?.definition?.connections.orEmpty()
        if (graph.isNotEmpty() && graph.all { it.positionX == 0f && it.positionY == 0f }) {
            val layout = autoLayout(graph, item?.definition?.connections.orEmpty())
            nodes = layout.first
            save(scope, vm, item, layout.first, item?.definition?.connections.orEmpty())
        }
    }

    fun persist() {
        val item = loaded ?: return
        save(scope, vm, item, nodes, connections) { updated ->
            loaded = updated
        }
    }

    fun record() {
        history = (history + GraphSnapshot(nodes, connections)).takeLast(40)
        future = emptyList()
    }

    fun undo() {
        val previous = history.lastOrNull() ?: return
        future = (future + GraphSnapshot(nodes, connections)).takeLast(40)
        history = history.dropLast(1)
        nodes = previous.nodes
        connections = previous.connections
        selectedId = null
        persist()
    }

    fun redo() {
        val next = future.lastOrNull() ?: return
        history = (history + GraphSnapshot(nodes, connections)).takeLast(40)
        future = future.dropLast(1)
        nodes = next.nodes
        connections = next.connections
        selectedId = null
        persist()
    }

    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = {
                    Column {
                        Text(loaded?.entity?.name ?: stringResource(R.string.workflows_title))
                        Text(
                            text = stringResource(R.string.workflows_canvas_hint),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = { BackButton() },
                actions = {
                    TextButton(onClick = { scale = 1f; pan = Offset(32f, 72f) }) {
                        Text(stringResource(R.string.workflows_canvas_reset))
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
                .padding(padding),
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clipToBounds()
                    .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                    .pointerInput(Unit) {
                        detectTransformGestures { _, panChange, zoom, _ ->
                            scale = (scale * zoom).coerceIn(0.5f, 1.8f)
                            pan += panChange
                        }
                    },
            ) {
                if (nodes.isEmpty()) {
                    EmptyGraph(
                        modifier = Modifier.align(Alignment.Center),
                        onConvert = {
                            val item = loaded ?: return@EmptyGraph
                            record()
                            val converted = actionsToGraph(item.definition.actions)
                            nodes = converted.first
                            connections = converted.second
                            save(scope, vm, item, converted.first, converted.second) { loaded = it }
                        },
                        onAdd = { showAdd = true },
                    )
                } else {
                    GraphCanvas(
                        nodes = nodes,
                        connections = connections,
                        scale = scale,
                        pan = pan,
                        selectedId = selectedId,
                        connectFrom = connectFrom,
                        onNodeTap = { id ->
                            haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                            if (connectMode) {
                                val from = connectFrom
                                if (from == null) {
                                    connectFrom = id
                                    selectedId = id
                                } else if (from != id) {
                                    if (connections.none { it.sourceNodeId == from && it.targetNodeId == id }) {
                                        record()
                                        connections = connections + WorkflowConnectionSpec(
                                            id = UUID.randomUUID().toString(),
                                            sourceNodeId = from,
                                            targetNodeId = id,
                                            condition = "success",
                                        )
                                        persist()
                                    }
                                    connectFrom = null
                                    connectMode = false
                                    selectedId = id
                                }
                            } else {
                                selectedId = id
                            }
                        },
                        onNodeLongPress = { editing = it },
                        onNodeMoveStart = { record() },
                        onNodeMove = { id, dx, dy ->
                            nodes = nodes.map {
                                if (it.id == id) {
                                    it.copy(positionX = (it.positionX + dx).coerceAtLeast(0f), positionY = (it.positionY + dy).coerceAtLeast(0f))
                                } else it
                            }
                        },
                        onNodeMoveEnd = { persist() },
                    )
                }
            }

            CanvasToolbar(
                connectMode = connectMode,
                selected = selectedId != null,
                onAdd = { showAdd = true },
                onConnect = {
                    connectMode = !connectMode
                    connectFrom = null
                    selectedId = null
                },
                onAutoLayout = {
                    record()
                    val layout = autoLayout(nodes, connections)
                    nodes = layout.first
                    connections = layout.second
                    persist()
                },
                onEdit = { selectedId?.let { id -> nodes.firstOrNull { it.id == id }?.let { editing = it } } },
                onEdges = { showEdges = true },
                canUndo = history.isNotEmpty(),
                canRedo = future.isNotEmpty(),
                onUndo = { undo() },
                onRedo = { redo() },
                onDelete = {
                    val id = selectedId ?: return@CanvasToolbar
                    record()
                    nodes = nodes.filterNot { it.id == id }
                    connections = connections.filterNot { it.sourceNodeId == id || it.targetNodeId == id }
                    selectedId = null
                    persist()
                },
            )
        }
    }

    if (showAdd) {
        AddNodeDialog(
            onDismiss = { showAdd = false },
            onPick = { type ->
                showAdd = false
                record()
                val id = "node_${UUID.randomUUID().toString().take(8)}"
                val pos = nextPosition(nodes)
                val node = WorkflowNodeSpec(
                    id = id,
                    type = type,
                    name = type.replaceFirstChar { it.uppercase() },
                    positionX = pos.first,
                    positionY = pos.second,
                )
                nodes = nodes + node
                selectedId = id
                editing = node
                persist()
            },
        )
    }

    editing?.let { node ->
        EditNodeDialog(
            node = node,
            onDismiss = { editing = null },
            onSave = { updated ->
                record()
                nodes = nodes.map { if (it.id == updated.id) updated else it }
                editing = null
                persist()
            },
        )
    }

    if (showEdges) {
        EdgeListDialog(
            nodes = nodes,
            connections = connections,
            onDismiss = { showEdges = false },
            onUpdate = { id, condition ->
                record()
                connections = connections.map { if (it.id == id) it.copy(condition = condition) else it }
                persist()
            },
            onDelete = { id ->
                record()
                connections = connections.filterNot { it.id == id }
                persist()
            },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GraphCanvas(
    nodes: List<WorkflowNodeSpec>,
    connections: List<WorkflowConnectionSpec>,
    scale: Float,
    pan: Offset,
    selectedId: String?,
    connectFrom: String?,
    onNodeTap: (String) -> Unit,
    onNodeLongPress: (WorkflowNodeSpec) -> Unit,
    onNodeMoveStart: () -> Unit,
    onNodeMove: (String, Float, Float) -> Unit,
    onNodeMoveEnd: () -> Unit,
) {
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val dotColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
    val nodeById = nodes.associateBy { it.id }

    fun screenX(worldX: Float) = worldX * density.density * scale + pan.x
    fun screenY(worldY: Float) = worldY * density.density * scale + pan.y
    fun nodeWidthPx() = with(density) { NODE_WIDTH.toPx() } * scale
    fun nodeHeightPx() = with(density) { NODE_HEIGHT.toPx() } * scale

    Box(modifier = Modifier.fillMaxSize()) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val dot = 1.6.dp.toPx()
            val gap = 28.dp.toPx()
            var x = pan.x % gap
            while (x < size.width) {
                var y = pan.y % gap
                while (y < size.height) {
                    drawCircle(
                        color = dotColor,
                        radius = dot,
                        center = Offset(x, y),
                    )
                    y += gap
                }
                x += gap
            }

            connections.forEach { edge ->
                val from = nodeById[edge.sourceNodeId] ?: return@forEach
                val to = nodeById[edge.targetNodeId] ?: return@forEach
                val fromCenterX = screenX(from.positionX) + nodeWidthPx() / 2f
                val fromCenterY = screenY(from.positionY) + nodeHeightPx() / 2f
                val toCenterX = screenX(to.positionX) + nodeWidthPx() / 2f
                val toCenterY = screenY(to.positionY) + nodeHeightPx() / 2f
                val vertical = kotlin.math.abs(toCenterY - fromCenterY) >= kotlin.math.abs(toCenterX - fromCenterX)
                val start: Offset
                val end: Offset
                if (vertical) {
                    if (toCenterY >= fromCenterY) {
                        start = Offset(fromCenterX, fromCenterY + nodeHeightPx() / 2f)
                        end = Offset(toCenterX, toCenterY - nodeHeightPx() / 2f)
                    } else {
                        start = Offset(fromCenterX, fromCenterY - nodeHeightPx() / 2f)
                        end = Offset(toCenterX, toCenterY + nodeHeightPx() / 2f)
                    }
                } else {
                    if (toCenterX >= fromCenterX) {
                        start = Offset(fromCenterX + nodeWidthPx() / 2f, fromCenterY)
                        end = Offset(toCenterX - nodeWidthPx() / 2f, toCenterY)
                    } else {
                        start = Offset(fromCenterX - nodeWidthPx() / 2f, fromCenterY)
                        end = Offset(toCenterX + nodeWidthPx() / 2f, toCenterY)
                    }
                }
                val color = edgeColor(edge.condition)
                val path = Path().apply {
                    moveTo(start.x, start.y)
                    if (vertical) {
                        val midY = (start.y + end.y) / 2f
                        cubicTo(start.x, midY, end.x, midY, end.x, end.y)
                    } else {
                        val midX = (start.x + end.x) / 2f
                        cubicTo(midX, start.y, midX, end.y, end.x, end.y)
                    }
                }
                drawPath(path, color = color, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
                drawArrow(color, start = start, end = end)
                drawContext.canvas.nativeCanvas.apply {
                    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        this.color = color.copy(alpha = 0.9f).toArgb()
                        textSize = 10.dp.toPx()
                        typeface = android.graphics.Typeface.DEFAULT_BOLD
                    }
                    edge.condition?.takeIf { it.isNotBlank() && it != "success" }?.let { label ->
                        drawText(workflowConditionText(context, label), (start.x + end.x) / 2f - 12.dp.toPx(), (start.y + end.y) / 2f - 6.dp.toPx(), paint)
                    }
                }
            }
        }

        nodes.forEach { node ->
            val selected = node.id == selectedId
            val source = node.id == connectFrom
            val color = nodeColor(node.type)
            Surface(
                modifier = Modifier
                    .offset {
                        IntOffset(
                            screenX(node.positionX).roundToInt(),
                            screenY(node.positionY).roundToInt(),
                        )
                    }
                    .graphicsLayer(
                        scaleX = scale,
                        scaleY = scale,
                        transformOrigin = TransformOrigin(0f, 0f),
                    )
                    .width(NODE_WIDTH)
                    .heightIn(min = NODE_HEIGHT)
                    .then(
                        if (selected || source) {
                            Modifier.border(
                                2.dp,
                                if (source) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary,
                                AppShapes.CardLarge,
                            )
                        } else Modifier
                    )
                    .pointerInput(node.id, scale) {
                        detectDragGestures(
                            onDragStart = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onNodeMoveStart()
                            },
                            onDrag = { change, amount ->
                                change.consume()
                                onNodeMove(
                                    node.id,
                                    amount.x / (density.density * scale),
                                    amount.y / (density.density * scale),
                                )
                            },
                            onDragEnd = onNodeMoveEnd,
                            onDragCancel = onNodeMoveEnd,
                        )
                    }
                    .combinedClickable(
                        onClick = { onNodeTap(node.id) },
                        onLongClick = { onNodeLongPress(node) },
                    )
                    .shadow(if (selected) 12.dp else 4.dp, AppShapes.CardLarge),
                shape = AppShapes.CardLarge,
                color = color,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .size(7.dp)
                                .clip(RoundedCornerShape(50))
                                .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f))
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = workflowNodeTypeLabel(node.type),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.weight(1f))
                        Text(
                            text = node.id,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                        )
                    }
                    Text(
                        text = node.name.ifBlank { node.id },
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                    )
                    Text(
                        text = nodeSubtitle(node),
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun CanvasToolbar(
    connectMode: Boolean,
    selected: Boolean,
    onAdd: () -> Unit,
    onConnect: () -> Unit,
    onAutoLayout: () -> Unit,
    onEdit: () -> Unit,
    onEdges: () -> Unit,
    canUndo: Boolean,
    canRedo: Boolean,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onDelete: () -> Unit,
) {
    Surface(
        tonalElevation = 3.dp,
        color = CustomColors.topBarColors.containerColor,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(onClick = onAdd) { Text(stringResource(R.string.workflows_canvas_add)) }
            TextButton(onClick = onUndo, enabled = canUndo) { Text(stringResource(R.string.workflows_canvas_undo)) }
            TextButton(onClick = onRedo, enabled = canRedo) { Text(stringResource(R.string.workflows_canvas_redo)) }
            FilledTonalButton(onClick = onConnect) {
                Text(
                    if (connectMode) stringResource(R.string.workflows_canvas_connecting)
                    else stringResource(R.string.workflows_canvas_connect)
                )
            }
            TextButton(onClick = onAutoLayout) { Text(stringResource(R.string.workflows_canvas_layout)) }
            TextButton(onClick = onEdges) { Text(stringResource(R.string.workflows_canvas_edges)) }
            TextButton(onClick = onEdit, enabled = selected) { Text(stringResource(R.string.workflows_canvas_edit)) }
            TextButton(onClick = onDelete, enabled = selected) {
                Text(
                    stringResource(R.string.workflows_canvas_delete),
                    color = if (selected) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun EmptyGraph(
    modifier: Modifier = Modifier,
    onConvert: () -> Unit,
    onAdd: () -> Unit,
) {
    Column(
        modifier = modifier.padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stringResource(R.string.workflows_canvas_empty),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(onClick = onConvert) { Text(stringResource(R.string.workflows_canvas_convert)) }
        TextButton(onClick = onAdd) { Text(stringResource(R.string.workflows_canvas_add)) }
    }
}

@Composable
private fun AddNodeDialog(
    onDismiss: () -> Unit,
    onPick: (String) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.workflows_canvas_add)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                NODE_TYPES.forEach { type ->
                    Surface(
                        onClick = { onPick(type.id) },
                        shape = AppShapes.CardSmall,
                        color = nodeColor(type.id),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = workflowNodeTypeLabel(type.id),
                            modifier = Modifier.padding(14.dp),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
        },
    )
}

@Composable
private fun EditNodeDialog(
    node: WorkflowNodeSpec,
    onDismiss: () -> Unit,
    onSave: (WorkflowNodeSpec) -> Unit,
) {
    var name by remember { mutableStateOf(node.name) }
    var actionType by remember { mutableStateOf(node.actionType) }
    var args by remember { mutableStateOf(node.actionArgs.toString()) }
    var left by remember { mutableStateOf(node.left) }
    var right by remember { mutableStateOf(node.right) }
    var operator by remember { mutableStateOf(node.operator) }
    var source by remember { mutableStateOf(node.source) }
    var expression by remember { mutableStateOf(node.expression) }
    var error by remember { mutableStateOf<String?>(null) }
    val invalidJson = stringResource(R.string.workflow_error_json)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.workflows_canvas_edit)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.workflow_field_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                when (node.type) {
                    "action", "execute" -> {
                        OutlinedTextField(
                            value = actionType,
                            onValueChange = { actionType = it },
                            label = { Text(stringResource(R.string.workflow_field_tool)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = args,
                            onValueChange = { args = it },
                            label = { Text(stringResource(R.string.workflow_field_args)) },
                            modifier = Modifier.fillMaxWidth(),
                            minLines = 3,
                            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        )
                    }
                    "condition" -> {
                        OutlinedTextField(left, { left = it }, label = { Text(stringResource(R.string.workflow_field_left)) }, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(operator, { operator = it }, label = { Text(stringResource(R.string.workflow_field_operator)) }, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(right, { right = it }, label = { Text(stringResource(R.string.workflow_field_right)) }, modifier = Modifier.fillMaxWidth())
                    }
                    "extract" -> {
                        OutlinedTextField(source, { source = it }, label = { Text(stringResource(R.string.workflow_field_source)) }, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(expression, { expression = it }, label = { Text(stringResource(R.string.workflow_field_regex)) }, modifier = Modifier.fillMaxWidth())
                    }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall) }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val parsedArgs = if (node.type == "action" || node.type == "execute") {
                        runCatching { Json.parseToJsonElement(args) as? JsonObject }
                            .getOrNull()
                            ?: run {
                                error = invalidJson
                                return@TextButton
                            }
                    } else {
                        node.actionArgs
                    }
                    onSave(
                        node.copy(
                            name = name,
                            actionType = actionType,
                            actionArgs = parsedArgs,
                            left = left,
                            right = right,
                            operator = operator,
                            source = source,
                            expression = expression,
                        ),
                    )
                },
            ) { Text(stringResource(R.string.workflow_ok)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
        },
    )
}

@Composable
private fun EdgeListDialog(
    nodes: List<WorkflowNodeSpec>,
    connections: List<WorkflowConnectionSpec>,
    onDismiss: () -> Unit,
    onUpdate: (String, String?) -> Unit,
    onDelete: (String) -> Unit,
) {
    val nodeName = nodes.associate { it.id to (it.name.ifBlank { it.id }) }
    var expandedId by remember { mutableStateOf<String?>(null) }
    val conditions = listOf("success", "error", "true", "false")

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.workflows_canvas_edges)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (connections.isEmpty()) {
                    Text(
                        stringResource(R.string.workflows_canvas_no_edges),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                connections.forEach { edge ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "${nodeName[edge.sourceNodeId] ?: edge.sourceNodeId} → ${nodeName[edge.targetNodeId] ?: edge.targetNodeId}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Text(
                                workflowConditionLabel(edge.condition),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Box {
                            TextButton(onClick = { expandedId = edge.id }) {
                                Text(stringResource(R.string.workflows_canvas_condition))
                            }
                            DropdownMenu(
                                expanded = expandedId == edge.id,
                                onDismissRequest = { expandedId = null },
                            ) {
                                conditions.forEach { condition ->
                                    DropdownMenuItem(
                                        text = { Text(workflowConditionLabel(condition)) },
                                        onClick = {
                                            expandedId = null
                                            onUpdate(edge.id, condition)
                                        },
                                    )
                                }
                            }
                        }
                        TextButton(onClick = { onDelete(edge.id) }) {
                            Text("×", color = MaterialTheme.colorScheme.error)
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.workflows_canvas_done)) }
        },
    )
}

private fun save(
    scope: kotlinx.coroutines.CoroutineScope,
    vm: WorkflowsViewModel,
    item: WorkflowRepository.Loaded?,
    nodes: List<WorkflowNodeSpec>,
    connections: List<WorkflowConnectionSpec>,
    onSaved: (WorkflowRepository.Loaded) -> Unit = {},
) {
    item ?: return
    val definition = item.definition.copy(
        nodes = nodes,
        connections = connections,
        actions = if (nodes.isNotEmpty()) emptyList() else item.definition.actions,
        updatedAtMs = System.currentTimeMillis(),
    )
    scope.launch {
        vm.save(definition)
        onSaved(item.copy(definition = definition))
    }
}

private fun autoLayout(
    nodes: List<WorkflowNodeSpec>,
    connections: List<WorkflowConnectionSpec>,
): Pair<List<WorkflowNodeSpec>, List<WorkflowConnectionSpec>> {
    if (nodes.isEmpty()) return nodes to connections
    val incoming = connections.groupBy { it.targetNodeId }
    val level = mutableMapOf<String, Int>()
    nodes.forEach { level[it.id] = 0 }
    repeat(nodes.size) {
        var changed = false
        connections.forEach { edge ->
            val next = (level[edge.sourceNodeId] ?: 0) + 1
            if (next > (level[edge.targetNodeId] ?: 0)) {
                level[edge.targetNodeId] = next
                changed = true
            }
        }
        if (!changed) return@repeat
    }
    val columns = nodes.groupBy { level[it.id] ?: 0 }
    val laidOut = nodes.map { node ->
        val column = columnIndex(nodes, level, node.id)
        val row = columns[level[node.id] ?: 0]?.indexOfFirst { it.id == node.id } ?: 0
        node.copy(
            positionX = 48f + column * NODE_GAP_X.value,
            positionY = 72f + row * NODE_GAP_Y.value,
        )
    }
    return laidOut to connections
}

private fun columnIndex(
    nodes: List<WorkflowNodeSpec>,
    level: Map<String, Int>,
    id: String,
): Int = level[id] ?: 0

private fun actionsToGraph(
    actions: List<me.rerere.rikkahub.workflow.model.WorkflowAction>,
): Pair<List<WorkflowNodeSpec>, List<WorkflowConnectionSpec>> {
    val nodes = actions.mapIndexed { index, action ->
        WorkflowNodeSpec(
            id = "action_${index + 1}",
            type = "action",
            name = action.tool,
            actionType = action.tool,
            actionArgs = action.args,
            positionX = 48f + index * NODE_GAP_X.value,
            positionY = 72f,
        )
    }
    val connections = nodes.zipWithNext { a, b ->
        WorkflowConnectionSpec(
            id = UUID.randomUUID().toString(),
            sourceNodeId = a.id,
            targetNodeId = b.id,
            condition = "success",
        )
    }
    return nodes to connections
}

private fun nextPosition(nodes: List<WorkflowNodeSpec>): Pair<Float, Float> {
    if (nodes.isEmpty()) return 48f to 72f
    val maxX = nodes.maxOf { it.positionX }
    val maxY = nodes.maxOf { it.positionY }
    return (maxX + NODE_GAP_X.value) to maxY
}

@Composable
private fun nodeSubtitle(node: WorkflowNodeSpec): String = when (node.type) {
    "action", "execute" -> node.actionType.ifBlank { stringResource(R.string.workflow_no_tool) }
    "condition" -> "${node.left} ${node.operator} ${node.right}"
    "logic" -> node.logic
    "extract" -> node.expression.ifBlank { stringResource(R.string.workflow_field_regex) }
    else -> workflowNodeTypeLabel(node.type)
}

@Composable
private fun nodeColor(type: String): Color = when (type) {
    "action", "execute" -> MaterialTheme.colorScheme.primaryContainer
    "condition" -> MaterialTheme.colorScheme.secondaryContainer
    "logic" -> MaterialTheme.colorScheme.tertiaryContainer
    "extract" -> MaterialTheme.colorScheme.surfaceContainerHigh
    else -> MaterialTheme.colorScheme.errorContainer
}

private fun edgeColor(condition: String?): Color = when (condition?.lowercase()) {
    "error", "failed", "on_error" -> Color(0xFFE57373)
    "true" -> Color(0xFF81C784)
    "false" -> Color(0xFFFFB74D)
    null, "", "success", "ok", "on_success" -> Color(0xFF64B5F6)
    else -> Color(0xFFBA68C8)
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawArrow(
    color: Color,
    start: Offset,
    end: Offset,
) {
    val size = 9.dp.toPx()
    val angle = atan2((end.y - start.y).toDouble(), (end.x - start.x).toDouble()).toFloat()
    val left = Offset(
        end.x - size * cos(angle - 0.45f),
        end.y - size * sin(angle - 0.45f),
    )
    val right = Offset(
        end.x - size * cos(angle + 0.45f),
        end.y - size * sin(angle + 0.45f),
    )
    val path = Path().apply {
        moveTo(end.x, end.y)
        lineTo(left.x, left.y)
        lineTo(right.x, right.y)
        close()
    }
    drawPath(path, color)
}

private fun Color.toArgb(): Int = android.graphics.Color.argb(
    (alpha * 255).roundToInt(),
    (red * 255).roundToInt(),
    (green * 255).roundToInt(),
    (blue * 255).roundToInt(),
)
