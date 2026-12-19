package com.example.data.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import com.example.data.model.AppSettings
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

private const val TAG = "GeminiClient"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)

sealed class GeminiResult {
    data class Success(val reply: String) : GeminiResult()
    data class Error(val message: String) : GeminiResult()
}

class GeminiClient(private val context: Context) {

    // Lazily cached Firebase AI GenerativeModel instances keyed by model + system instruction
    private val modelCache = mutableMapOf<Pair<String, String>, GenerativeModel>()

    private val defaultFallbackModel: GenerativeModel by lazy {
        buildModel(
            modelName = AppSettings.FALLBACK_MODEL,
            systemText = buildSystemPrompt(AppSettings.DEFAULT_INSTRUCTION)
        )
    }

    private fun thinkingLevelFor(modelName: String): ThinkingLevel = when (modelName) {
        AppSettings.FALLBACK_MODEL -> ThinkingLevel.MINIMAL
        // gemini-4-hydrogen and gemini-3.8-flash reject MINIMAL with HTTP 400
        else -> ThinkingLevel.LOW
    }

    private fun buildSystemPrompt(instruction: String): String = buildString {
        append(instruction.trim().ifEmpty { AppSettings.DEFAULT_INSTRUCTION })
        append("\nRespond with only the reply message text to send back—no quotes, no prefix, no markdown.")
    }

    private fun buildModel(modelName: String, systemText: String): GenerativeModel {
        val level = thinkingLevelFor(modelName)
        return Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                temperature = 0.4f
                maxOutputTokens = 2048
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            },
            systemInstruction = content { text(systemText) }
        )
    }

    private fun getOrCreateModel(modelName: String, systemText: String): GenerativeModel {
        val normalizedModel = modelName
            .trim()
            .takeIf { it in AppSettings.AVAILABLE_MODELS }
            ?: AppSettings.DEFAULT_MODEL
        val key = normalizedModel to systemText
        return synchronized(modelCache) {
            if (modelCache.size > 8) {
                modelCache.clear()
            }
            modelCache.getOrPut(key) {
                buildModel(normalizedModel, systemText)
            }
        }
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel?,
        block: suspend (GenerativeModel) -> T
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            if (fallback == null) throw e
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (fallback == null || !isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model hit transient error; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
    }

    suspend fun generateReply(
        model: String,
        instruction: String,
        senderName: String,
        incomingMessage: String
    ): GeminiResult = withContext(Dispatchers.IO) {
        if (!isNetworkAvailable()) {
            return@withContext GeminiResult.Error("No internet connection.")
        }

        val resolvedModelName = model
            .trim()
            .takeIf { it in AppSettings.AVAILABLE_MODELS }
            ?: AppSettings.DEFAULT_MODEL
        val systemText = buildSystemPrompt(instruction)
        val userPrompt = "Sender: $senderName\nMessage: $incomingMessage"

        try {
            val primary = getOrCreateModel(resolvedModelName, systemText)
            val fallback = if (resolvedModelName == AppSettings.FALLBACK_MODEL) {
                null
            } else if (instruction.trim() == AppSettings.DEFAULT_INSTRUCTION) {
                defaultFallbackModel
            } else {
                getOrCreateModel(AppSettings.FALLBACK_MODEL, systemText)
            }

            val reply = runWithFallback(primary = primary, fallback = fallback) { activeModel ->
                val accumulated = StringBuilder()
                activeModel.generateContentStream(userPrompt).collect { chunk ->
                    val delta = chunk.text
                    if (!delta.isNullOrEmpty()) {
                        accumulated.append(delta)
                    }
                }
                accumulated.toString().trim()
            }

            if (reply.isNotEmpty()) {
                GeminiResult.Success(reply)
            } else {
                GeminiResult.Error("Gemini returned an empty reply.")
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Gemini reply timed out", e)
            GeminiResult.Error("Generation timed out. Please try again.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Firebase AI generation failed", e)
            GeminiResult.Error(e.localizedMessage ?: "Gemini generation failed.")
        }
    }

    private fun isNetworkAvailable(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }
}
