package com.example.domain.model

enum class TaskStatus {
    AWAITING_AI_PLAN,
    READY,
    IN_PROGRESS,
    PAUSED,
    COMPLETED,
    CANCELLED
}

enum class StepStatus {
    PENDING,
    ACTIVE,
    COMPLETED,
    SKIPPED
}

data class TargetBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
)

data class TaskStep(
    val id: Long = 0L,
    val taskId: Long,
    val orderIndex: Int,
    val title: String,
    val instruction: String,
    val targetHint: String? = null,
    val targetPackageName: String? = null,
    val targetViewId: String? = null,
    val targetBounds: TargetBounds? = null,
    val status: StepStatus = StepStatus.PENDING,
    val extraExplanation: String? = null
)

data class AssistantTask(
    val id: Long = 0L,
    val userRequest: String,
    val status: TaskStatus,
    val steps: List<TaskStep> = emptyList(),
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
    val aiStatusNote: String? = null
) {
    val completedStepsCount: Int
        get() = steps.count { it.status == StepStatus.COMPLETED }

    val activeStepIndex: Int
        get() {
            val activeIdx = steps.indexOfFirst { it.status == StepStatus.ACTIVE }
            if (activeIdx >= 0) return activeIdx
            val pendingIdx = steps.indexOfFirst { it.status == StepStatus.PENDING }
            return if (pendingIdx >= 0) pendingIdx else 0
        }
}
