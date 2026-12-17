package com.kwanwoo.app.feature.chat

import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.studyUrl
import com.kwanwoo.app.data.BoardPreview
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.RemoteChatRoom
import com.kwanwoo.app.data.RemoteMember
import io.ktor.client.call.body
import io.ktor.client.request.parameter
import io.ktor.client.request.setBody
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.URLBuilder
import io.ktor.http.Url
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable

private val roomIdentifier = Regex("[a-zA-Z0-9_-]{1,128}")

internal fun roomIdFromInvite(text: String): String? {
    val value = text.trim()
    if (roomIdentifier.matches(value)) return value
    return studyUrl(value)?.let(::chatRoomId)
}

internal fun chatRoomId(url: Url): String? =
    url.takeIf { it.encodedPath == "/chat/chatRoom" }?.parameters?.get("roomId")?.takeIf(roomIdentifier::matches)

internal fun chatRoomWebUrl(roomId: String, acceptCallId: String? = null): String {
    require(roomIdentifier.matches(roomId))
    return URLBuilder("${KwanwooApi.BASE_URL}/chat/chatRoom").apply {
        parameters.append("roomId", roomId)
        acceptCallId?.let { parameters.append("acceptAudioCall", it) }
    }.buildString()
}

@Serializable
internal data class CreatedRoom(val result: Long, val roomId: String? = null)

@Serializable
private data class ShareReceipt(val id: String, val result: Long)

@Serializable
private data class BoardShareRequest(val id: String, val roomId: String, val boardId: Long)

internal suspend fun KwanwooApi.shareBoard(boardId: Long, roomId: String, messageId: String) {
    val receipt = authorizedPost("/api/chat/message/share-board", BoardShareRequest(messageId, roomId, boardId)).body<ShareReceipt>()
    if (receipt.result != 1L || receipt.id != messageId) throw ApiException("게시글 공유를 확인하지 못했습니다.")
}

internal suspend fun KwanwooApi.sharedPreviews(ids: List<Long>): List<BoardPreview> =
    authorizedRequest("/api/board/shared-previews") { parameter("ids", ids.joinToString(",")) }.body()

@Serializable
internal data class ChatParticipant(val name: String, val email: String, val profile: String? = null, val me: Boolean = false)

@Serializable
internal data class ChatRoomDetails(val roomId: String, val name: String, val participants: List<ChatParticipant>)

@Serializable
internal data class ChatRoomImage(val id: Long, val messageId: String, val imgSrc: String, val sentAt: String = "", val senderName: String = "")

@Serializable
internal data class ChatRoomImages(val images: List<ChatRoomImage>, val nextCursor: Long? = null)

internal suspend fun KwanwooApi.createGroupChat(name: String): CreatedRoom =
    authorizedRequest("/api/chat/createRoom", HttpMethod.Post) { parameter("name", name) }.body()

internal suspend fun KwanwooApi.createGroupRoom(name: String, knownIds: Set<String>): RemoteChatRoom? {
    val created = createGroupChat(name)
    if (created.result <= 0) throw ApiException("채팅방을 만들지 못했습니다", result = created.result)
    created.roomId?.let { id ->
        if (!roomIdentifier.matches(id) || id in knownIds) return null
        return RemoteChatRoom(roomId = id, name = name, groupName = name)
    }

    // Legacy servers expose only the numeric row ID. Never repeat the creation or guess between matches.
    return try {
        loadChatRooms().singleOrNull { it.roomId !in knownIds && it.shareName == name }
    } catch (exception: CancellationException) {
        throw exception
    } catch (exception: Exception) {
        if (exception is ApiException && exception.statusCode == 401) throw exception
        null
    }
}

internal suspend fun KwanwooApi.setRoomMembership(roomId: String, join: Boolean) {
    require(roomIdentifier.matches(roomId))
    authorizedRequest("/api/chat/rooms/$roomId/membership", if (join) HttpMethod.Put else HttpMethod.Delete)
}

internal suspend fun KwanwooApi.loadRoomDetails(roomId: String): ChatRoomDetails {
    require(roomIdentifier.matches(roomId))
    return authorizedGet("/api/chat/rooms/$roomId/details").body()
}

internal suspend fun KwanwooApi.openAdminRoom(roomId: String): RemoteChatRoom =
    loadChatRooms().firstOrNull { it.roomId == roomId } ?: joinRoom(roomId)

internal suspend fun KwanwooApi.joinRoom(roomId: String): RemoteChatRoom {
    setRoomMembership(roomId, join = true)
    val details = loadRoomDetails(roomId)
    val others = details.participants.filterNot { it.me }.map {
        RemoteMember(name = it.name, email = it.email, profile = it.profile.orEmpty())
    }
    return RemoteChatRoom(roomId = details.roomId, name = details.name, participants = others)
}

internal suspend fun KwanwooApi.loadRoomImages(roomId: String, cursor: Long?): ChatRoomImages =
    authorizedRequest("/api/chat/rooms/$roomId/images") {
        cursor?.let { parameter("cursor", it) }
    }.body()

@Serializable
internal data class ChatPoll(
    val id: Long,
    val title: String,
    val options: List<String>,
    val counts: List<Long>,
    val myChoice: Int? = null,
    val endsAt: String = "",
    val closed: Boolean = false,
)

@Serializable
internal data class ChatPollDraft(val title: String, val options: List<String>, val durationHours: Int)

@Serializable
private data class PollChoice(val optionIndex: Int)

internal suspend fun KwanwooApi.loadRoomPolls(roomId: String): List<ChatPoll> =
    authorizedGet("/api/chat/rooms/$roomId/polls").body()

internal suspend fun KwanwooApi.createRoomPoll(roomId: String, draft: ChatPollDraft) {
    authorizedPost("/api/chat/rooms/$roomId/polls", draft)
}

internal suspend fun KwanwooApi.voteInRoomPoll(roomId: String, pollId: Long, index: Int) {
    authorizedRequest("/api/chat/rooms/$roomId/polls/$pollId/vote", HttpMethod.Put) {
        setBody(PollChoice(index))
    }
}

@Serializable
internal data class IncomingCall(
    val callId: String,
    val roomId: String,
    val senderName: String? = null,
    val senderEmail: String? = null,
    val video: Boolean = false,
)

@Serializable
internal data class AudioCallPreference(val enabled: Boolean)

internal suspend fun KwanwooApi.loadIncomingCall(): IncomingCall? {
    val response = authorizedRequest("/api/chat/audio/incoming", retryBurst = true)
    return if (response.status == HttpStatusCode.NoContent) null else response.body()
}

internal suspend fun KwanwooApi.rejectIncomingCall(callId: String) {
    require(roomIdentifier.matches(callId))
    authorizedRequest("/api/chat/audio/$callId/reject", HttpMethod.Post)
}

internal suspend fun KwanwooApi.callAlertSetting(): AudioCallPreference =
    authorizedRequest("/api/chat/audio/preference", retryBurst = true).body()

internal suspend fun KwanwooApi.setCallAlerts(enabled: Boolean): AudioCallPreference =
    authorizedRequest("/api/chat/audio/preference", HttpMethod.Patch) { setBody(AudioCallPreference(enabled)) }.body()
