package com.kwanwoo.app.ui.model

import com.kwanwoo.app.data.BoardDetailResponse
import com.kwanwoo.app.data.BoardLoadResponse
import com.kwanwoo.app.data.RemoteAccount
import com.kwanwoo.app.data.RemoteBoard
import com.kwanwoo.app.data.RemoteChatRoom
import com.kwanwoo.app.data.RemoteComment
import com.kwanwoo.app.data.RemoteMember
import com.kwanwoo.app.data.RemoteReply
import com.kwanwoo.app.data.absoluteServerUrl
import com.kwanwoo.app.data.groupedDigits
import com.kwanwoo.app.data.interestDetails
import com.kwanwoo.app.ui.model.Account
import com.kwanwoo.app.ui.model.ChatRoom
import com.kwanwoo.app.ui.model.Member
import com.kwanwoo.app.ui.model.Post
import com.kwanwoo.app.ui.model.PostComment
import com.kwanwoo.app.ui.model.PostReply

internal data class PostDetail(val post: Post, val previous: Long, val next: Long)

internal fun BoardLoadResponse.toUiPosts(): List<Post> = boards.map { board ->
    val key = board.id.toString()
    board.toUiPost(like[key] == true, like_count[key] ?: 0, comment_count[key] ?: 0, board.id in bookmarkedIds)
}

internal fun BoardDetailResponse.toUiDetail(): PostDetail =
    PostDetail(board.toUiPost(like, like_count, comment_count, bookmarked), previous, next)

private fun RemoteBoard.toUiPost(liked: Boolean, likeCount: Long, commentCount: Long, bookmarked: Boolean): Post = Post(
    id = id,
    author = member.name,
    content = content,
    images = img.mapNotNull { it.imgSrc.takeIf(String::isNotBlank)?.absoluteServerUrl() },
    likeCount = likeCount.toInt(),
    commentCount = commentCount.toInt(),
    date = registerTime.replace('T', ' ').take(16),
    liked = liked,
    profileUrl = member.profile.absoluteServerUrl(),
    memberEmail = member.email,
    bookmarked = bookmarked,
    visibility = visibility,
)

internal fun Post.toAuthor() = RemoteMember(email = memberEmail, name = author, profile = profileUrl)

internal fun RemoteMember.toUiMember(): Member = Member(
    name = name,
    color = 0xFF2563EB,
    profileUrl = profile.absoluteServerUrl(),
    email = email,
)

internal fun RemoteComment.toUiPostComment(): PostComment = PostComment(
    id = id,
    author = member?.name.orEmpty().ifBlank { "알 수 없는 회원" },
    body = comments,
    replyCount = replyCount,
    profileUrl = member?.profile?.absoluteServerUrl().orEmpty(),
    authorEmail = member?.email.orEmpty(),
)

internal fun RemoteReply.toUiPostReply(): PostReply = PostReply(
    id = id,
    author = member.name,
    body = reply.removePrefix("@${commentMember.name} "),
    targetAuthor = commentMember.name,
    profileUrl = member.profile.absoluteServerUrl(),
    authorEmail = member.email,
)

internal fun RemoteAccount.toUiAccount(): Account = Account(
    name = name,
    type = accountTypeName,
    number = account,
    amount = "${amount.groupedDigits()}원",
    detail = interestDetails().joinToString("\n").ifBlank { "자유로운 입출금과 송금" },
)

internal fun RemoteChatRoom.toUiChatRoom(): ChatRoom = ChatRoom(
    roomId = roomId,
    name = name,
    message = lastMessage ?: "아직 메시지가 없습니다",
    time = lastChatTime?.replace('T', ' ')?.take(16) ?: "",
    unread = unreadCount.toInt(),
    color = 0xFF2563EB,
    profileUrl = participants.firstOrNull()?.profile?.absoluteServerUrl() ?: "",
    participants = participants.map(RemoteMember::toUiMember),
)
