package com.example.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.AutoReplyApp
import com.example.data.db.ReplyLogEntity
import com.example.data.model.AppSettings
import com.example.data.network.GeminiClient
import com.example.data.network.GeminiResult
import com.example.data.prefs.SettingsRepository
import com.example.data.repository.LogRepository
import com.example.service.KeepAliveForegroundService
import com.example.service.WhatsAppNotificationListenerService
import com.example.util.SystemUtils
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface TestConnectionState {
    data object Idle : TestConnectionState
    data object Loading : TestConnectionState
    data class Success(val sampleReply: String) : TestConnectionState
    data class Error(val message: String) : TestConnectionState
}

data class SystemStatus(
    val hasNotificationAccess: Boolean = false,
    val isBatteryUnrestricted: Boolean = false,
    val hasPostNotificationsPermission: Boolean = true,
    val isListenerConnected: Boolean = false
)

data class MainUiState(
    val settings: AppSettings = AppSettings(),
    val systemStatus: SystemStatus = SystemStatus(),
    val sentCount: Int = 0,
    val errorCount: Int = 0,
    val showBatteryDialog: Boolean = false
)

class MainViewModel(
    application: Application,
    private val settingsRepository: SettingsRepository,
    private val logRepository: LogRepository,
    private val geminiClient: GeminiClient
) : AndroidViewModel(application) {

    private val _systemStatus = MutableStateFlow(readSystemStatus())
    private val _showBatteryDialog = MutableStateFlow(false)
    private val _testConnectionState = MutableStateFlow<TestConnectionState>(TestConnectionState.Idle)

    val testConnectionState: StateFlow<TestConnectionState> = _testConnectionState.asStateFlow()

    val logs: StateFlow<List<ReplyLogEntity>> = logRepository.allLogs
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList()
        )

    val uiState: StateFlow<MainUiState> = combine(
        settingsRepository.settingsFlow,
        _systemStatus,
        WhatsAppNotificationListenerService.isConnected,
        logRepository.sentCount,
        logRepository.errorCount
    ) { settings, sys, connected, sent, errors ->
        MainUiState(
            settings = settings,
            systemStatus = sys.copy(isListenerConnected = connected),
            sentCount = sent,
            errorCount = errors,
            showBatteryDialog = _showBatteryDialog.value
        )
    }.combine(_showBatteryDialog) { state, showDialog ->
        state.copy(showBatteryDialog = showDialog)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = MainUiState(systemStatus = _systemStatus.value)
    )

    init {
        viewModelScope.launch {
            settingsRepository.settingsFlow.collect { settings ->
                syncForegroundService(settings.isEnabled)
            }
        }
    }

    fun refreshSystemStatus() {
        _systemStatus.value = readSystemStatus()
    }

    fun setAutoReplyEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setEnabled(enabled)
            syncForegroundService(enabled)
        }
    }

    fun saveSettings(
        apiKey: String,
        model: String,
        instruction: String,
        replyDelaySeconds: Int,
        cooldownMinutes: Int,
        onSaved: () -> Unit = {}
    ) {
        viewModelScope.launch {
            settingsRepository.saveSettings(
                apiKey = apiKey,
                model = model,
                instruction = instruction,
                replyDelaySeconds = replyDelaySeconds,
                cooldownMinutes = cooldownMinutes
            )
            onSaved()
        }
    }

    fun testGeminiConnection(
        apiKey: String,
        model: String,
        instruction: String
    ) {
        viewModelScope.launch {
            val cleanKey = apiKey.trim()
            if (cleanKey.isEmpty()) {
                _testConnectionState.value =
                    TestConnectionState.Error("Enter a Gemini API key first.")
                return@launch
            }
            _testConnectionState.value = TestConnectionState.Loading
            when (
                val result = geminiClient.generateReply(
                    apiKey = cleanKey,
                    model = model,
                    instruction = instruction.ifBlank { AppSettings.DEFAULT_INSTRUCTION },
                    senderName = "Test Contact",
                    incomingMessage = "Hi, are you free to talk right now?"
                )
            ) {
                is GeminiResult.Success -> {
                    _testConnectionState.value = TestConnectionState.Success(result.reply)
                }
                is GeminiResult.Error -> {
                    _testConnectionState.value = TestConnectionState.Error(result.message)
                }
            }
        }
    }

    fun resetTestConnectionState() {
        _testConnectionState.value = TestConnectionState.Idle
    }

    fun clearLogs() {
        viewModelScope.launch {
            logRepository.clearAll()
        }
    }

    fun setBatteryDialogVisible(visible: Boolean) {
        _showBatteryDialog.update { visible }
    }

    private fun readSystemStatus(): SystemStatus {
        val ctx = getApplication<Application>()
        return SystemStatus(
            hasNotificationAccess = SystemUtils.isNotificationAccessGranted(ctx),
            isBatteryUnrestricted = SystemUtils.isIgnoringBatteryOptimizations(ctx),
            hasPostNotificationsPermission = SystemUtils.hasPostNotificationsPermission(ctx),
            isListenerConnected = WhatsAppNotificationListenerService.isConnected.value
        )
    }

    private fun syncForegroundService(enabled: Boolean) {
        val ctx = getApplication<Application>()
        if (enabled) {
            KeepAliveForegroundService.start(ctx)
        } else {
            KeepAliveForegroundService.stop(ctx)
        }
    }

    class Factory(private val app: AutoReplyApp) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return MainViewModel(
                application = app,
                settingsRepository = app.container.settingsRepository,
                logRepository = app.container.logRepository,
                geminiClient = app.container.geminiClient
            ) as T
        }
    }
}
