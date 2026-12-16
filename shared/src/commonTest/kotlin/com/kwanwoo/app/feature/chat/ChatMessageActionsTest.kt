package com.kwanwoo.app.feature.chat

import com.kwanwoo.app.data.serverLocalTime
import com.kwanwoo.app.ui.model.ChatMessage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

class ChatMessageActionsTest {
    @Test
    fun lateEditsKeepTextAndPhotosDeleted() {
        val photo = ChatMessage("id", "회원", "사진", "", false, type = "IMAGE", images = listOf("/photo.png"))
        val removed = photo.withChange(ChatMessageChange("id", "DELETED_FOR_ALL", "삭제되었습니다"))
        assertEquals(emptyList(), removed.images)
        assertEquals(true, removed.deleted)
        assertEquals("삭제되었습니다", removed.body)
        assertEquals(removed, removed.withChange(ChatMessageChange("id", "UPDATED", "이전 수정")))
    }

    private val message = ChatMessage(
        id = "message-1",
        sender = "회원",
        body = "안녕하세요",
        time = "19:00",
        mine = true,
        registeredAt = "2026-12-02T19:00:00",
    )

    @Test
    fun ownerActionsExpireAtTheServerDeadlines() {
        assertEquals(ChatMessageActions(true, true), actionsAt("2026-12-02T19:29:59.999999"))
        assertEquals(ChatMessageActions(true, false), actionsAt("2026-12-02T19:30"))
        assertEquals(ChatMessageActions(true, false), actionsAt("2026-12-03T18:59:59.999999"))
        assertEquals(ChatMessageActions(false, false), actionsAt("2026-12-03T19:00"))
    }

    @Test
    fun adminDeletesOldAndEditsRecentMessages() {
        val otherMessage = message.copy(mine = false)
        val recent = serverLocalTime("2026-12-02T19:29:59")
        assertEquals(ChatMessageActions(false, false), otherMessage.availableActions(isAdmin = false, serverNow = recent))
        assertEquals(ChatMessageActions(true, true), otherMessage.availableActions(isAdmin = true, serverNow = recent))
        val old = serverLocalTime("2026-12-03T19:00")
        assertEquals(ChatMessageActions(false, true), otherMessage.availableActions(isAdmin = true, serverNow = old))
    }

    @Test
    fun messageTypeLimitsActionsWithoutClock() {
        assertEquals(ChatMessageActions(false, true), message.copy(sharedBoardId = 42).availableActions(isAdmin = false, serverNow = null))
        assertEquals(ChatMessageActions(false, true), message.copy(type = "IMAGE").availableActions(isAdmin = false, serverNow = null))
        assertEquals(ChatMessageActions(false, true), message.copy(censored = true).availableActions(isAdmin = true, serverNow = null))
        assertEquals(ChatMessageActions(false, false), message.copy(deleted = true).availableActions(isAdmin = true, serverNow = null))
        assertEquals(ChatMessageActions(false, false), message.copy(type = "ENTER").availableActions(isAdmin = true, serverNow = null))
        assertEquals(ChatMessageActions(true, true), message.availableActions(isAdmin = false, serverNow = null))
    }

    @Test
    fun serverReadTimestampCanOmitZeroSeconds() {
        assertEquals(Instant.parse("2026-12-02T19:00:00Z"), serverLocalTime("2026-12-02T19:00"))
    }

    private fun actionsAt(timestamp: String) = message.availableActions(isAdmin = false, serverNow = serverLocalTime(timestamp))
}
