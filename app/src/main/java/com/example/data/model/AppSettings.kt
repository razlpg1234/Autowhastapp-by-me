package com.example.data.model

data class AppSettings(
    val isEnabled: Boolean = false,
    val geminiModel: String = DEFAULT_MODEL,
    val customInstruction: String = DEFAULT_INSTRUCTION,
    val replyDelaySeconds: Int = DEFAULT_REPLY_DELAY_SECONDS,
    val cooldownMinutes: Int = DEFAULT_COOLDOWN_MINUTES
) {
    companion object {
        const val DEFAULT_MODEL = "gemini-4-hydrogen"
        const val FALLBACK_MODEL = "gemini-3.5-flash-lite"
        const val DEFAULT_REPLY_DELAY_SECONDS = 3
        const val DEFAULT_COOLDOWN_MINUTES = 10
        const val DEFAULT_INSTRUCTION =
            "You are my assistant. I am busy right now. Reply politely and briefly in the same language as the sender, in Bangla or English. Do not make promises."

        val AVAILABLE_MODELS = listOf(
            "gemini-4-hydrogen",
            "gemini-3.5-flash-lite",
            "gemini-3.8-flash"
        )
    }
}
