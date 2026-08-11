package com.kwanwoo.app

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.kwanwoo.app.data.ApiException
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.RemoteAccount
import com.kwanwoo.app.data.RemoteBoard
import com.kwanwoo.app.data.RemoteMember
import com.kwanwoo.app.data.RemoteChatMessage
import com.kwanwoo.app.data.RemoteChatRoom
import com.kwanwoo.app.data.RemoteNotification
import com.kwanwoo.app.data.RemoteComment
import com.kwanwoo.app.data.RemoteReply
import com.kwanwoo.app.data.rememberTokenStore
import com.kwanwoo.app.data.oauthCallbacks
import com.kwanwoo.app.data.rememberExternalUrlOpener
import com.kwanwoo.app.ui.AccountScreen
import com.kwanwoo.app.ui.BottomNavigation
import com.kwanwoo.app.ui.ChatListScreen
import com.kwanwoo.app.ui.ChatRoomScreen
import com.kwanwoo.app.ui.FeedScreen
import com.kwanwoo.app.ui.KwanwooTheme
import com.kwanwoo.app.ui.LoginScreen
import com.kwanwoo.app.ui.MemberSearchScreen
import com.kwanwoo.app.ui.MemberDetailScreen
import com.kwanwoo.app.ui.NotificationScreen
import com.kwanwoo.app.ui.ProfileScreen
import com.kwanwoo.app.ui.SettingsDialog
import com.kwanwoo.app.ui.WriteScreen
import com.kwanwoo.app.ui.model.ChatMessage
import com.kwanwoo.app.ui.model.ChatRoom
import com.kwanwoo.app.ui.model.AppNotification
import com.kwanwoo.app.ui.model.Account
import com.kwanwoo.app.ui.model.AppImage
import com.kwanwoo.app.ui.model.Member
import com.kwanwoo.app.ui.model.Post
import com.kwanwoo.app.ui.model.PostComment
import com.kwanwoo.app.ui.model.PostReply
import com.kwanwoo.app.ui.model.Screen
import kotlinx.coroutines.launch
import io.ktor.http.Url

