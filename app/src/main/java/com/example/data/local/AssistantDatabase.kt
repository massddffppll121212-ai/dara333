package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.example.data.local.dao.TaskDao
import com.example.data.local.entity.TaskEntity
import com.example.data.local.entity.TaskStepEntity

@Database(
    entities = [TaskEntity::class, TaskStepEntity::class],
    version = 1,
    exportSchema = false
)
abstract class AssistantDatabase : RoomDatabase() {
    abstract fun taskDao(): TaskDao

    companion object {
        @Volatile
        private var INSTANCE: AssistantDatabase? = null

        fun getInstance(context: Context): AssistantDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AssistantDatabase::class.java,
                    "smart_assistant.db"
                ).build().also { INSTANCE = it }
            }
        }
    }
}
