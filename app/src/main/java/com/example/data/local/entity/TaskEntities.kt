package com.example.data.local.entity

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation
import com.example.domain.model.AssistantTask
import com.example.domain.model.StepStatus
import com.example.domain.model.TargetBounds
import com.example.domain.model.TaskStatus
import com.example.domain.model.TaskStep

@Entity(tableName = "assistant_tasks")
data class TaskEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val userRequest: String,
    val status: String,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
    val aiStatusNote: String? = null
)

@Entity(
    tableName = "task_steps",
    foreignKeys = [
        ForeignKey(
            entity = TaskEntity::class,
            parentColumns = ["id"],
            childColumns = ["taskId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["taskId"])]
)
data class TaskStepEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val taskId: Long,
    val orderIndex: Int,
    val title: String,
    val instruction: String,
    val targetHint: String? = null,
    val targetPackageName: String? = null,
    val targetViewId: String? = null,
    val boundsLeft: Int? = null,
    val boundsTop: Int? = null,
    val boundsRight: Int? = null,
    val boundsBottom: Int? = null,
    val status: String,
    val extraExplanation: String? = null
)

data class TaskWithSteps(
    @Embedded val task: TaskEntity,
    @Relation(
        parentColumn = "id",
        entityColumn = "taskId"
    )
    val steps: List<TaskStepEntity>
)

fun TaskWithSteps.toDomain(): AssistantTask {
    val parsedStatus = runCatching { TaskStatus.valueOf(task.status) }
        .getOrDefault(TaskStatus.AWAITING_AI_PLAN)
    return AssistantTask(
        id = task.id,
        userRequest = task.userRequest,
        status = parsedStatus,
        steps = steps.sortedBy { it.orderIndex }.map { it.toDomain() },
        createdAtMillis = task.createdAtMillis,
        updatedAtMillis = task.updatedAtMillis,
        aiStatusNote = task.aiStatusNote
    )
}

fun TaskStepEntity.toDomain(): TaskStep {
    val parsedStatus = runCatching { StepStatus.valueOf(status) }
        .getOrDefault(StepStatus.PENDING)
    val bounds = if (
        boundsLeft != null && boundsTop != null && boundsRight != null && boundsBottom != null
    ) {
        TargetBounds(boundsLeft, boundsTop, boundsRight, boundsBottom)
    } else {
        null
    }
    return TaskStep(
        id = id,
        taskId = taskId,
        orderIndex = orderIndex,
        title = title,
        instruction = instruction,
        targetHint = targetHint,
        targetPackageName = targetPackageName,
        targetViewId = targetViewId,
        targetBounds = bounds,
        status = parsedStatus,
        extraExplanation = extraExplanation
    )
}
