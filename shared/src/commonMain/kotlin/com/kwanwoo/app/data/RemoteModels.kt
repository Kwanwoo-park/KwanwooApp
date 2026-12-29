package com.kwanwoo.app.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlin.time.Instant

@Serializable
data class LoginRequest(val email: String, val password: String)

@Serializable
internal class AdminCodeRequest(val challenge: String, val code: String)

@Serializable
internal class AdminChallenge(
    val challenge: String,
    val emailSent: Boolean = true,
    val recoveryAvailable: Boolean = false,
    val authenticator: Boolean = false,
)

internal class AdminCodeRequired(val ticket: AdminChallenge) : Exception("관리자 인증이 필요합니다.")

@Serializable
data class RefreshRequest(val refreshToken: String)

@Serializable
data class OAuthExchangeRequest(val code: String)

@Serializable
data class RemoteMember(
    val id: Long = 0,
    val email: String = "",
    val name: String = "",
    val role: String = "USER",
    val profile: String = "",
    val visibility: String = "PUBLIC",
    val features: Set<String> = emptySet(),
    val acceptsSupport: Boolean = false,
)

@Serializable
data class LoginResponse(
    val result: Long,
    val accessToken: String,
    val refreshToken: String,
    val member: RemoteMember,
)

@Serializable
data class RefreshResponse(
    val result: Long,
    val accessToken: String,
    val refreshToken: String,
)

@Serializable
data class ErrorResponse(val message: String? = null, val code: String? = null, val result: JsonElement? = null)

@Serializable
data class RemoteBoardImage(val imgSrc: String = "")

@Serializable
data class RemoteBoard(
    val id: Long,
    val content: String = "",
    val member: RemoteMember,
    val img: List<RemoteBoardImage> = emptyList(),
    val registerTime: String = "",
    val visibility: BoardVisibility = BoardVisibility.PUBLIC,
    val price: Long = 0,
    val preview: String? = null,
    val locked: Boolean = false,
    val photoCount: Int = 0,
)

@Serializable
data class BoardLoadResponse(
    val result: Long,
    val boards: List<RemoteBoard> = emptyList(),
    val nextCursor: Int? = null,
    val like: Map<String, Boolean> = emptyMap(),
    val like_count: Map<String, Long> = emptyMap(),
    val comment_count: Map<String, Long> = emptyMap(),
    val bookmarkedIds: Set<Long> = emptySet(),
    val totalCount: Long? = null,
    val nextBefore: String? = null,
    val message: String? = null,
    val reaction: Map<String, String> = emptyMap(),
)

@Serializable
enum class BoardVisibility { PUBLIC, PRIVATE }

@Serializable
data class BoardDetailResponse(
    val board: RemoteBoard,
    val like: Boolean = false,
    val bookmarked: Boolean = false,
    val like_count: Long = 0,
    val comment_count: Long = 0,
    val previous: Long = 0,
    val next: Long = 0,
    val reaction: String = "",
)

@Serializable
data class LikeResponse(
    val result: Long,
    val liked: Boolean? = null,
    val count: Long? = null,
    val message: String? = null,
)

@Serializable
data class BookmarkResponse(val saved: Boolean)

@Serializable
data class RemoteComment(
    val id: Long,
    val comments: String = "",
    val member: RemoteMember? = null,
    val replyCount: Int = 0,
)

@Serializable
internal data class BoardInteractionPage<T>(
    val result: Long,
    val list: List<T> = emptyList(),
    val totalCount: Long = 0,
    val nextCursor: Int = 0,
    val following: Map<String, Boolean> = emptyMap(),
)

@Serializable
data class CommentRequest(val id: Long, val comments: String? = null)

@Serializable
data class ReplyRequest(val reply: String, val id: Long? = null)

@Serializable
data class RemoteReply(
    val id: Long,
    val reply: String = "",
    val member: RemoteMember,
    val commentMember: RemoteMember,
)

@Serializable
internal data class MemberSearchHit(val id: Long, val name: String, val profile: String = "")

@Serializable
internal data class MemberSearchResponse(
    val result: Long,
    val list: List<MemberSearchHit>,
    val nextBeforeId: Long? = null,
)

@Serializable
internal data class ProfileVisibility(val visibility: String)

@Serializable
data class RemoteFavorite(
    val id: Long,
    val member: RemoteMember,
    val emoji: String = "❤️",
)

