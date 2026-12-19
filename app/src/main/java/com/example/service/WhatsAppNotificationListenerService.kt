package com.example.service

import android.app.RemoteInput
import android.content.Intent
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.example.AutoReplyApp
import com.example.data.network.GeminiResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

class WhatsAppNotificationListenerService : NotificationListenerService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // Tracks recent message fingerprints to avoid double-replying on notification updates
    private val recentFingerprints = ConcurrentHashMap<String, Long>()
    // Prevents concurrent replies for the exact same sender while delay/API call is in flight
    private val activeSenders = ConcurrentHashMap.newKeySet<String>()

    override fun onListenerConnected() {
        super.onListenerConnected()
        _isConnected.value = true
    }

    override fun onListenerDisconnected() {
        _isConnected.value = false
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val packageName = sbn.packageName ?: return
        if (!NotificationMessageParser.isSupportedPackage(packageName)) return

        val notification = sbn.notification ?: return
        val replyAction = NotificationMessageParser.findInlineReplyAction(notification) ?: return
        val parsed = NotificationMessageParser.extractMessage(
            packageName = packageName,
            notificationKey = sbn.key ?: packageName,
            notification = notification,
            fallbackTimestamp = sbn.postTime
        ) ?: return

        val senderKey = "${parsed.packageName}|${parsed.sender.lowercase()}"
        val fingerprint = "$senderKey|${parsed.message.hashCode()}"
        val now = System.currentTimeMillis()
        cleanupFingerprints(now)

        // Ignore duplicate notification reposts within 2 minutes
        val previousSeen = recentFingerprints[fingerprint]
        if (previousSeen != null && now - previousSeen < DUPLICATE_WINDOW_MS) {
            return
        }
        recentFingerprints[fingerprint] = now

        if (!activeSenders.add(senderKey)) {
            return
        }

        val app = application as? AutoReplyApp
        if (app == null) {
            activeSenders.remove(senderKey)
            return
        }

        val settingsRepo = app.container.settingsRepository
        val logRepo = app.container.logRepository
        val geminiClient = app.container.geminiClient

        serviceScope.launch {
            try {
                val settings = settingsRepo.getCurrentSettings()
                if (!settings.isEnabled) {
                    return@launch
                }

                // Skip sender if auto-replied within the configured cooldown window
                val onCooldown = logRepo.isSenderOnCooldown(
                    senderName = parsed.sender,
                    packageName = parsed.packageName,
                    cooldownMinutes = settings.cooldownMinutes
                )
                if (onCooldown) {
                    logRepo.logSkipped(
                        senderName = parsed.sender,
                        packageName = parsed.packageName,
                        incomingMessage = parsed.message,
                        reason = "Skipped — cooldown active (${settings.cooldownMinutes} min)"
                    )
                    return@launch
                }

                if (settings.geminiApiKey.isBlank()) {
                    logRepo.logError(
                        senderName = parsed.sender,
                        packageName = parsed.packageName,
                        incomingMessage = parsed.message,
                        errorMessage = "Gemini API key is missing. Add it in Settings."
                    )
                    return@launch
                }

                // Optional natural reply delay before calling Gemini and replying
                if (settings.replyDelaySeconds > 0) {
                    delay(settings.replyDelaySeconds * 1_000L)
                    // Re-check enabled toggle after delay
                    if (!settingsRepo.getCurrentSettings().isEnabled) {
                        return@launch
                    }
                }

                when (
                    val result = geminiClient.generateReply(
                        apiKey = settings.geminiApiKey,
                        model = settings.geminiModel,
                        instruction = settings.customInstruction,
                        senderName = parsed.sender,
                        incomingMessage = parsed.message
                    )
                ) {
                    is GeminiResult.Success -> {
                        val sent = sendInlineReply(replyAction, result.reply)
                        if (sent) {
                            logRepo.logSent(
                                senderName = parsed.sender,
                                packageName = parsed.packageName,
                                incomingMessage = parsed.message,
                                replyText = result.reply
                            )
                        } else {
                            logRepo.logError(
                                senderName = parsed.sender,
                                packageName = parsed.packageName,
                                incomingMessage = parsed.message,
                                errorMessage = "Failed to send inline reply via notification action."
                            )
                        }
                    }
                    is GeminiResult.Error -> {
                        logRepo.logError(
                            senderName = parsed.sender,
                            packageName = parsed.packageName,
                            incomingMessage = parsed.message,
                            errorMessage = result.message
                        )
                    }
                }
            } catch (e: Exception) {
                runCatching {
                    logRepo.logError(
                        senderName = parsed.sender,
                        packageName = parsed.packageName,
                        incomingMessage = parsed.message,
                        errorMessage = e.message?.take(120) ?: "Unexpected listener error."
                    )
                }
            } finally {
                activeSenders.remove(senderKey)
            }
        }
    }

    private fun sendInlineReply(replyAction: InlineReplyAction, replyText: String): Boolean {
        return try {
            val fillInIntent = Intent()
            val resultsBundle = Bundle()
            for (remoteInput in replyAction.remoteInputs) {
                resultsBundle.putCharSequence(remoteInput.resultKey, replyText)
            }
            RemoteInput.addResultsToIntent(replyAction.remoteInputs, fillInIntent, resultsBundle)
            replyAction.actionIntent.send(this, 0, fillInIntent)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun cleanupFingerprints(now: Long) {
        if (recentFingerprints.size > 150) {
            recentFingerprints.entries.removeIf { now - it.value > DUPLICATE_WINDOW_MS }
        }
    }

    override fun onDestroy() {
        _isConnected.value = false
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val DUPLICATE_WINDOW_MS = 120_000L

        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()
    }
}
