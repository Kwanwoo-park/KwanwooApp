package com.kwanwoo.app.feature.chat

import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import com.kwanwoo.app.data.serverLocalTime
import com.kwanwoo.app.ui.model.ChatMessage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChatSearchTest {
    @Test
    fun datesAndReadBoundaryUseServerLocalTime() {
        assertEquals("2026년 12월 12일 (토)", chatDateLabel("2026-12-12"))
        assertNull(chatDateLabel("invalid"))
        fun message(id: String, sentAt: String, mine: Boolean = false) =
            ChatMessage(id, "", "", "", mine, registeredAt = sentAt)
        val messages = listOf(
            message("later", "2026-12-12T00:02"),
            message("first-unread", "2026-12-11T23:59:59.100001"),
            message("mine", "2026-12-11T23:59:59.100000", true),
            message("read", "2026-12-11T23:59:59.099999"),
            message("no-time", ""),
        )
        assertEquals("first-unread", firstUnreadId(messages, serverLocalTime("2026-12-11T23:59:59.099999")))
        assertNull(firstUnreadId(messages, serverLocalTime("2026-12-12T00:02")))
        assertNull(firstUnreadId(messages, null))
    }

    @Test
    fun allLiteralHighlightsPreserveText() {
        val text = "[C++] c++ & 씨플러스"
        val style = SpanStyle(fontWeight = FontWeight.Bold)
        val highlighted = highlightMatches(text, "c++", style)
        assertEquals(text, highlighted.text)
        assertEquals(listOf(1 to 4, 6 to 9), highlighted.spanStyles.map { it.start to it.end })
        assertTrue(highlightMatches(text, "", style).spanStyles.isEmpty())
    }
}