@Composable
fun App() {
    val systemDarkMode = isSystemInDarkTheme()
    val tokenStore = rememberTokenStore()
    val api = remember(tokenStore) { KwanwooApi(tokenStore) }
    val openExternalUrl = rememberExternalUrlOpener()
    val scope = rememberCoroutineScope()
    var loggedIn by remember { mutableStateOf(tokenStore.hasSession()) }
    var screen by remember { mutableStateOf(Screen.Feed) }
    var settingsOpen by remember { mutableStateOf(false) }
    var darkMode by remember { mutableStateOf(systemDarkMode) }
    val posts = remember { mutableStateListOf<Post>() }
    val pendingLikes = remember { mutableStateMapOf<Int, Boolean>() }
    val comments = remember { mutableStateListOf<PostComment>() }
    val favoriteMembers = remember { mutableStateListOf<Member>() }
    val memberDetailPosts = remember { mutableStateListOf<Post>() }
    val messages = remember { mutableStateListOf<ChatMessage>() }
    val accounts = remember { mutableStateListOf<Account>() }
    val chatRooms = remember { mutableStateListOf<ChatRoom>() }
    val notifications = remember { mutableStateListOf<AppNotification>() }
    var currentMember by remember { mutableStateOf<RemoteMember?>(null) }
    var memberDetail by remember { mutableStateOf<RemoteMember?>(null) }
    var memberDetailBackScreen by remember { mutableStateOf(Screen.Feed) }
    var memberDetailLoading by remember { mutableStateOf(false) }
    var memberDetailError by remember { mutableStateOf<String?>(null) }
    var currentRoom by remember { mutableStateOf<ChatRoom?>(null) }
    var loginLoading by remember { mutableStateOf(false) }
    var loginError by remember { mutableStateOf<String?>(null) }
    var feedLoading by remember { mutableStateOf(false) }
    var feedError by remember { mutableStateOf<String?>(null) }
    var commentsOpen by remember { mutableStateOf(false) }
    var commentsLoading by remember { mutableStateOf(false) }
    var commentsError by remember { mutableStateOf<String?>(null) }
    var selectedCommentPostId by remember { mutableStateOf<Int?>(null) }
    var favoritesOpen by remember { mutableStateOf(false) }
    var favoritesLoading by remember { mutableStateOf(false) }
    var favoritesError by remember { mutableStateOf<String?>(null) }
    var accountLoading by remember { mutableStateOf(false) }
    var accountError by remember { mutableStateOf<String?>(null) }
    var chatLoading by remember { mutableStateOf(false) }
    var chatError by remember { mutableStateOf<String?>(null) }
    var notificationLoading by remember { mutableStateOf(false) }
    var notificationError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(api) {
        oauthCallbacks.collect { callbackUrl ->
            val parameters = runCatching { Url(callbackUrl).parameters }.getOrNull()
            val code = parameters?.get("code")
            if (code.isNullOrBlank()) {
                loginError = "소셜 로그인을 완료하지 못했습니다. 다시 시도해주세요."
                loginLoading = false
                return@collect
            }

            loginLoading = true
            loginError = null
            try {
                currentMember = api.exchangeOAuthCode(code)
                screen = Screen.Feed
                loggedIn = true
            } catch (exception: Exception) {
                loginError = exception.message ?: "소셜 로그인에 실패했습니다"
            } finally {
                loginLoading = false
            }
        }
    }

    suspend fun loadFeed() {
        feedLoading = true
        feedError = null
        try {
            val response = api.loadPosts()
            posts.clear()
            posts.addAll(response.boards.map { it.toUiPost(response.like, response.like_count, response.comment_count) })
        } catch (exception: Exception) {
            feedError = exception.message ?: "게시글을 불러오지 못했습니다"
            if (exception is ApiException && exception.statusCode == 401) loggedIn = false
        } finally {
            feedLoading = false
        }
    }

    suspend fun openComments(postId: Int) {
        selectedCommentPostId = postId
        commentsOpen = true
        commentsLoading = true
        commentsError = null
        comments.clear()
        try {
            val response = api.loadComments(postId)
            comments.addAll(response.list.map(RemoteComment::toUiPostComment))
            updatePostCommentCount(postId, response.totalCount.toInt(), posts)
        } catch (exception: Exception) {
            commentsError = exception.message ?: "댓글을 불러오지 못했습니다"
            if (exception is ApiException && exception.statusCode == 401) loggedIn = false
        } finally {
            commentsLoading = false
        }
    }

    suspend fun addComment(text: String): Boolean {
        val postId = selectedCommentPostId ?: return false
        if (text.isBlank()) return false
        commentsError = null
        return try {
            api.addComment(postId, text)
            val response = api.loadComments(postId)
            comments.clear()
            comments.addAll(response.list.map(RemoteComment::toUiPostComment))
            updatePostCommentCount(postId, response.totalCount.toInt(), posts)
            true
        } catch (exception: Exception) {
            commentsError = exception.message ?: "댓글을 등록하지 못했습니다"
            if (exception is ApiException && exception.statusCode == 401) loggedIn = false
            false
        }
    }

    suspend fun loadReplies(commentId: Long) {
        val index = comments.indexOfFirst { it.id == commentId }
        if (index < 0) return
        val current = comments[index]
        if (current.repliesExpanded) {
            comments[index] = current.copy(repliesExpanded = false)
            return
        }
        if (current.replies.isNotEmpty()) {
            comments[index] = current.copy(repliesExpanded = true, repliesError = null)
            return
        }

        comments[index] = current.copy(repliesExpanded = true, repliesLoading = true, repliesError = null)
        try {
            val response = api.loadReplies(commentId)
            val refreshedIndex = comments.indexOfFirst { it.id == commentId }
            if (refreshedIndex >= 0) {
                comments[refreshedIndex] = comments[refreshedIndex].copy(
                    replies = response.list.map(RemoteReply::toUiPostReply),
                    replyCount = response.totalCount.toInt(),
                    repliesExpanded = true,
                    repliesLoading = false,
                )
            }
        } catch (exception: Exception) {
            val refreshedIndex = comments.indexOfFirst { it.id == commentId }
            if (refreshedIndex >= 0) {
                comments[refreshedIndex] = comments[refreshedIndex].copy(
                    repliesLoading = false,
                    repliesError = exception.message ?: "답글을 불러오지 못했습니다",
                )
            }
            if (exception is ApiException && exception.statusCode == 401) loggedIn = false
        }
    }

    suspend fun addReply(commentId: Long, text: String): Boolean {
        if (text.isBlank()) return false
        commentsError = null
        return try {
            api.addReply(commentId, text)
            val response = api.loadReplies(commentId)
            val index = comments.indexOfFirst { it.id == commentId }
            if (index >= 0) {
                comments[index] = comments[index].copy(
                    replies = response.list.map(RemoteReply::toUiPostReply),
                    replyCount = response.totalCount.toInt(),
                    repliesExpanded = true,
                    repliesLoading = false,
                    repliesError = null,
                )
            }
            true
        } catch (exception: Exception) {
            commentsError = exception.message ?: "답글을 등록하지 못했습니다"
            if (exception is ApiException && exception.statusCode == 401) loggedIn = false
            false
        }
    }

    suspend fun openFavorites(postId: Int) {
        favoritesOpen = true
        favoritesLoading = true
        favoritesError = null
        favoriteMembers.clear()
        try {
            favoriteMembers.addAll(api.loadFavorites(postId).list.map { it.member.toUiMember() })
        } catch (exception: Exception) {
            favoritesError = exception.message ?: "좋아요 목록을 불러오지 못했습니다"
            if (exception is ApiException && exception.statusCode == 401) loggedIn = false
        } finally {
            favoritesLoading = false
        }
    }

    suspend fun loadAccounts() {
        accountLoading = true
        accountError = null
        try {
            val response = api.loadAccounts()
            accounts.clear()
            accounts.addAll(response.list.map(RemoteAccount::toUiAccount))
        } catch (exception: Exception) {
            accountError = exception.message ?: "계좌를 불러오지 못했습니다"
            if (exception is ApiException && exception.statusCode == 401) loggedIn = false
        } finally {
            accountLoading = false
        }
    }

    suspend fun openMemberDetail(member: RemoteMember) {
        memberDetailBackScreen = if (screen == Screen.Search) Screen.Search else Screen.Feed
        memberDetail = member
        memberDetailPosts.clear()
        memberDetailLoading = true
        memberDetailError = null
        screen = Screen.MemberDetail
        try {
            val response = api.loadMemberPosts(member.email)
            memberDetailPosts.addAll(response.boards.map { it.toUiPost(emptyMap(), emptyMap(), emptyMap()) })
        } catch (exception: Exception) {
            memberDetailError = exception.message ?: "회원 정보를 불러오지 못했습니다"
            if (exception is ApiException && exception.statusCode == 401) loggedIn = false
        } finally {
            memberDetailLoading = false
        }
    }

    suspend fun loadChatRooms() {
        chatLoading = true
        chatError = null
        try {
            chatRooms.clear()
            chatRooms.addAll(api.loadChatRooms().map(RemoteChatRoom::toUiChatRoom))
        } catch (exception: Exception) {
            chatError = exception.message ?: "채팅 목록을 불러오지 못했습니다"
        } finally {
            chatLoading = false
        }
    }

    suspend fun loadMessages(room: ChatRoom) {
        chatLoading = true
        chatError = null
        try {
            messages.clear()
            messages.addAll(api.loadChatMessages(room.roomId).map { it.toUiChatMessage(currentMember?.email) })
        } catch (exception: Exception) {
            chatError = exception.message ?: "메시지를 불러오지 못했습니다"
        } finally {
            chatLoading = false
        }
    }

    suspend fun loadNotifications() {
        notificationLoading = true
        notificationError = null
        try {
            notifications.clear()
            notifications.addAll(api.loadNotifications().map(RemoteNotification::toUiNotification))
        } catch (exception: Exception) {
            notificationError = exception.message ?: "알림을 불러오지 못했습니다"
        } finally {
            notificationLoading = false
        }
    }

    LaunchedEffect(loggedIn) {
        if (loggedIn) {
            try {
                currentMember = api.me()
                loadFeed()
                loadChatRooms()
                loadNotifications()
            } catch (exception: Exception) {
                if (exception is ApiException && exception.statusCode == 401) loggedIn = false
                else feedError = exception.message ?: "서버에 연결하지 못했습니다"
            }
        }
        else {
            posts.clear()
            accounts.clear()
            chatRooms.clear()
            notifications.clear()
            messages.clear()
            comments.clear()
            memberDetailPosts.clear()
            favoriteMembers.clear()
            commentsOpen = false
            favoritesOpen = false
            selectedCommentPostId = null
            memberDetail = null
            currentMember = null
        }
    }

    LaunchedEffect(loggedIn, screen) {
        if (loggedIn && screen == Screen.Account && accounts.isEmpty()) loadAccounts()
    }

    KwanwooTheme(darkTheme = darkMode) {
        Box(modifier = Modifier.fillMaxSize()) {
            if (!loggedIn) {
                LoginScreen(
                    isLoading = loginLoading,
                    errorMessage = loginError,
                    onLogin = { email, password ->
                        scope.launch {
                            loginLoading = true
                            loginError = null
                            try {
                                api.login(email, password)
                                loggedIn = true
                                screen = Screen.Feed
                            } catch (exception: Exception) {
                                loginError = exception.message ?: "로그인에 실패했습니다"
                            } finally {
                                loginLoading = false
                            }
                        }
                    },
                    onOAuthLogin = { provider ->
                        loginError = null
                        openExternalUrl(api.oauthStartUrl(provider))
                    },
                )
            } else {
                Scaffold(
                    containerColor = MaterialTheme.colorScheme.background,
                    bottomBar = {
                        if (screen != Screen.ChatRoom && screen != Screen.MemberDetail) {
                            BottomNavigation(
                                current = screen,
                                unreadNotifications = notifications.count { !it.isRead },
                                onNavigate = { screen = it },
                                onSettings = { settingsOpen = true },
                            )
                        }
                    },
                ) { padding ->
                    when (screen) {
                        Screen.Feed -> FeedScreen(
                            contentPadding = padding,
                            posts = posts,
                            isLoading = feedLoading,
                            errorMessage = feedError,
                            onRetry = { scope.launch { loadFeed() } },
                            onLike = { id ->
                                val index = posts.indexOfFirst { it.id == id }
                                if (index >= 0 && pendingLikes[id] != true) {
                                    val post = posts[index]
                                    val shouldLike = !post.liked
                                    pendingLikes[id] = true
                                    posts[index] = post.copy(
                                        liked = shouldLike,
                                        likeCount = post.likeCount + if (post.liked) -1 else 1,
                                    )
                                    scope.launch {
                                        try {
                                            if (shouldLike) api.likePost(id) else api.unlikePost(id)
                                        } catch (exception: Exception) {
                                            val currentIndex = posts.indexOfFirst { it.id == id }
                                            if (currentIndex >= 0) posts[currentIndex] = post
                                            feedError = exception.message ?: "좋아요 처리에 실패했습니다"
                                            if (exception is ApiException && exception.statusCode == 401) {
                                                loggedIn = false
                                            }
                                        } finally {
                                            pendingLikes.remove(id)
                                        }
                                    }
                                }
                            },
                            comments = comments,
                            commentsOpen = commentsOpen,
                            commentsLoading = commentsLoading,
                            commentsError = commentsError,
                            favoriteMembers = favoriteMembers,
                            favoritesOpen = favoritesOpen,
                            favoritesLoading = favoritesLoading,
                            favoritesError = favoritesError,
                            onComments = { id -> scope.launch { openComments(id) } },
                            onDismissComments = {
                                commentsOpen = false
                                selectedCommentPostId = null
                            },
                            onAddComment = ::addComment,
                            onAddReply = ::addReply,
                            onToggleReplies = { commentId -> scope.launch { loadReplies(commentId) } },
                            onLikes = { postId -> scope.launch { openFavorites(postId) } },
                            onDismissFavorites = { favoritesOpen = false },
                            onFavoriteMemberClick = { member ->
                                favoritesOpen = false
                                scope.launch {
                                    openMemberDetail(
                                        RemoteMember(
                                            email = member.email,
                                            name = member.name,
                                            profile = member.profileUrl,
                                        )
                                    )
                                }
                            },
                            onAuthorClick = { post ->
                                scope.launch {
                                    openMemberDetail(
                                        RemoteMember(
                                            email = post.memberEmail,
                                            name = post.author,
                                            profile = post.profileUrl,
                                        )
                                    )
                                }
                            },
                        )
                        Screen.Search -> MemberSearchScreen(
                            contentPadding = padding,
                            onSearch = { query -> api.searchMembers(query).map(RemoteMember::toUiMember) },
                            onMemberClick = { member ->
                                scope.launch {
                                    openMemberDetail(
                                        RemoteMember(
                                            email = member.email,
                                            name = member.name,
                                            profile = member.profileUrl,
                                        )
                                    )
                                }
                            },
                        )
                        Screen.Write -> WriteScreen(
                            contentPadding = padding,
                            onPublish = { content ->
                                scope.launch {
                                    runCatching { api.writePost(content) }
                                        .onSuccess {
                                            screen = Screen.Feed
                                            loadFeed()
                                        }
                                        .onFailure { feedError = it.message ?: "게시글 작성에 실패했습니다" }
                                }
                            },
                        )
                        Screen.Chats -> ChatListScreen(
                            contentPadding = padding,
                            rooms = chatRooms,
                            isLoading = chatLoading,
                            errorMessage = chatError,
                            onRetry = { scope.launch { loadChatRooms() } },
                            onOpenRoom = { room ->
                                currentRoom = room
                                screen = Screen.ChatRoom
                                scope.launch { loadMessages(room) }
                            },
                        )
                        Screen.ChatRoom -> ChatRoomScreen(
                            roomName = currentRoom?.name ?: "채팅방",
                            messages = messages,
                            onBack = { screen = Screen.Chats },
                            onSend = { text ->
                                currentRoom?.let { room ->
                                    scope.launch {
                                        runCatching { api.sendChatMessage(room.roomId, text) }
                                            .onSuccess { loadMessages(room); loadChatRooms() }
                                            .onFailure { chatError = it.message ?: "메시지를 보내지 못했습니다" }
                                    }
                                }
                            },
                        )
                        Screen.Notifications -> NotificationScreen(
                            contentPadding = padding,
                            notifications = notifications,
                            isLoading = notificationLoading,
                            errorMessage = notificationError,
                            onRetry = { scope.launch { loadNotifications() } },
                            onMarkAsRead = { id ->
                                scope.launch {
                                    runCatching { api.markNotificationRead(id) }
                                    loadNotifications()
                                }
                            },
                            onMarkAllAsRead = {
                                scope.launch {
                                    runCatching { api.markAllNotificationsRead() }
                                    loadNotifications()
                                }
                            },
                        )
                        Screen.Profile -> ProfileScreen(
                            contentPadding = padding,
                            name = currentMember?.name ?: "회원",
                            profileUrl = currentMember?.profile?.absoluteServerUrl() ?: "",
                            onOpenAccount = { screen = Screen.Account },
                        )
                        Screen.MemberDetail -> MemberDetailScreen(
                            memberName = memberDetail?.name ?: "회원",
                            profileUrl = memberDetail?.profile?.absoluteServerUrl() ?: "",
                            posts = memberDetailPosts,
                            isLoading = memberDetailLoading,
                            errorMessage = memberDetailError,
                            onBack = { screen = memberDetailBackScreen },
                        )
                        Screen.Account -> AccountScreen(
                            contentPadding = padding,
                            accounts = accounts,
                            isLoading = accountLoading,
                            errorMessage = accountError,
                            onRetry = { scope.launch { loadAccounts() } },
                            onBack = { screen = Screen.Profile },
                        )
                    }
                }
            }

            if (settingsOpen) {
                SettingsDialog(
                    darkMode = darkMode,
                    onDarkModeChange = { darkMode = it },
                    onDismiss = { settingsOpen = false },
                    onLogout = {
                        settingsOpen = false
                        scope.launch {
                            runCatching { api.logout() }
                            loggedIn = false
                            screen = Screen.Feed
                        }
                    },
                )
            }
        }
    }
}