@Serializable
data class RemoteAccount(
    val account: String,
    val amount: Long = 0,
    val name: String = "",
    val accountType: String = "DEPOSIT_WITHDRAWAL",
    val accountTypeName: String = "",
    val accountStatus: String = "ACTIVE",
    @SerialName("annualInterestRatePercent") val annualRatePercent: Double = 0.0,
    val maturityAt: String? = null,
    val monthlySavingsDay: Int? = null,
    val monthlySavingsAmount: Long? = null,
    @SerialName("savingsSourceAccount") val savingsSource: String? = null,
    @SerialName("nextSavingsPaymentDate") val nextPaymentDate: String? = null,
    val maturityMonths: Int? = null,
    val estimatedInterest: Long? = null,
    val outgoingTransferAllowed: Boolean? = null,
    val depositAllowed: Boolean? = null,
)

@Serializable
data class AccountListResponse(
    val result: Long,
    val list: List<RemoteAccount> = emptyList(),
)

@Serializable
data class WritePostRequest(val content: String, val visibility: BoardVisibility, val id: Long? = null)

@Serializable
data class ResultResponse(val result: Long, val message: String? = null)

@Serializable
data class RemoteChatRoom(
    val roomId: String,
    val name: String = "채팅방",
    val lastMessage: String? = null,
    val lastChatTime: String? = null,
    val unreadCount: Long = 0,
    val participants: List<RemoteMember> = emptyList(),
    val groupName: String? = null,
) {
    val shareName: String get() = groupName?.takeIf(String::isNotBlank)
        ?: name.takeUnless(legacyDirectName::matches)
        ?: participants.joinToString(" · ") { it.name }.ifBlank { "1대1 대화" }
}

// Older servers send the internal pair of email addresses after a peer leaves.
internal val legacyDirectName = Regex("""[^\s@]+@[^\s@]+ [^\s@]+@[^\s@]+""")

@Serializable
data class ChatRoomListResponse(val result: Long, val list: List<RemoteChatRoom> = emptyList())

@Serializable
data class RemoteChatMessage(
    val id: String,
    val message: String = "",
    val type: String = "TALK",
    val member: RemoteMember? = null,
    val registerTime: String = "",
    val status: String = "ACTIVE",
    val edited: Boolean = false,
    val censored: Boolean = false,
    val editedByAdmin: Boolean = false,
    val deletedByAdmin: Boolean = false,
    val list: List<String> = emptyList(),
    val replyToId: String? = null,
    val email: String? = null,
    val sharedBoardId: Long? = null,
) {
    val senderEmail: String? get() = member?.email?.takeIf(String::isNotBlank) ?: email
}

@Serializable
data class RemoteChatImage(val imgSrc: String)

@Serializable
data class ChatMessageLoadResponse(
    val message: List<RemoteChatMessage> = emptyList(),
    val nextCursor: Int? = null,
    val img: Map<String, List<RemoteChatImage>> = emptyMap(),
    val hasMore: Boolean = false,
    val lastReadAt: String? = null,
    val lastReadId: String? = null,
    val before: String? = null,
    val serverTime: String? = null,
)

@Serializable
data class SendChatMessageRequest(
    val id: String,
    val message: String,
    val type: String,
    val roomId: String,
    val replyToId: String? = null,
)

@Serializable
data class ChatMemberRequest(val email: String)

@Serializable
data class ChatRoomCreateResponse(val room: RemoteChatRoom)

@Serializable
data class RemoteNotification(
    val id: Long,
    val message: String,
    val readStatus: String = "UNREAD",
    val notiGroup: String = "",
    val url: String? = null,
    val registerTime: String = "",
    val updateTime: String? = null,
    val targetId: String? = null,
    val commentId: Long? = null,
    val replyId: Long? = null,
)

internal fun serverLocalTime(timestamp: String): Instant? {
    if (timestamp.isBlank()) return null
    val localTimestamp = if (timestamp.length == 16) "$timestamp:00" else timestamp
    // Compare server-local timestamps on the same clock, including fractional seconds.
    return runCatching { Instant.parse("${localTimestamp}Z") }.getOrNull()
}

// The server returns a one-based next cursor, with zero marking the last page.
internal fun nextPageIndex(currentPage: Int, nextCursor: Int?): Int? =
    nextCursor?.takeIf { it > 0 }?.minus(1)?.takeIf { it > currentPage }
