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
    val reaction: String = "",
    val profileUrl: String = "",
    val memberEmail: String = "",
    val authorId: Long = 0,
    val bookmarked: Boolean = false,
    val visibility: BoardVisibility = BoardVisibility.PUBLIC,
    val price: Long = 0,
    val preview: String = "",
    val locked: Boolean = false,
    val photoCount: Int = 0,
    val acceptsSupport: Boolean = false,
) {
    val liked: Boolean get() = reaction.isNotEmpty()
}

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

data class ChatRoom(
    val roomId: String,
    val name: String,
    val message: String,
    val time: String,
    val unread: Int,
    val participants: List<RemoteMember> = emptyList(),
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
    val sharedBoardId: Long? = null,
)

data class Account(
    val name: String,
    val type: String,
    val number: String,
    val amount: String,
    val detail: String,
)
