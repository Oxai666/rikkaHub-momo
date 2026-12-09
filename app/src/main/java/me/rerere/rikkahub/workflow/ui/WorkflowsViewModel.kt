package me.rerere.rikkahub.workflow.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import me.rerere.rikkahub.workflow.execution.WorkflowEngine
import me.rerere.rikkahub.workflow.execution.WorkflowEngine.FireOutcome
import me.rerere.rikkahub.workflow.model.WorkflowDefinition
import me.rerere.rikkahub.workflow.model.WorkflowRun
import me.rerere.rikkahub.workflow.repository.WorkflowRepository
import me.rerere.rikkahub.workflow.repository.WorkflowRepository.Loaded

class WorkflowsViewModel(
    private val repository: WorkflowRepository,
    private val engine: WorkflowEngine,
) : ViewModel() {
    val workflows: StateFlow<List<Loaded>> =
        repository.observeAll().stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            emptyList(),
        )

    suspend fun get(id: String): Loaded? = repository.getById(id)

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
