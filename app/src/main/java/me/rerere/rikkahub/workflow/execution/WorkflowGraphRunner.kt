package me.rerere.rikkahub.workflow.execution

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import me.rerere.ai.core.Tool
import me.rerere.rikkahub.workflow.model.WorkflowAction
import me.rerere.rikkahub.workflow.model.WorkflowConnectionSpec
import me.rerere.rikkahub.workflow.model.WorkflowNodeSpec

/**
 * Small Operit-style graph executor layered on the agents linear runtime.
 *
 * Supported node types:
 *  - action / execute: run an existing tool; args may contain `{{node_id}}` references
 *  - condition: left/right + EQ/NE/GT/GTE/LT/LTE/CONTAINS/NOT_CONTAINS/IN/NOT_IN
 *  - logic: AND / OR over satisfied incoming edges
 *  - extract: REGEX over source (group 0), fallback defaultValue
 *
 * Edges are evaluated before the target executes:
 *  - null/success/ok/on_success -> source succeeded
 *  - error/failed/on_error -> source failed
 *  - true/false -> parse source output as boolean
 *  - anything else -> regex match against source output
 *
 * This is deliberately a batch runner: it does not try to reproduce Operit's full
 * failure-edge accounting. A failed action makes the whole run FAILED while still allowing
 * independent branches to finish.
 */
