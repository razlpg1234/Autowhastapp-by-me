package com.example.service

import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.os.Bundle
import com.example.util.SystemUtils

data class ParsedWhatsAppMessage(
    val sender: String,
    val message: String,
    val packageName: String,
    val notificationKey: String,
    val timestamp: Long
)

data class InlineReplyAction(
    val actionIntent: PendingIntent,
    val remoteInputs: Array<RemoteInput>
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is InlineReplyAction) return false
        return actionIntent == other.actionIntent && remoteInputs.contentEquals(other.remoteInputs)
    }

    override fun hashCode(): Int {
        return 31 * actionIntent.hashCode() + remoteInputs.contentHashCode()
    }
}

object NotificationMessageParser {

    val SUPPORTED_PACKAGES = setOf(
        SystemUtils.WHATSAPP_PACKAGE,
        SystemUtils.WHATSAPP_BUSINESS_PACKAGE
    )

    private val IGNORED_EXACT_TEXTS = setOf(
        "voice message",
        "photo",
        "image",
        "video",
        "sticker",
        "gif",
        "audio",
        "document",
        "contact",
        "location",
        "live location",
        "poll",
        "missed voice call",
        "missed video call",
        "incoming voice call",
        "incoming video call",
        "ongoing voice call",
        "ongoing video call",
        "this message was deleted",
        "you deleted this message",
        "waiting for this message. this may take a while.",
        "checking for new messages",
        "backup in progress",
        "restoring media",
        "calling…",
        "calling...",
        "ringing…",
        "ringing...",
        // Bangla media & system placeholders
        "ভয়েস মেসেজ",
        "ছবি",
        "ভিডিও",
        "স্টিকার",
        "অডিও",
        "ডকুমেন্ট",
        "কন্টাক্ট",
        "লোকেশন",
        "এই মেসেজটি মুছে ফেলা হয়েছে"
    )

    private val IGNORED_CONTAINS_TOKENS = listOf(
        "voice message (",
        "new messages",
        "messages from ",
        "missed voice call",
        "missed video call",
        "checking for new messages",
        "this message was deleted",
        "waiting for this message",
        "gif",
        "sticker",
        "voice call",
        "video call",
        "reacted ",
        "to your message",
        "typing…"
    )

    private val IGNORED_MEDIA_EMOJIS = listOf(
        "📷", "🎥", "🎤", "🎵", "📄", "📍", "👤", "👾", "📞", "📹"
    )

    fun isSupportedPackage(packageName: String?): Boolean {
        return packageName != null && packageName in SUPPORTED_PACKAGES
    }

