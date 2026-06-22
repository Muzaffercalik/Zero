package com.example.data.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "command_logs")
data class CommandLog(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val commandText: String,
    val parsedActionsJson: String, // Store parsed steps as JSON list
    val currentStepIndex: Int = 0,
    val status: String, // PENDING, RUNNING, SUCCESS, FAILED
    val errorMessage: String? = null,
    val timestamp: Long = System.currentTimeMillis()
)
