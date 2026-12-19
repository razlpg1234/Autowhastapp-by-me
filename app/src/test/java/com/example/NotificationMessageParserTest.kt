package com.example

import com.example.service.NotificationMessageParser
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationMessageParserTest {

    @Test
    fun supportsOnlyWhatsAppAndWhatsAppBusiness() {
        assertTrue(NotificationMessageParser.isSupportedPackage("com.whatsapp"))
        assertTrue(NotificationMessageParser.isSupportedPackage("com.whatsapp.w4b"))
        assertFalse(NotificationMessageParser.isSupportedPackage("org.telegram.messenger"))
        assertFalse(NotificationMessageParser.isSupportedPackage(null))
    }

    @Test
    fun ignoresMediaAndVoicePlaceholders() {
        assertTrue(NotificationMessageParser.shouldIgnoreMessageText("Voice message"))
        assertTrue(NotificationMessageParser.shouldIgnoreMessageText("Voice message (0:14)"))
        assertTrue(NotificationMessageParser.shouldIgnoreMessageText("🎤 Voice message (0:09)"))
        assertTrue(NotificationMessageParser.shouldIgnoreMessageText("Photo"))
        assertTrue(NotificationMessageParser.shouldIgnoreMessageText("📷 Photo"))
        assertTrue(NotificationMessageParser.shouldIgnoreMessageText("Sticker"))
        assertTrue(NotificationMessageParser.shouldIgnoreMessageText("GIF"))
        assertTrue(NotificationMessageParser.shouldIgnoreMessageText("Video"))
        assertTrue(NotificationMessageParser.shouldIgnoreMessageText("ভয়েস মেসেজ"))
        assertTrue(NotificationMessageParser.shouldIgnoreMessageText("ছবি"))
        assertTrue(NotificationMessageParser.shouldIgnoreMessageText("স্টিকার"))
        assertTrue(NotificationMessageParser.shouldIgnoreMessageText("3 new messages"))
        assertTrue(NotificationMessageParser.shouldIgnoreMessageText("This message was deleted"))
    }

    @Test
    fun allowsRealEnglishAndBanglaMessages() {
        assertFalse(NotificationMessageParser.shouldIgnoreMessageText("Hey, are you free today?"))
        assertFalse(NotificationMessageParser.shouldIgnoreMessageText("ভাই, কখন ফ্রি হবেন?"))
        assertFalse(NotificationMessageParser.shouldIgnoreMessageText("Please call me after 6 PM"))
        assertFalse(NotificationMessageParser.shouldIgnoreMessageText("Can you send me the document when you reach home?"))
    }
}