private fun RemoteBoard.toUiPost(
    likes: Map<String, Boolean>,
    likeCounts: Map<String, Long>,
    commentCounts: Map<String, Long>,
): Post {
    val key = id.toString()
    return Post(
        id = id.toInt(),
        author = member.name,
        handle = member.email.substringBefore('@'),
        content = content,
        images = img.map { AppImage(remoteUrl = it.imgSrc.absoluteServerUrl()) }
            .ifEmpty { listOf(AppImage(remoteUrl = "${KwanwooApi.BASE_URL}/img/IMG_0111.jpeg")) },
        likeCount = (likeCounts[key] ?: 0).toInt(),
        commentCount = (commentCounts[key] ?: 0).toInt(),
        date = registerTime.replace('T', ' ').take(16),
        liked = likes[key] == true,
        profileUrl = member.profile.absoluteServerUrl(),
        memberEmail = member.email,
    )
}

private fun RemoteMember.toUiMember(): Member = Member(
    name = name,
    handle = email.substringBefore('@'),
    color = 0xFF2563EB,
    description = email,
    profileUrl = profile.absoluteServerUrl(),
    email = email,
)

private fun RemoteComment.toUiPostComment(): PostComment = PostComment(
    id = id,
    author = member.name,
    handle = member.email.substringBefore('@'),
    body = comments,
    replyCount = replyCount,
    profileUrl = member.profile.absoluteServerUrl(),
)

