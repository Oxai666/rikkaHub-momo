package me.rerere.rikkahub.workflow.tools

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.ai.tools.ToolErrors
import org.koin.java.KoinJavaComponent

/** Small, workflow-friendly notification tool. */
fun postNotificationTool(): Tool = Tool(
    name = "post_notification",
    description = """
        Post a local Android notification. Args: message (required), title (optional),
        notification_id (optional int). Useful as a workflow action for reminders.
    """.trimIndent().replace("\n", " "),
    parameters = {
        InputSchema.Obj(
            properties = buildJsonObject {
                put("title", buildJsonObject { put("type", "string") })
                put("message", buildJsonObject { put("type", "string") })
                put("notification_id", buildJsonObject { put("type", "integer") })
            },
            required = listOf("message"),
        )
    },
    needsApproval = { true },
    execute = { json ->
        val args = json.jsonObject
        val message = args["message"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (message.isBlank()) {
            return@Tool error("missing_message", "message is required")
        }
        val title = args["title"]?.jsonPrimitive?.contentOrNull?.trim().takeUnless { it.isNullOrBlank() }
            ?: "工作流"
        val id = args["notification_id"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 7100
        val context = KoinJavaComponent.getKoin().get<Context>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            androidx.core.content.ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.POST_NOTIFICATIONS,
            ) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            return@Tool error("notification_permission_missing", "POST_NOTIFICATIONS is not granted")
        }
        runCatching {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                manager.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        "Workflow",
                        NotificationManager.IMPORTANCE_DEFAULT,
                    ),
                )
            }
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_rikkahub)
                .setContentTitle(title)
                .setContentText(message)
                .setStyle(NotificationCompat.BigTextStyle().bigText(message))
                .setAutoCancel(true)
                .build()
            NotificationManagerCompat.from(context).notify(id, notification)
        }.onFailure {
            return@Tool error("notification_failed", it.message ?: "failed to post notification")
        }
        listOf(
            UIMessagePart.Text(
                buildJsonObject {
                    put("ok", true)
                    put("notification_id", id)
                }.toString(),
            ),
        )
    },
)

private const val CHANNEL_ID = "workflow_notifications"

private fun error(code: String, message: String): List<UIMessagePart> =
    listOf(UIMessagePart.Text(ToolErrors.envelopeFor(error = code, message = message).toString()))