    fun isGroupConversation(extras: Bundle): Boolean {
        if (extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, false)) {
            return true
        }
        val conversationTitle = extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)
            ?.toString()
            ?.trim()
        if (!conversationTitle.isNullOrEmpty()) {
            return true
        }
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        // WhatsApp often formats group titles as "Group Name: Sender" or "Group Name (N messages)"
        if (title.contains(":") || Regex("""\(\d+\s+messages?\)""", RegexOption.IGNORE_CASE).containsMatchIn(title)) {
            return true
        }
        return false
    }

    fun shouldIgnoreMessageText(rawText: String): Boolean {
        val cleaned = rawText.trim()
        if (cleaned.isEmpty()) return true

        val normalized = cleaned
            .lowercase()
            .replace(Regex("""\s+"""), " ")
            .trim()

        // Strip leading media emoji markers like "📷 Photo" or "🎤 Voice message (0:14)"
        var withoutEmoji = normalized
        for (emoji in IGNORED_MEDIA_EMOJIS) {
            if (withoutEmoji.startsWith(emoji)) {
                withoutEmoji = withoutEmoji.removePrefix(emoji).trim()
                // If it was just an emoji + short media label (e.g., "📷 Photo", "🎤 Voice message")
                if (withoutEmoji.isEmpty() ||
                    withoutEmoji in IGNORED_EXACT_TEXTS ||
                    withoutEmoji.startsWith("voice message") ||
                    withoutEmoji.startsWith("photo") ||
                    withoutEmoji.startsWith("video") ||
                    withoutEmoji.startsWith("sticker") ||
                    withoutEmoji.startsWith("audio") ||
                    withoutEmoji.startsWith("document") ||
                    withoutEmoji.startsWith("gif") ||
                    withoutEmoji.startsWith("ভয়েস") ||
                    withoutEmoji.startsWith("ছবি") ||
                    withoutEmoji.startsWith("স্টিকার")
                ) {
                    return true
                }
            }
        }

        if (normalized in IGNORED_EXACT_TEXTS || withoutEmoji in IGNORED_EXACT_TEXTS) {
            return true
        }

        if (IGNORED_CONTAINS_TOKENS.any { normalized.contains(it) }) {
            // Avoid accidentally ignoring legitimate messages containing words like "gif" or "sticker" in longer sentences
            val isLongConversational = cleaned.split(" ").size >= 6 &&
                !normalized.startsWith("voice message") &&
                !normalized.startsWith("missed ") &&
                !normalized.contains("checking for new messages") &&
                !normalized.contains("this message was deleted") &&
                !normalized.contains("waiting for this message") &&
                !normalized.contains("reacted ")
            if (!isLongConversational) {
                return true
            }
        }

        // Ignore pure URL-free system status markers like "3 new messages"
        if (Regex("""^\d+\s+new\s+messages?$""").matches(normalized)) {
            return true
        }

        // Ignore pure duration markers for voice notes like "0:12" or "1:04"
        if (Regex("""^\d{1,2}:\d{2}$""").matches(normalized)) {
            return true
        }

        return false
    }

    fun isSelfOrSystemSender(sender: String): Boolean {
        val normalized = sender.trim().lowercase()
        return normalized.isEmpty() ||
            normalized == "you" ||
            normalized == "whatsapp" ||
            normalized == "whatsapp business" ||
            normalized == "status"
    }

    fun findInlineReplyAction(notification: Notification): InlineReplyAction? {
        val actions = notification.actions ?: return null
        for (action in actions) {
            val remoteInputs = action.remoteInputs
            val pendingIntent = action.actionIntent
            if (!remoteInputs.isNullOrEmpty() && pendingIntent != null) {
                return InlineReplyAction(
                    actionIntent = pendingIntent,
                    remoteInputs = remoteInputs
                )
            }
        }
        // Fallback: check WearableExtender actions if primary actions didn't expose RemoteInput
        val wearableActions = Notification.WearableExtender(notification).actions
        for (action in wearableActions) {
            val remoteInputs = action.remoteInputs
            val pendingIntent = action.actionIntent
            if (!remoteInputs.isNullOrEmpty() && pendingIntent != null) {
                return InlineReplyAction(
                    actionIntent = pendingIntent,
                    remoteInputs = remoteInputs
                )
            }
        }
        return null
    }

    fun extractMessage(
        packageName: String,
        notificationKey: String,
        notification: Notification,
        fallbackTimestamp: Long = System.currentTimeMillis()
    ): ParsedWhatsAppMessage? {
        if (!isSupportedPackage(packageName)) return null
        if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return null

        val extras = notification.extras ?: return null
        if (isGroupConversation(extras)) return null

        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        if (isSelfOrSystemSender(title)) return null

        val text = extractLatestMessageText(extras)?.trim().orEmpty()
        if (shouldIgnoreMessageText(text)) return null

        return ParsedWhatsAppMessage(
            sender = title,
            message = text,
            packageName = packageName,
            notificationKey = notificationKey,
            timestamp = notification.`when`.takeIf { it > 0L } ?: fallbackTimestamp
        )
    }

    private fun extractLatestMessageText(extras: Bundle): String? {
        // Prefer the last message in EXTRA_MESSAGES (MessagingStyle) when present
        @Suppress("DEPRECATION")
        val messagesArray = extras.getParcelableArray(Notification.EXTRA_MESSAGES)
        if (!messagesArray.isNullOrEmpty()) {
            val lastBundle = messagesArray.lastOrNull() as? Bundle
            val text = lastBundle?.getCharSequence("text")?.toString()
            if (!text.isNullOrBlank()) {
                return text
            }
        }

        // Fall back to EXTRA_TEXT
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        if (!text.isNullOrBlank()) {
            return text
        }

        return null
    }
}
