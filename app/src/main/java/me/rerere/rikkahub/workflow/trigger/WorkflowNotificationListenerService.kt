package me.rerere.rikkahub.workflow.trigger

import android.app.Notification
import android.content.Context
import android.content.Intent
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import me.rerere.rikkahub.workflow.execution.WorkflowEngine
import me.rerere.rikkahub.workflow.model.TriggerSpec
import me.rerere.rikkahub.workflow.repository.WorkflowRepository
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

class WorkflowNotificationListenerService : NotificationListenerService(), KoinComponent {
    private val repository: WorkflowRepository by inject()
    private val engine: WorkflowEngine by inject()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val notification = sbn ?: return
        // Do not let a workflow's own notification action re-trigger workflows.
        if (notification.packageName == packageName) return
        val extras = notification.notification.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = buildString {
            listOf(
                Notification.EXTRA_TEXT,
                Notification.EXTRA_BIG_TEXT,
                Notification.EXTRA_SUB_TEXT,
            ).forEach { key ->
                extras.getCharSequence(key)?.toString()?.takeIf { it.isNotBlank() }?.let {
                    if (isNotEmpty()) append(' ')
                    append(it)
                }
            }
            val lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
            lines?.forEach { line ->
                line?.toString()?.takeIf { it.isNotBlank() }?.let {
                    if (isNotEmpty()) append(' ')
                    append(it)
                }
            }
        }
        scope.launch {
            repository.listEnabled().forEach { loaded ->
                val spec = loaded.definition.trigger as? TriggerSpec.NotificationReceived ?: return@forEach
                if (!NotificationTriggerMatcher.matches(spec, notification.packageName, title, text)) return@forEach
                engine.fire(loaded.entity.id)
            }
        }
    }
}

internal object NotificationTriggerMatcher {
    fun matches(
        spec: TriggerSpec.NotificationReceived,
        packageName: String,
        title: String,
        text: String,
    ): Boolean {
        if (!spec.packageName.isNullOrBlank() && spec.packageName != packageName) return false
        if (!contains(title, spec.titleContains)) return false
        if (!contains(text, spec.textContains)) return false
        if (!regex(title, spec.titleMatches)) return false
        if (!regex(text, spec.textMatches)) return false
        return true
    }

    private fun contains(value: String, needle: String?): Boolean =
        needle.isNullOrBlank() || value.contains(needle, ignoreCase = true)

    private fun regex(value: String, pattern: String?): Boolean {
        if (pattern.isNullOrBlank()) return true
        return runCatching { Regex(pattern).containsMatchIn(value) }.getOrDefault(false)
    }
}

object WorkflowNotificationAccess {
    fun isEnabled(context: Context): Boolean =
        NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)

    fun openSettings(context: Context) {
        runCatching {
            context.startActivity(
                Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }
}
