package com.example.data.dao

import androidx.room.*
import com.example.data.entity.CommandLog
import kotlinx.coroutines.flow.Flow

@Dao
interface CommandLogDao {
    @Query("SELECT * FROM command_logs ORDER BY timestamp DESC")
    fun getAllLogs(): Flow<List<CommandLog>>

    @Query("SELECT * FROM command_logs WHERE status = 'RUNNING' ORDER BY timestamp DESC LIMIT 1")
    fun getActiveLog(): Flow<CommandLog?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertLog(log: CommandLog): Long

    @Update
    suspend fun updateLog(log: CommandLog)

    @Query("DELETE FROM command_logs")
    suspend fun clearAllLogs()

    @Query("DELETE FROM command_logs WHERE id = :id")
    suspend fun deleteLogById(id: Long)
}
