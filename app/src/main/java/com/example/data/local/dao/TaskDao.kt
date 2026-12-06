package com.example.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.example.data.local.entity.TaskEntity
import com.example.data.local.entity.TaskStepEntity
import com.example.data.local.entity.TaskWithSteps
import kotlinx.coroutines.flow.Flow

@Dao
interface TaskDao {
    @Transaction
    @Query("SELECT * FROM assistant_tasks ORDER BY updatedAtMillis DESC")
    fun observeAllTasksWithSteps(): Flow<List<TaskWithSteps>>

    @Transaction
    @Query("SELECT * FROM assistant_tasks WHERE id = :taskId")
    fun observeTaskWithSteps(taskId: Long): Flow<TaskWithSteps?>

    @Transaction
    @Query("SELECT * FROM assistant_tasks WHERE id = :taskId")
    suspend fun getTaskWithSteps(taskId: Long): TaskWithSteps?

    @Transaction
    @Query(
        "SELECT * FROM assistant_tasks " +
            "WHERE status IN ('IN_PROGRESS', 'READY', 'AWAITING_AI_PLAN', 'PAUSED') " +
            "ORDER BY updatedAtMillis DESC LIMIT 1"
    )
    fun observeLatestActiveTaskWithSteps(): Flow<TaskWithSteps?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTask(task: TaskEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSteps(steps: List<TaskStepEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertStep(step: TaskStepEntity): Long

    @Query("UPDATE assistant_tasks SET status = :status, updatedAtMillis = :updatedAtMillis WHERE id = :taskId")
    suspend fun updateTaskStatus(taskId: Long, status: String, updatedAtMillis: Long)

    @Query("UPDATE assistant_tasks SET status = :status, aiStatusNote = :aiStatusNote, updatedAtMillis = :updatedAtMillis WHERE id = :taskId")
    suspend fun updateTaskPlanStatus(taskId: Long, status: String, aiStatusNote: String?, updatedAtMillis: Long)

    @Query("UPDATE task_steps SET status = :status WHERE id = :stepId")
    suspend fun updateStepStatus(stepId: Long, status: String)

    @Query("UPDATE task_steps SET extraExplanation = :explanation WHERE id = :stepId")
    suspend fun updateStepExtraExplanation(stepId: Long, explanation: String?)

    @Query("SELECT COALESCE(MAX(orderIndex), -1) FROM task_steps WHERE taskId = :taskId")
    suspend fun getMaxStepOrderIndex(taskId: Long): Int

    @Query("DELETE FROM assistant_tasks WHERE id = :taskId")
    suspend fun deleteTaskById(taskId: Long)

    @Query("DELETE FROM assistant_tasks")
    suspend fun clearAllTasks()
}
