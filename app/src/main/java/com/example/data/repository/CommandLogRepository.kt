package com.example.data.repository

import com.example.data.dao.CommandLogDao
import com.example.data.entity.CommandLog
import kotlinx.coroutines.flow.Flow

class CommandLogRepository(private val commandLogDao: CommandLogDao) {
    val allLogs: Flow<List<CommandLog>> = commandLogDao.getAllLogs()
    val activeLog: Flow<CommandLog?> = commandLogDao.getActiveLog()

    suspend fun insertLog(log: CommandLog): Long {
        return commandLogDao.insertLog(log)
    }

    suspend fun updateLog(log: CommandLog) {
        commandLogDao.updateLog(log)
    }

    suspend fun clearAll() {
        commandLogDao.clearAllLogs()
    }

    suspend fun deleteLogById(id: Long) {
        commandLogDao.deleteLogById(id)
    }
}
