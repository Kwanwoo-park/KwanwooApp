package com.kwanwoo.app.feature.chat

import com.kwanwoo.app.data.KwanwooApi
import io.ktor.client.call.body
import io.ktor.client.request.parameter
import kotlinx.serialization.Serializable

@Serializable
internal data class ChatSearchHit(val id: String, val text: String, val sentAt: String)

internal data class ChatSearchPage(val hits: List<ChatSearchHit>, val hasNext: Boolean)

internal suspend fun KwanwooApi.searchChat(
    roomId: String, query: String, from: String, to: String, page: Int = 0,
): ChatSearchPage {
    val response = authorizedRequest("/api/chat/messages/search") {
        parameter("page", page)
        parameter("roomId", roomId)
        parameter("query", query.trim())
        if (from.isNotBlank()) parameter("from", from)
        if (to.isNotBlank()) parameter("to", to)
    }
    return ChatSearchPage(response.body(), response.headers["X-Has-Next"].toBoolean())
}
