package com.example.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

enum class ReplyStatus {
    SENT,
    ERROR,
    SKIPPED
}

@Entity(tableName = "reply_logs")
data class ReplyLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val senderName: String,
    val packageName: String,
    val incomingMessage: String,
    val replyText: String,
    val status: String = ReplyStatus.SENT.name,
    val errorMessage: String? = null,
    val timestamp: Long = System.currentTimeMillis()
) {
    val parsedStatus: ReplyStatus
        get() = runCatching { ReplyStatus.valueOf(status) }.getOrDefault(ReplyStatus.ERROR)
}
