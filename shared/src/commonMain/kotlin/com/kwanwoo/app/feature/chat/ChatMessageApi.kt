package com.kwanwoo.app.feature.chat

import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.MobileFeature
import com.kwanwoo.app.data.ChatMessageLoadResponse
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.RemoteChatImage
import com.kwanwoo.app.data.RemoteChatMessage
import com.kwanwoo.app.data.SendChatMessageRequest
import io.ktor.client.call.body
import io.ktor.client.request.parameter
import io.ktor.client.request.setBody
import io.ktor.http.HttpMethod
import kotlin.uuid.Uuid
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable

internal const val CENSORED_CHAT_TEXT = "<부적절한 내용이 포함되어 검열되었습니다>"
internal class ChatAccountSuspended : Exception("금칙어 사용으로 계정이 정지되었습니다.")

@Serializable
internal data class ChatTextDraft(val original: String, val request: SendChatMessageRequest)

internal suspend fun KwanwooApi.prepareChatText(
    roomId: String, text: String, replyToId: String?, previous: ChatTextDraft?,
): ChatTextDraft {
    val original = text.trim()
    if (original.length !in 1..255) throw ApiException("메시지를 1~255자로 입력해 주세요.")
    if (previous != null && previous.original == original &&
        previous.request.roomId == roomId && previous.request.replyToId == replyToId) return previous
    val checked = checkChatText(original)
    return ChatTextDraft(original, SendChatMessageRequest(Uuid.random().toString(), checked, "TALK", roomId, replyToId))
}

internal suspend fun KwanwooApi.loadChatPage(roomId: String, cursor: Int = 0, limit: Int = 50, before: String? = null): ChatMessageLoadResponse =
    authorizedRequest(if (cursor == 0) "/api/chat/load" else "/api/chat/previous/load", retryBurst = true) {
        parameter("roomId", roomId)
        parameter("cursor", cursor)
        if (before != null) parameter("before", before)
        parameter("limit", limit)
    }.body()

internal suspend fun KwanwooApi.loadMissedChat(roomId: String, after: String): ChatMessageLoadResponse =
    authorizedRequest("/api/chat/missed", retryBurst = true) {
        parameter("roomId", roomId)
        parameter("after", after)
    }.body()

@Serializable
internal data class ChatMessageReference(
    val message: RemoteChatMessage,
    val img: Map<String, List<RemoteChatImage>> = emptyMap(),
)

internal suspend fun KwanwooApi.loadChatReference(roomId: String, messageId: String): ChatMessageReference =
    authorizedRequest("/api/chat/message/$messageId/reference") { parameter("roomId", roomId) }.body()

internal suspend fun KwanwooApi.setChatPresence(roomId: String, active: Boolean, through: String? = null) {
    val state = if (active) "active" else "inactive"
    authorizedRequest("/api/chat/presence/$state", HttpMethod.Post) {
        parameter("roomId", roomId)
        if (active && through != null) parameter("through", through)
    }
}

@Serializable
private data class ChatEditRequest(val message: String)

internal suspend fun KwanwooApi.editChatMessage(id: String, message: String) {
    authorizedRequest("/api/chat/message/$id", HttpMethod.Patch) { setBody(ChatEditRequest(message)) }
}

internal suspend fun KwanwooApi.deleteChatMessage(id: String, forEveryone: Boolean) {
    authorizedRequest("/api/chat/message/$id", HttpMethod.Delete) {
        parameter("scope", if (forEveryone) "ALL" else "ME")
    }
}

internal suspend fun KwanwooApi.confirmChatMessage(
    request: SendChatMessageRequest, awaitBroadcast: suspend () -> Unit,
): RemoteChatMessage? {
    // The room broadcast is sent after the database commit. Only a missing echo needs a receipt.
    if (withTimeoutOrNull(8_000) { awaitBroadcast(); true } == true) return null
    if (!supports(MobileFeature.CHAT_RECEIPT)) {
        throw ApiException("메시지 저장을 확인하지 못했습니다. 같은 메시지를 다시 보낼 수 있습니다.")
    }
    return try {
        val saved = authorizedRequest("/api/chat/message/${request.id}/receipt") {
            parameter("roomId", request.roomId)
        }.body<RemoteChatMessage>()
        if (saved.id != request.id) throw ApiException("전송한 메시지의 저장 여부를 확인하지 못했습니다.")
        saved
    } catch (exception: ApiException) {
        if (exception.statusCode != 404) throw exception
        throw ApiException("메시지 저장을 확인하지 못했습니다. 같은 메시지를 다시 보낼 수 있습니다.")
    }
}
