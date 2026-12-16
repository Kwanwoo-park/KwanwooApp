package com.kwanwoo.app.feature.chat

import com.kwanwoo.app.data.serverLocalTime
import com.kwanwoo.app.ui.model.ChatMessage
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

internal data class ChatMessageActions(val canEdit: Boolean, val canDeleteForAll: Boolean)

internal fun ChatMessage.withChange(change: ChatMessageChange): ChatMessage {
    if (deleted) return this
    return when (change.action) {
        "DELETED_FOR_ALL" -> copy(body = change.message ?: "삭제된 메시지입니다", deleted = true, images = emptyList(), sharedBoardId = null)
        "UPDATED" -> copy(body = change.message ?: body, edited = true, editedByAdmin = change.editedByAdmin)
        else -> this
    }
}

internal fun ChatMessage.availableActions(isAdmin: Boolean, serverNow: Instant?): ChatMessageActions {
    if (deleted || (type != "TALK" && type != "IMAGE") || (!mine && !isAdmin)) {
        return ChatMessageActions(false, false)
    }

    val sentAt = serverLocalTime(registeredAt)
    val age = if (serverNow != null && sentAt != null) serverNow - sentAt else null
    val canEdit = type == "TALK" && sharedBoardId == null && !censored && (age == null || age < 1.days)
    val canDelete = isAdmin || age == null || age < 30.minutes
    return ChatMessageActions(canEdit, canDelete)
}
