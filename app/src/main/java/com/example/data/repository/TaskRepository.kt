package com.example.data.repository

import com.example.data.local.dao.TaskDao
import com.example.data.local.entity.TaskEntity
import com.example.data.local.entity.TaskStepEntity
import com.example.data.local.entity.toDomain
import com.example.domain.model.AssistantTask
import com.example.domain.model.StepStatus
import com.example.domain.model.TaskStatus
import com.example.domain.port.PlannedStepDraft
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

interface TaskRepository {
    fun observeAllTasks(): Flow<List<AssistantTask>>
    fun observeTaskById(taskId: Long): Flow<AssistantTask?>
    fun observeLatestActiveTask(): Flow<AssistantTask?>
    suspend fun getTaskById(taskId: Long): AssistantTask?
    suspend fun createTask(
        userRequest: String,
        status: TaskStatus,
        aiStatusNote: String?,
        stepDrafts: List<PlannedStepDraft>
    ): Long
    suspend fun addManualStep(
        taskId: Long,
        title: String,
        instruction: String,
        targetHint: String?
    )
    suspend fun populatePlannedSteps(
        taskId: Long,
        status: TaskStatus,
        aiStatusNote: String?,
        stepDrafts: List<PlannedStepDraft>
    )
    suspend fun updateTaskStatus(taskId: Long, status: TaskStatus)
    suspend fun updateStepStatus(taskId: Long, stepId: Long, status: StepStatus)
    suspend fun setActiveStep(taskId: Long, activeStepIndex: Int)
    suspend fun deleteTask(taskId: Long)
    suspend fun clearAllTasks()
}

class RoomTaskRepository(
    private val taskDao: TaskDao
) : TaskRepository {

    override fun observeAllTasks(): Flow<List<AssistantTask>> =
        taskDao.observeAllTasksWithSteps().map { list -> list.map { it.toDomain() } }

    override fun observeTaskById(taskId: Long): Flow<AssistantTask?> =
        taskDao.observeTaskWithSteps(taskId).map { it?.toDomain() }

    override fun observeLatestActiveTask(): Flow<AssistantTask?> =
        taskDao.observeLatestActiveTaskWithSteps().map { it?.toDomain() }

    override suspend fun getTaskById(taskId: Long): AssistantTask? =
        taskDao.getTaskWithSteps(taskId)?.toDomain()

    override suspend fun createTask(
        userRequest: String,
        status: TaskStatus,
        aiStatusNote: String?,
        stepDrafts: List<PlannedStepDraft>
    ): Long {
        val now = System.currentTimeMillis()
        val taskId = taskDao.insertTask(
            TaskEntity(
                userRequest = userRequest.trim(),
                status = status.name,
                createdAtMillis = now,
                updatedAtMillis = now,
                aiStatusNote = aiStatusNote
            )
        )
        if (stepDrafts.isNotEmpty()) {
            val stepEntities = stepDrafts.mapIndexed { index, draft ->
                TaskStepEntity(
                    taskId = taskId,
                    orderIndex = index,
                    title = draft.title.trim(),
                    instruction = draft.instruction.trim(),
                    targetHint = draft.targetHint?.trim()?.takeIf { it.isNotEmpty() },
                    status = if (index == 0) StepStatus.ACTIVE.name else StepStatus.PENDING.name
                )
            }
            taskDao.insertSteps(stepEntities)
        }
        return taskId
    }

    override suspend fun addManualStep(
        taskId: Long,
        title: String,
        instruction: String,
        targetHint: String?
    ) {
        val nextIndex = taskDao.getMaxStepOrderIndex(taskId) + 1
        val existingTask = taskDao.getTaskWithSteps(taskId)
        val hasActive = existingTask?.steps?.any { it.status == StepStatus.ACTIVE.name } == true
        taskDao.insertStep(
            TaskStepEntity(
                taskId = taskId,
                orderIndex = nextIndex,
                title = title.trim(),
                instruction = instruction.trim(),
                targetHint = targetHint?.trim()?.takeIf { it.isNotEmpty() },
                status = if (!hasActive && nextIndex == 0) StepStatus.ACTIVE.name else StepStatus.PENDING.name
            )
        )
        val currentStatus = existingTask?.task?.status
        if (currentStatus == TaskStatus.AWAITING_AI_PLAN.name) {
            taskDao.updateTaskStatus(taskId, TaskStatus.READY.name, System.currentTimeMillis())
        } else {
            taskDao.updateTaskStatus(
                taskId,
                currentStatus ?: TaskStatus.READY.name,
                System.currentTimeMillis()
            )
        }
    }

    override suspend fun populatePlannedSteps(
        taskId: Long,
        status: TaskStatus,
        aiStatusNote: String?,
        stepDrafts: List<PlannedStepDraft>
    ) {
        val now = System.currentTimeMillis()
        taskDao.updateTaskPlanStatus(taskId, status.name, aiStatusNote, now)
        if (stepDrafts.isNotEmpty()) {
            val baseIndex = (taskDao.getMaxStepOrderIndex(taskId) + 1).coerceAtLeast(0)
            val existingTask = taskDao.getTaskWithSteps(taskId)
            val hasActive = existingTask?.steps?.any { it.status == StepStatus.ACTIVE.name } == true
            val stepEntities = stepDrafts.mapIndexed { offset, draft ->
                val idx = baseIndex + offset
                TaskStepEntity(
                    taskId = taskId,
                    orderIndex = idx,
                    title = draft.title.trim(),
                    instruction = draft.instruction.trim(),
                    targetHint = draft.targetHint?.trim()?.takeIf { it.isNotEmpty() },
                    status = if (!hasActive && offset == 0) StepStatus.ACTIVE.name else StepStatus.PENDING.name
                )
            }
            taskDao.insertSteps(stepEntities)
        }
    }

    override suspend fun updateTaskStatus(taskId: Long, status: TaskStatus) {
        taskDao.updateTaskStatus(taskId, status.name, System.currentTimeMillis())
    }

    override suspend fun updateStepStatus(taskId: Long, stepId: Long, status: StepStatus) {
        taskDao.updateStepStatus(stepId, status.name)
        val updatedTask = taskDao.getTaskWithSteps(taskId) ?: return
        val allDone = updatedTask.steps.isNotEmpty() && updatedTask.steps.all {
            it.status == StepStatus.COMPLETED.name || it.status == StepStatus.SKIPPED.name
        }
        if (allDone) {
            taskDao.updateTaskStatus(taskId, TaskStatus.COMPLETED.name, System.currentTimeMillis())
        } else {
            taskDao.updateTaskStatus(taskId, TaskStatus.IN_PROGRESS.name, System.currentTimeMillis())
        }
    }

    override suspend fun setActiveStep(taskId: Long, activeStepIndex: Int) {
        val task = taskDao.getTaskWithSteps(taskId) ?: return
        val sortedSteps = task.steps.sortedBy { it.orderIndex }
        sortedSteps.forEachIndexed { index, step ->
            val newStatus = when {
                index < activeStepIndex -> StepStatus.COMPLETED.name
                index == activeStepIndex -> StepStatus.ACTIVE.name
                else -> StepStatus.PENDING.name
            }
            if (step.status != newStatus) {
                taskDao.updateStepStatus(step.id, newStatus)
            }
        }
        taskDao.updateTaskStatus(taskId, TaskStatus.IN_PROGRESS.name, System.currentTimeMillis())
    }

    override suspend fun deleteTask(taskId: Long) {
        taskDao.deleteTaskById(taskId)
    }

    override suspend fun clearAllTasks() {
        taskDao.clearAllTasks()
    }
}
