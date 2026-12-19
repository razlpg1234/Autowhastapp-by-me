package com.example

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import com.example.data.db.AppDatabase
import com.example.data.network.GeminiClient
import com.example.data.prefs.SettingsRepository
import com.example.data.repository.LogRepository

class AppContainer(application: Application) {
    val settingsRepository: SettingsRepository = SettingsRepository(application)
    private val database: AppDatabase = AppDatabase.getInstance(application)
    val logRepository: LogRepository = LogRepository(database.replyLogDao())
    val geminiClient: GeminiClient = GeminiClient(application)
}

class AutoReplyApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        createServiceNotificationChannel()
    }

    private fun createServiceNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_SERVICE_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notification_channel_description)
                setShowBadge(false)
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
        }
    }

    companion object {
        const val CHANNEL_SERVICE_ID = "autoreply_keep_alive_channel"
    }
}
