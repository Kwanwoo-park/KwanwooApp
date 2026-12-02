package com.kwanwoo.app.ui.model

import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

internal data class ChatMessageActions(val canEdit: Boolean, val canDeleteForEveryone: Boolean)

internal fun ChatMessage.availableActions(isAdmin: Boolean, serverNow: Instant?): ChatMessageActions {
    if (deleted || (type != "TALK" && type != "IMAGE") || (!mine && !isAdmin)) {
        return ChatMessageActions(false, false)
    }

    val sentAt = parseChatTime(registeredAt)
    val age = if (serverNow != null && sentAt != null) serverNow - sentAt else null
    val canEdit = type == "TALK" && !censored && (age == null || age < 1.days)
    val canDelete = isAdmin || age == null || age < 30.minutes
    return ChatMessageActions(canEdit, canDelete)
}

internal fun parseChatTime(timestamp: String): Instant? {
    if (timestamp.isBlank()) return null
    val localTimestamp = if (timestamp.length == 16) "$timestamp:00" else timestamp
    // Both message and read timestamps are server-local values. Compare them on the same clock.
    return runCatching { Instant.parse("${localTimestamp}Z") }.getOrNull()
}