private fun RemoteReply.toUiPostReply(): PostReply = PostReply(
    id = id,
    author = member.name,
    handle = member.email.substringBefore('@'),
    body = reply.removePrefix("@${commentMember.name} "),
    targetAuthor = commentMember.name,
    profileUrl = member.profile.absoluteServerUrl(),
)

private fun updatePostCommentCount(
    postId: Int,
    commentCount: Int,
    posts: MutableList<Post>,
) {
    val index = posts.indexOfFirst { it.id == postId }
    if (index >= 0) posts[index] = posts[index].copy(commentCount = commentCount)
}

private fun RemoteAccount.toUiAccount(): Account = Account(
    name = name,
    type = accountTypeName,
    number = account,
    amount = "${amount.withThousandsSeparator()}원",
    detail = when (accountType) {
        "INSTALLMENT_SAVINGS" -> "연 ${annualInterestRatePercent}% · 매월 ${monthlySavingsDay ?: 1}일 납입"
        "TIME_DEPOSIT" -> "연 ${annualInterestRatePercent}% · 만기 ${maturityAt?.take(10) ?: "-"}"
        else -> "자유로운 입출금과 송금"
    },
)

private fun RemoteChatRoom.toUiChatRoom(): ChatRoom = ChatRoom(
    roomId = roomId,
    name = name,
    message = lastMessage ?: "아직 메시지가 없습니다",
    time = lastChatTime?.replace('T', ' ')?.take(16) ?: "",
    unread = unreadCount.toInt(),
    color = 0xFF2563EB,
    profileUrl = participants.firstOrNull()?.profile?.absoluteServerUrl() ?: "",
)

