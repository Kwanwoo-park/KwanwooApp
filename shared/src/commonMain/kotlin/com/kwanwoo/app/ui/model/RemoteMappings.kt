package com.kwanwoo.app.ui.model

import com.kwanwoo.app.core.network.absoluteServerUrl
import com.kwanwoo.app.data.BoardDetailResponse
import com.kwanwoo.app.data.BoardLoadResponse
import com.kwanwoo.app.data.RemoteAccount
import com.kwanwoo.app.data.RemoteBoard
import com.kwanwoo.app.data.RemoteChatRoom
import com.kwanwoo.app.data.RemoteComment
import com.kwanwoo.app.data.RemoteMember
import com.kwanwoo.app.data.RemoteReply
import com.kwanwoo.app.feature.account.groupedDigits
import com.kwanwoo.app.feature.account.interestDetails
import com.kwanwoo.app.feature.account.typeLabel

internal data class PostDetail(val post: Post, val previous: Long, val next: Long)

internal fun BoardLoadResponse.toUiPosts(): List<Post> = boards.map { board ->
    val key = board.id.toString()
    val mine = reaction[key] ?: if (like[key] == true) "❤️" else ""
    board.toUiPost(mine, like_count[key] ?: 0, comment_count[key] ?: 0, board.id in bookmarkedIds)
}

internal fun BoardDetailResponse.toUiDetail(): PostDetail =
    PostDetail(board.toUiPost(reaction.ifEmpty { if (like) "❤️" else "" }, like_count, comment_count, bookmarked), previous, next)

private fun RemoteBoard.toUiPost(reaction: String, likeCount: Long, commentCount: Long, bookmarked: Boolean): Post = Post(
    id = id,
    author = member.name,
    content = if (locked) "" else content,
    images = if (locked) emptyList() else img.mapNotNull { it.imgSrc.takeIf(String::isNotBlank)?.absoluteServerUrl() },
    likeCount = likeCount.toInt(),
    commentCount = commentCount.toInt(),
    date = registerTime.replace('T', ' ').take(16),
    reaction = reaction,
    profileUrl = member.profile.absoluteServerUrl(),
    memberEmail = member.email,
    authorId = member.id,
    acceptsSupport = member.acceptsSupport,
    bookmarked = bookmarked,
    visibility = visibility,
    price = price,
    preview = preview.orEmpty(),
    locked = locked,
    photoCount = photoCount.coerceAtLeast(img.size),
)

internal fun Post.toAuthor() = RemoteMember(id = authorId, email = memberEmail, name = author, profile = profileUrl, acceptsSupport = acceptsSupport)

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
    type = typeLabel,
    number = account,
    amount = "${amount.groupedDigits()}원",
    detail = interestDetails().joinToString("\n").ifBlank { "자유로운 입출금과 송금" },
)

internal fun RemoteChatRoom.toUiChatRoom(): ChatRoom = ChatRoom(
    roomId = roomId,
    name = shareName,
    message = lastMessage ?: "아직 메시지가 없습니다",
    time = lastChatTime?.replace('T', ' ')?.take(16) ?: "",
    unread = unreadCount.toInt(),
    participants = participants,
)
