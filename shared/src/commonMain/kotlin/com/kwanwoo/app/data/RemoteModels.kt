package com.kwanwoo.app.data

import kotlinx.serialization.Serializable

@Serializable
data class LoginRequest(val email: String, val password: String)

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
)

@Serializable
data class LoginResponse(
    val result: Long,
    val accessToken: String,
    val refreshToken: String,
    val accessTokenExpiresAt: String = "",
    val refreshTokenExpiresAt: String = "",
    val member: RemoteMember,
)

@Serializable
data class RefreshResponse(
    val result: Long,
    val accessToken: String,
    val refreshToken: String,
)

@Serializable
data class ErrorResponse(val result: Long = -1, val message: String = "요청을 처리하지 못했습니다")

@Serializable
data class RemoteBoardImage(val id: Long = 0, val imgSrc: String = "")

@Serializable
data class RemoteBoard(
    val id: Long,
    val content: String = "",
    val member: RemoteMember,
    val img: List<RemoteBoardImage> = emptyList(),
    val registerTime: String = "",
)

@Serializable
data class BoardLoadResponse(
    val result: Long,
    val boards: List<RemoteBoard> = emptyList(),
    val nextCursor: Int? = null,
    val like: Map<String, Boolean> = emptyMap(),
    val like_count: Map<String, Long> = emptyMap(),
    val comment_count: Map<String, Long> = emptyMap(),
    val email: String = "",
)

@Serializable
data class RemoteComment(
    val id: Long,
    val comments: String = "",
    val member: RemoteMember,
    val replyCount: Int = 0,
)

@Serializable
data class CommentListResponse(
    val result: Long,
    val list: List<RemoteComment> = emptyList(),
    val totalCount: Long = 0,
    val nextCursor: Int = 0,
)

@Serializable
data class CommentCreateRequest(val id: Long, val comments: String)

@Serializable
data class ReplyCreateRequest(val id: Long, val reply: String)

@Serializable
data class RemoteReply(
    val id: Long,
    val reply: String = "",
    val member: RemoteMember,
    val commentMember: RemoteMember,
)

@Serializable
data class ReplyListResponse(
    val result: Long,
    val list: List<RemoteReply> = emptyList(),
    val totalCount: Long = 0,
    val nextCursor: Int = 0,
)

@Serializable
data class MemberSearchResponse(
    val result: Long,
    val list: List<RemoteMember> = emptyList(),
)

@Serializable
data class RemoteFavorite(
    val id: Long,
    val member: RemoteMember,
)

@Serializable
data class FavoriteListResponse(
    val result: Long,
    val list: List<RemoteFavorite> = emptyList(),
    val totalCount: Long = 0,
    val nextCursor: Int = 0,
)

@Serializable
data class RemoteAccount(
    val account: String,
    val amount: Long = 0,
    val name: String = "",
    val accountType: String = "DEPOSIT_WITHDRAWAL",
    val accountTypeName: String = "입출금",
    val accountStatus: String = "ACTIVE",
    val annualInterestRatePercent: Double = 0.0,
    val maturityAt: String? = null,
    val monthlySavingsDay: Int? = null,
)

@Serializable
data class AccountListResponse(
    val result: Long,
    val name: String = "",
    val list: List<RemoteAccount> = emptyList(),
)

@Serializable
data class WritePostRequest(val content: String, val visibility: String = "PUBLIC")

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
)

@Serializable
data class ChatRoomListResponse(val result: Long, val list: List<RemoteChatRoom> = emptyList())

@Serializable
data class RemoteChatMessage(
    val id: String,
    val message: String = "",
    val type: String = "TEXT",
    val member: RemoteMember? = null,
    val registerTime: String = "",
    val status: String = "ACTIVE",
    val edited: Boolean = false,
    val censored: Boolean = false,
    val editedByAdmin: Boolean = false,
    val deletedByAdmin: Boolean = false,
)

@Serializable
data class ChatMessageLoadResponse(
    val result: Long,
    val message: List<RemoteChatMessage> = emptyList(),
    val nextCursor: Int? = null,
)

@Serializable
data class SendChatMessageRequest(
    val message: String,
    val type: String = "TEXT",
    val roomId: String,
)

@Serializable
data class RemoteNotification(
    val id: Long,
    val message: String,
    val readStatus: String = "UNREAD",
    val notiGroup: String = "",
    val url: String? = null,
    val registerTime: String = "",
    val updateTime: String? = null,
)

@Serializable
data class NotificationListResponse(
    val result: Long,
    val list: List<RemoteNotification> = emptyList(),
)