private fun RemoteChatMessage.toUiChatMessage(currentEmail: String?): ChatMessage = ChatMessage(
    id = id,
    sender = member?.name ?: "",
    body = message,
    time = registerTime.replace('T', ' ').takeLast(5),
    mine = member?.email == currentEmail,
    edited = edited,
    deleted = status == "DELETED_FOR_ALL",
)

private fun RemoteNotification.toUiNotification(): AppNotification = AppNotification(
    id = id,
    title = when (notiGroup) {
        "FAVORITE" -> "새로운 좋아요"
        "COMMENT", "REPLY" -> "새 댓글"
        "FOLLOW" -> "새 팔로워"
        "CHAT" -> "새 메시지"
        "TRAN" -> "계좌 알림"
        "ADMIN" -> "관리자 알림"
        else -> "알림"
    },
    body = message,
    time = (updateTime ?: registerTime).replace('T', ' ').take(16),
    isRead = readStatus == "READ",
)

private fun String.absoluteServerUrl(): String = when {
    isBlank() -> ""
    startsWith("http://") || startsWith("https://") -> this
    startsWith('/') -> KwanwooApi.BASE_URL + this
    else -> "${KwanwooApi.BASE_URL}/$this"
}

private fun Long.withThousandsSeparator(): String {
    val digits = toString()
    return digits.reversed().chunked(3).joinToString(",").reversed()
}
