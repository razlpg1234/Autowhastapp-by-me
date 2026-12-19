package com.example.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ReplyLogDao {
    @Query("SELECT * FROM reply_logs ORDER BY timestamp DESC LIMIT 200")
    fun getAllLogs(): Flow<List<ReplyLogEntity>>

    @Query("SELECT COUNT(*) FROM reply_logs WHERE status = 'SENT'")
    fun getSentCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM reply_logs WHERE status = 'ERROR'")
    fun getErrorCount(): Flow<Int>

    @Query(
        "SELECT MAX(timestamp) FROM reply_logs " +
            "WHERE LOWER(senderName) = LOWER(:senderName) " +
            "AND packageName = :packageName " +
            "AND status = 'SENT'"
    )
    suspend fun getLastSentTime(senderName: String, packageName: String): Long?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertLog(log: ReplyLogEntity)

    @Query("DELETE FROM reply_logs")
    suspend fun clearAll()
}
