package com.example.data.repository

import com.example.data.db.ReplyLogDao
import com.example.data.db.ReplyLogEntity
import com.example.data.db.ReplyStatus
import kotlinx.coroutines.flow.Flow

class LogRepository(private val dao: ReplyLogDao) {

    val allLogs: Flow<List<ReplyLogEntity>> = dao.getAllLogs()
    val sentCount: Flow<Int> = dao.getSentCount()
    val errorCount: Flow<Int> = dao.getErrorCount()

    suspend fun getLastSentTime(senderName: String, packageName: String): Long? {
        return dao.getLastSentTime(senderName.trim(), packageName)
    }

    suspend fun isSenderOnCooldown(
        senderName: String,
        packageName: String,
        cooldownMinutes: Int,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean {
        val lastSent = getLastSentTime(senderName, packageName) ?: return false
        val windowMillis = cooldownMinutes.coerceAtLeast(1) * 60_000L
        return (nowMillis - lastSent) < windowMillis
    }

    suspend fun logSent(
        senderName: String,
        packageName: String,
        incomingMessage: String,
        replyText: String
    ) {
        dao.insertLog(
            ReplyLogEntity(
                senderName = senderName,
                packageName = packageName,
                incomingMessage = incomingMessage,
                replyText = replyText,
                status = ReplyStatus.SENT.name
            )
        )
    }

    suspend fun logError(
        senderName: String,
        packageName: String,
        incomingMessage: String,
        errorMessage: String
    ) {
        dao.insertLog(
            ReplyLogEntity(
                senderName = senderName,
                packageName = packageName,
                incomingMessage = incomingMessage,
                replyText = "",
                status = ReplyStatus.ERROR.name,
                errorMessage = errorMessage
            )
        )
    }

    suspend fun logSkipped(
        senderName: String,
        packageName: String,
        incomingMessage: String,
        reason: String
    ) {
        dao.insertLog(
            ReplyLogEntity(
                senderName = senderName,
                packageName = packageName,
                incomingMessage = incomingMessage,
                replyText = "",
                status = ReplyStatus.SKIPPED.name,
                errorMessage = reason
            )
        )
    }

    suspend fun clearAll() {
        dao.clearAll()
    }
}
