package com.example.data.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.example.data.model.AppSettings
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

sealed class GeminiResult {
    data class Success(val reply: String) : GeminiResult()
    data class Error(val message: String) : GeminiResult()
}

class GeminiClient(private val context: Context) {

    private val moshi: Moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()

    private val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    private val apiService: GeminiApiService = Retrofit.Builder()
        .baseUrl("https://generativelanguage.googleapis.com/")
        .client(okHttpClient)
        .addConverterFactory(MoshiConverterFactory.create(moshi))
        .build()
        .create(GeminiApiService::class.java)

    private val errorAdapter = moshi.adapter(GeminiResponse::class.java)

    suspend fun generateReply(
        apiKey: String,
        model: String,
        instruction: String,
        senderName: String,
        incomingMessage: String
    ): GeminiResult = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty()) {
            return@withContext GeminiResult.Error("Gemini API key is missing. Add it in Settings.")
        }

        if (!isNetworkAvailable()) {
            return@withContext GeminiResult.Error("No internet connection.")
        }

        val sanitizedModel = model.trim().ifEmpty { AppSettings.DEFAULT_MODEL }
        val systemText = buildString {
            append(instruction.trim().ifEmpty { AppSettings.DEFAULT_INSTRUCTION })
            append("\nRespond with only the reply message text to send back—no quotes, no prefix, no markdown.")
        }
        val userPrompt = "Sender: $senderName\nMessage: $incomingMessage"

        val request = GeminiRequest(
            systemInstruction = GeminiContent(
                parts = listOf(GeminiPart(text = systemText))
            ),
            contents = listOf(
                GeminiContent(
                    role = "user",
                    parts = listOf(GeminiPart(text = userPrompt))
                )
            ),
            generationConfig = GeminiGenerationConfig(
                temperature = 0.4,
                maxOutputTokens = 200
            )
        )

        try {
            val response = apiService.generateContent(
                model = sanitizedModel,
                apiKey = cleanKey,
                request = request
            )

            if (response.isSuccessful) {
                val reply = response.body()
                    ?.candidates
                    ?.firstOrNull()
                    ?.content
                    ?.parts
                    ?.mapNotNull { it.text }
                    ?.joinToString("")
                    ?.trim()
                    .orEmpty()

                if (reply.isNotEmpty()) {
                    GeminiResult.Success(reply)
                } else {
                    GeminiResult.Error("Gemini returned an empty reply.")
                }
            } else {
                val errBody = runCatching { response.errorBody()?.string() }.getOrNull()
                val parsedMessage = errBody?.let {
                    runCatching { errorAdapter.fromJson(it)?.error?.message }.getOrNull()
                }
                val friendlyMessage = when (response.code()) {
                    400 -> parsedMessage ?: "Invalid request or API key format (400)."
                    401, 403 -> "Invalid or unauthorized Gemini API key (${response.code()})."
                    404 -> "Model '$sanitizedModel' not found (404)."
                    429 -> "Rate limit exceeded. Try again shortly (429)."
                    in 500..599 -> "Gemini server error (${response.code()})."
                    else -> parsedMessage ?: "API request failed (${response.code()})."
                }
                GeminiResult.Error(friendlyMessage)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: UnknownHostException) {
            GeminiResult.Error("No internet connection or DNS error.")
        } catch (_: SocketTimeoutException) {
            GeminiResult.Error("Request to Gemini timed out.")
        } catch (_: IOException) {
            GeminiResult.Error("Network error while contacting Gemini.")
        } catch (e: Exception) {
            GeminiResult.Error(e.message?.take(120) ?: "Unexpected error calling Gemini.")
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
