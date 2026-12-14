package me.rerere.rikkahub.workflow.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.ai.tools.local.LocalToolOption
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.preferences.ToolApprovalPreferences
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.workflow.execution.WorkflowEngine
import me.rerere.rikkahub.workflow.execution.WorkflowEngine.FireOutcome
import me.rerere.rikkahub.workflow.model.WorkflowDefinition
import me.rerere.rikkahub.workflow.model.WorkflowRun
import me.rerere.rikkahub.workflow.repository.WorkflowRepository
import me.rerere.rikkahub.workflow.repository.WorkflowRepository.Loaded

class WorkflowsViewModel(
    private val repository: WorkflowRepository,
    private val engine: WorkflowEngine,
    private val conversationRepository: ConversationRepository,
    private val toolApprovalPreferences: ToolApprovalPreferences,
    private val settingsStore: SettingsStore,
) : ViewModel() {
    val workflows: StateFlow<List<Loaded>> =
        repository.observeAll().stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            emptyList(),
        )

    suspend fun get(id: String): Loaded? = repository.getById(id)

    suspend fun recentConversations(): List<Conversation> =
        conversationRepository.getRecentConversations(30)

    fun assistantsWithWorkflows(): List<Assistant> =
        settingsStore.settingsFlow.value.assistants.filter {
            it.localTools.contains(LocalToolOption.Workflows)
        }

    suspend fun isConversationSendAllowed(): Boolean =
        toolApprovalPreferences.current().contains(CONVERSATION_SEND_TOOL)

    suspend fun setConversationSendAllowed(allowed: Boolean) {
        if (allowed) {
            toolApprovalPreferences.grantAlways(CONVERSATION_SEND_TOOL)
        } else {
            toolApprovalPreferences.revoke(CONVERSATION_SEND_TOOL)
        }
    }

    companion object {
        const val CONVERSATION_SEND_TOOL = "conversation_send_message"
    }

    suspend fun history(id: String): List<WorkflowRun> = repository.lastRuns(id, 20)

    suspend fun runNow(id: String): FireOutcome = engine.fire(id)

    suspend fun delete(id: String) {
        repository.deleteCascading(id)
    }

    suspend fun save(definition: WorkflowDefinition) {
        repository.upsert(definition.copy(updatedAtMs = System.currentTimeMillis()))
    }

    fun setEnabled(id: String, enabled: Boolean) {
        viewModelScope.launch { repository.setEnabled(id, enabled) }
    }
}
