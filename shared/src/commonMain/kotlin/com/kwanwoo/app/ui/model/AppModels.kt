package com.kwanwoo.app.ui.model

import com.kwanwoo.app.data.BoardVisibility
import com.kwanwoo.app.generated.resources.Res
import com.kwanwoo.app.generated.resources.feed_city
import com.kwanwoo.app.generated.resources.feed_memory
import com.kwanwoo.app.generated.resources.feed_profile
import org.jetbrains.compose.resources.DrawableResource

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
    val handle: String,
    val content: String,
    val images: List<AppImage>,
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
    val handle: String,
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
    val handle: String,
    val body: String,
    val targetAuthor: String,
    val profileUrl: String = "",
    val authorEmail: String = "",
)

data class AppImage(
    val resource: DrawableResource? = null,
    val remoteUrl: String? = null,
)

data class Member(
    val name: String,
    val handle: String,
    val color: Long,
    val description: String,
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
)

data class AppNotification(
    val id: Long,
    val title: String,
    val body: String,
    val time: String,
    val isRead: Boolean,
)

data class Account(
    val name: String,
    val type: String,
    val number: String,
    val amount: String,
    val detail: String,
)

object SampleData {
    val posts = listOf(
        Post(
            id = 1,
            author = "관우",
            handle = "kwanwoo",
            content = "여행에서 마주친 풍경을 기록합니다. 사진을 좌우로 넘겨보세요.",
            images = listOf(Res.drawable.feed_city, Res.drawable.feed_profile, Res.drawable.feed_memory).map { AppImage(resource = it) },
            likeCount = 24,
            commentCount = 7,
            date = "2026.08.10",
            liked = true,
        ),
        Post(
            id = 2,
            author = "민지",
            handle = "minji_daily",
            content = "오늘도 좋은 하루. 작은 순간을 오래 기억하고 싶어요.",
            images = listOf(AppImage(resource = Res.drawable.feed_memory)),
            likeCount = 18,
            commentCount = 3,
            date = "2026.08.09",
        ),
        Post(
            id = 3,
            author = "서준",
            handle = "seojun",
            content = "Kwanwoo APP 첫 게시글입니다!",
            images = listOf(AppImage(resource = Res.drawable.feed_city)),
            likeCount = 9,
            commentCount = 1,
            date = "2026.08.08",
        ),
    )

    fun newPost(content: String) = Post(
        id = (posts.maxOfOrNull { it.id } ?: 0) + 100,
        author = "관우",
        handle = "kwanwoo",
        content = content,
        images = listOf(AppImage(resource = Res.drawable.feed_city)),
        likeCount = 0,
        commentCount = 0,
        date = "방금",
    )

    val members = listOf(
        Member("박관우", "kwanwoo", 0xFF2563EB, "사진과 개발 이야기를 기록합니다."),
        Member("김민지", "minji_daily", 0xFFDB2777, "평범한 하루의 작은 행복"),
        Member("이서준", "seojun", 0xFF059669, "여행 · 음악 · 커피"),
        Member("최유진", "yujin", 0xFF7C3AED, "반가워요!"),
    )

    val chatRooms = listOf(
        ChatRoom("sample-1", "김민지", "사진 정말 잘 나왔다!", "오후 6:32", 2, 0xFFDB2777),
        ChatRoom("sample-2", "이서준 · 최유진", "이번 주말에 만나요", "어제", 0, 0xFF059669),
        ChatRoom("sample-3", "프로젝트 스터디", "관우님이 사진을 보냈습니다.", "8월 8일", 12, 0xFF7C3AED),
    )

    val messages = listOf(
        ChatMessage("1", "김민지", "오늘 게시글 봤어!", "오후 6:28", false),
        ChatMessage("2", "관우", "어때? 여행 중에 찍은 사진이야.", "오후 6:30", true, edited = true),
        ChatMessage("3", "김민지", "사진 정말 잘 나왔다!", "오후 6:32", false),
        ChatMessage("4", "", "삭제된 메시지입니다", "오후 6:33", false, deleted = true),
    )

    val notifications = listOf(
        AppNotification(1, "새로운 좋아요", "민지님 외 3명이 회원님의 게시글을 좋아합니다.", "5분 전", false),
        AppNotification(2, "새 댓글", "서준님이 댓글을 남겼습니다: 멋진 사진이네요!", "1시간 전", false),
        AppNotification(3, "새 팔로워", "유진님이 회원님을 팔로우하기 시작했습니다.", "어제", true),
        AppNotification(4, "계좌 알림", "적금 자동이체가 정상 처리되었습니다.", "8월 5일", true),
    )

    val accounts = listOf(
        Account("Kwanwoo Site Checking Account", "입출금", "1020-24-829301", "2,580,000원", "자유로운 입출금과 송금"),
        Account("Kwanwoo Site Savings Account", "적금", "1020-24-550182", "1,200,000원", "연 5.0% · 매월 10일 납입"),
        Account("Kwanwoo Site Time Deposit", "예금", "1020-24-773041", "5,000,000원", "연 3.5% · 만기까지 8개월"),
    )
}
