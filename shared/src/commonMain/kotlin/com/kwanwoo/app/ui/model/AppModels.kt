package com.kwanwoo.app.ui.model

import com.kwanwoo.app.data.BoardVisibility
import com.kwanwoo.app.data.RemoteMember

enum class Screen {
    Feed,
    PostDetail,
    Search,
    Write,
    Chats,
    ChatRoom,
    Notifications,
    Profile,
    MemberDetail,
    Account,
    AccountTransactions,
    Todos,
    Memos,
}

data class Post(
    val id: Long,
    val author: String,
    val content: String,
    val images: List<String>,
    val likeCount: Int,
    val commentCount: Int,
    val date: String,
    val liked: Boolean = false,
    val profileUrl: String = "",
    val memberEmail: String = "",
    val bookmarked: Boolean = false,
    val visibility: BoardVisibility = BoardVisibility.PUBLIC,
)

data class PostComment(
    val id: Long,
    val author: String,
    val body: String,
    val replyCount: Int,
    val profileUrl: String = "",
    val authorEmail: String = "",
    val replies: List<PostReply> = emptyList(),
    val repliesExpanded: Boolean = false,
    val repliesLoading: Boolean = false,
    val repliesError: String? = null,
)

data class PostReply(
    val id: Long,
    val author: String,
    val body: String,
    val targetAuthor: String,
    val profileUrl: String = "",
    val authorEmail: String = "",
)

data class Member(
    val name: String,
    val color: Long,
    val profileUrl: String = "",
    val email: String = "",
)

data class ChatRoom(
    val roomId: String,
    val name: String,
    val message: String,
    val time: String,
    val unread: Int,
    val color: Long,
    val profileUrl: String = "",
    val participants: List<Member> = emptyList(),
)

data class ChatMessage(
    val id: String,
    val sender: String,
    val body: String,
    val time: String,
    val mine: Boolean,
    val edited: Boolean = false,
    val deleted: Boolean = false,
    val registeredAt: String = "",
    val type: String = "TALK",
    val images: List<String> = emptyList(),
    val replyToId: String? = null,
    val censored: Boolean = false,
    val editedByAdmin: Boolean = false,
    val author: RemoteMember? = null,
)

data class Account(
    val name: String,
    val type: String,
    val number: String,
    val amount: String,
    val detail: String,
)