class WorkflowGraphRunner(
    private val actionRunner: WorkflowActionRunner,
) {
    private data class NodeResult(
        val success: Boolean,
        val output: String,
        val skipped: Boolean = false,
    )

    suspend fun run(
        nodes: List<WorkflowNodeSpec>,
        connections: List<WorkflowConnectionSpec>,
        tools: List<Tool>,
    ): WorkflowActionRunner.RunResult {
        if (nodes.isEmpty()) {
            return WorkflowActionRunner.RunResult(false, "graph_empty", "")
        }
        val byId = nodes.associateBy { it.id }
        if (byId.size != nodes.size) {
            return WorkflowActionRunner.RunResult(false, "graph_duplicate_node_id", "")
        }
        connections.forEach { c ->
            if (c.sourceNodeId !in byId || c.targetNodeId !in byId) {
                return WorkflowActionRunner.RunResult(
                    false,
                    "graph_bad_connection: ${c.sourceNodeId}->${c.targetNodeId}",
                    "",
                )
            }
        }

        val incoming = connections.groupBy { it.targetNodeId }
        val indegree = nodes.associate { it.id to (incoming[it.id]?.size ?: 0) }.toMutableMap()
        val queue = ArrayDeque(nodes.filter { indegree[it.id] == 0 }.map { it.id })
        val order = mutableListOf<String>()
        while (queue.isNotEmpty()) {
            val id = queue.removeFirst()
            order += id
            connections.filter { it.sourceNodeId == id }.forEach { c ->
                val next = indegree.getValue(c.targetNodeId) - 1
                indegree[c.targetNodeId] = next
                if (next == 0) queue += c.targetNodeId
            }
        }
        if (order.size != nodes.size) {
            return WorkflowActionRunner.RunResult(false, "graph_cycle_detected", "")
        }

        val results = mutableMapOf<String, NodeResult>()
        val outputs = mutableListOf<String>()
        val skippedTools = mutableListOf<String>()
        val failures = mutableListOf<String>()

        for (id in order) {
            val node = byId.getValue(id)
            val edges = incoming[id].orEmpty()
            if (edges.isNotEmpty() && edges.none { edgeActive(it, results) }) {
                results[id] = NodeResult(success = true, output = "", skipped = true)
                continue
            }
            val result = try {
                executeNode(node, edges, results, tools, skippedTools)
            } catch (t: Throwable) {
                NodeResult(false, "${t::class.simpleName}: ${t.message.orEmpty()}")
            }
            results[id] = result
            if (result.output.isNotBlank()) outputs += "${node.name.ifBlank { node.id }}: ${result.output.take(200)}"
            if (!result.success && !result.skipped) {
                failures += id
            }
        }

        // A failed node is "handled" if it has an error edge whose target succeeded, or whose
        // own failure is handled recursively. This is the Operit-style failure-branch rule:
        // search failed -> error edge -> notification succeeded is still a successful run.
        fun isHandled(nodeId: String, visiting: Set<String>): Boolean {
            if (nodeId in visiting) return false
            val errorEdges = connections.filter { edge ->
                edge.sourceNodeId == nodeId && isErrorCondition(edge.condition)
            }
            if (errorEdges.isEmpty()) return false
            return errorEdges.any { edge ->
                val target = results[edge.targetNodeId] ?: return@any false
                if (target.skipped) return@any false
                if (target.success) return@any true
                isHandled(edge.targetNodeId, visiting + nodeId)
            }
        }
        val unhandled = failures.filterNot { isHandled(it, emptySet()) }
        val summary = buildString {
            append(outputs.joinToString("\n"))
            if (unhandled.isNotEmpty()) {
                if (isNotEmpty()) append('\n')
                append("unhandled failures: ")
                append(
                    unhandled.joinToString("; ") { id ->
                        val node = byId[id]
                        "${node?.name?.ifBlank { id } ?: id}: ${results[id]?.output?.take(300).orEmpty()}"
                    },
                )
            }
            if (skippedTools.isNotEmpty()) {
                if (isNotEmpty()) append('\n')
                append("skipped (authorization_required): ")
                append(skippedTools.distinct().joinToString("; "))
            }
        }.take(2000)
        return WorkflowActionRunner.RunResult(
            success = unhandled.isEmpty(),
            error = unhandled.firstOrNull()?.let { id ->
                "${byId[id]?.name?.ifBlank { id } ?: id}: ${results[id]?.output?.take(500).orEmpty()}"
            },
            summary = summary,
            skippedTools = skippedTools.distinct(),
        )
    }

    private suspend fun executeNode(
        node: WorkflowNodeSpec,
        edges: List<WorkflowConnectionSpec>,
        results: Map<String, NodeResult>,
        tools: List<Tool>,
        skippedTools: MutableList<String>,
    ): NodeResult {
        return when (node.type) {
            "trigger" -> NodeResult(true, "triggered")
            "action", "execute" -> {
                val args = resolveJson(node.actionArgs, results) as? JsonObject ?: buildJsonObject { }
                val result = actionRunner.run(
                    listOf(
                        WorkflowAction(
                            tool = node.actionType,
                            args = args,
                            timeoutSeconds = 60,
                        ),
                    ),
                    tools,
                )
                skippedTools += result.skippedTools
                NodeResult(result.success, result.error ?: result.summary)
            }
            "condition" -> {
                val left = resolveString(node.left, results)
                val right = resolveString(node.right, results)
                val ok = compare(left, right, node.operator)
                NodeResult(true, ok.toString())
            }
            "logic" -> {
                val values = edges
                    .mapNotNull { results[it.sourceNodeId] }
                    .filterNot { it.skipped }
                    .mapNotNull { parseBoolean(it.output) }
                val ok = when (node.logic.uppercase()) {
                    "OR" -> values.any { it }
                    else -> values.isNotEmpty() && values.all { it }
                }
                NodeResult(true, ok.toString())
            }
            "extract" -> {
                val source = resolveString(node.source, results)
                val output = if (node.expression.isBlank()) {
                    node.defaultValue
                } else {
                    runCatching { Regex(node.expression).find(source)?.value }
                        .getOrNull()
                        ?: node.defaultValue
                }
                NodeResult(true, output)
            }
            else -> NodeResult(false, "unknown_node_type:${node.type}")
        }
    }

    private fun isErrorCondition(condition: String?): Boolean =
        condition?.trim()?.lowercase() in setOf("error", "failed", "on_error")

    private fun edgeActive(
        edge: WorkflowConnectionSpec,
        results: Map<String, NodeResult>,
    ): Boolean {
        val source = results[edge.sourceNodeId] ?: return false
        if (source.skipped) return false
        return when (edge.condition?.trim()?.lowercase()) {
            null, "", "success", "ok", "on_success" -> source.success
            "error", "failed", "on_error" -> !source.success
            "true" -> parseBoolean(source.output) == true
            "false" -> parseBoolean(source.output) == false
            else -> runCatching { Regex(edge.condition!!).containsMatchIn(source.output) }
                .getOrDefault(false)
        }
    }

    private fun resolveJson(
        element: JsonElement,
        results: Map<String, NodeResult>,
    ): JsonElement = when (element) {
        is JsonObject -> buildJsonObject {
            element.forEach { (k, v) -> put(k, resolveJson(v, results)) }
        }
        is JsonArray -> buildJsonArray { element.forEach { add(resolveJson(it, results)) } }
        is JsonPrimitive -> {
            if (element.isString) {
                JsonPrimitive(resolveString(element.content, results))
            } else {
                element
            }
        }
    }

    private fun resolveString(value: String, results: Map<String, NodeResult>): String {
        var out = value
        Regex("\\{\\{([^}]+)\\}\\}").findAll(value).forEach { m ->
            val id = m.groupValues[1].trim()
            val replacement = results[id]?.output.orEmpty()
            out = out.replace(m.value, replacement)
        }
        return out
    }

    private fun compare(left: String, right: String, op: String): Boolean {
        val l = left.trim()
        val r = right.trim()
        val ln = l.toDoubleOrNull()
        val rn = r.toDoubleOrNull()
        return when (op.uppercase()) {
            "EQ" -> if (ln != null && rn != null) ln == rn else l == r
            "NE" -> if (ln != null && rn != null) ln != rn else l != r
            "GT" -> if (ln != null && rn != null) ln > rn else l > r
            "GTE" -> if (ln != null && rn != null) ln >= rn else l >= r
            "LT" -> if (ln != null && rn != null) ln < rn else l < r
            "LTE" -> if (ln != null && rn != null) ln <= rn else l <= r
            "CONTAINS" -> l.contains(r)
            "NOT_CONTAINS" -> !l.contains(r)
            "IN" -> r.split(',').map { it.trim() }.any { it == l }
            "NOT_IN" -> r.split(',').map { it.trim() }.none { it == l }
            else -> false
        }
    }

    private fun parseBoolean(value: String): Boolean? = when (value.trim().lowercase()) {
        "true", "1", "yes", "y", "on" -> true
        "false", "0", "no", "n", "off" -> false
        else -> null
    }
}
