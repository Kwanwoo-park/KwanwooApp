package com.kwanwoo.app

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.kwanwoo.app.data.ApiException
import com.kwanwoo.app.data.BoardDetailResponse
import com.kwanwoo.app.data.BoardLoadResponse
import com.kwanwoo.app.data.FollowListType
import com.kwanwoo.app.data.IncomingCall
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.RemoteAccount
import com.kwanwoo.app.data.RemoteBoard
import com.kwanwoo.app.data.RemoteMember
import com.kwanwoo.app.data.RemoteChatRoom
import com.kwanwoo.app.data.RemoteNotification
import com.kwanwoo.app.data.RemoteComment
import com.kwanwoo.app.data.RemoteReply
import com.kwanwoo.app.data.ReportTarget
import com.kwanwoo.app.data.ReportTargetType
import com.kwanwoo.app.data.absoluteServerUrl
import com.kwanwoo.app.data.countUnreadNotifications
import com.kwanwoo.app.data.createDirectChat
import com.kwanwoo.app.data.groupedDigits
import com.kwanwoo.app.data.loadIncomingCall
import com.kwanwoo.app.data.rememberTokenStore
import com.kwanwoo.app.data.oauthCallbacks
import com.kwanwoo.app.data.rememberExternalUrlOpener
import com.kwanwoo.app.data.rememberThemePreference
import com.kwanwoo.app.ui.AccountScreen
import com.kwanwoo.app.ui.AccountManagementScreen
import com.kwanwoo.app.ui.AppealScreen
import com.kwanwoo.app.ui.BookReviewsScreen
import com.kwanwoo.app.ui.BottomNavigation
import com.kwanwoo.app.ui.ChatListScreen
import com.kwanwoo.app.ui.ChatRoomScreen
import com.kwanwoo.app.ui.CommentBottomSheet
import com.kwanwoo.app.ui.CollectionScreen
import com.kwanwoo.app.ui.DiaryScreen
import com.kwanwoo.app.ui.FavoriteBottomSheet
import com.kwanwoo.app.ui.FeedScreen
import com.kwanwoo.app.ui.FollowProfileActions
import com.kwanwoo.app.ui.FollowScreen
import com.kwanwoo.app.ui.IncomingCallDialog
import com.kwanwoo.app.ui.KwanwooTheme
import com.kwanwoo.app.ui.LoginScreen
import com.kwanwoo.app.ui.MemberSearchScreen
import com.kwanwoo.app.ui.MemberDetailScreen
import com.kwanwoo.app.ui.MemoScreen
import com.kwanwoo.app.ui.NotificationScreen
import com.kwanwoo.app.ui.PostDetailScreen
import com.kwanwoo.app.ui.ProfileScreen
import com.kwanwoo.app.ui.ReportDialog
import com.kwanwoo.app.ui.ReportsScreen
import com.kwanwoo.app.ui.RoomMembershipDialog
import com.kwanwoo.app.ui.SavedBoardsScreen
import com.kwanwoo.app.ui.SettingsDialog
import com.kwanwoo.app.ui.SystemBackHandler
import com.kwanwoo.app.ui.TodoScreen
import com.kwanwoo.app.ui.TransactionScreen
import com.kwanwoo.app.ui.VoiceCall
import com.kwanwoo.app.ui.VoiceCallWindow
import com.kwanwoo.app.ui.WeekReviewScreen
import com.kwanwoo.app.ui.WriteScreen
import com.kwanwoo.app.ui.requestError
import com.kwanwoo.app.ui.rememberShareLink
import com.kwanwoo.app.ui.model.ChatRoom
import com.kwanwoo.app.ui.model.Account
import com.kwanwoo.app.ui.model.AppImage
import com.kwanwoo.app.ui.model.Member
import com.kwanwoo.app.ui.model.Post
import com.kwanwoo.app.ui.model.PostComment
import com.kwanwoo.app.ui.model.PostReply
import com.kwanwoo.app.ui.model.Screen
import kotlinx.coroutines.launch
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import io.ktor.http.URLProtocol
import io.ktor.http.Url

@Composable
fun App() {
    val systemDarkMode = isSystemInDarkTheme()
    val tokenStore = rememberTokenStore()
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    val appInForeground = lifecycle.isAtLeast(Lifecycle.State.STARTED)
    val themePreference = rememberThemePreference()
    var themeMode by remember(themePreference) { mutableStateOf(themePreference.load()) }
    val api = remember(tokenStore) { KwanwooApi(tokenStore) }
    val openExternalUrl = rememberExternalUrlOpener()
    val shareLink = rememberShareLink()
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var loggedIn by remember { mutableStateOf(tokenStore.hasSession()) }
    var screen by remember { mutableStateOf(Screen.Feed) }
    val features = remember { mutableStateListOf<FeatureRoute>() }
    var weekOffset by remember { mutableIntStateOf(0) }
    var postReturn by remember { mutableStateOf(emptyList<FeatureRoute>()) }
    var memberReturn by remember { mutableStateOf(emptyList<FeatureRoute>()) }
    var chatMembershipJoin by remember { mutableStateOf<Boolean?>(null) }
    var reportTarget by remember { mutableStateOf<ReportTarget?>(null) }
    var voiceCall by remember { mutableStateOf<VoiceCall?>(null) }
    var incomingCall by remember { mutableStateOf<IncomingCall?>(null) }
    var dismissedCallId by remember { mutableStateOf<String?>(null) }
    var settingsOpen by remember { mutableStateOf(false) }
    var savingVisibility by remember { mutableStateOf(false) }
    var visibilityError by remember { mutableStateOf<String?>(null) }
    val posts = remember { mutableStateListOf<Post>() }
    val pendingLikes = remember { mutableStateMapOf<Long, Boolean>() }
    val pendingBookmarks = remember { mutableStateMapOf<Long, Boolean>() }
    val comments = remember { mutableStateListOf<PostComment>() }
    val favoriteMembers = remember { mutableStateListOf<Member>() }
    val memberDetailPosts = remember { mutableStateListOf<Post>() }
    val accounts = remember { mutableStateListOf<Account>() }
    val chatRooms = remember { mutableStateListOf<ChatRoom>() }
    var unreadNotifications by remember { mutableIntStateOf(0) }
    var notificationRevision by remember { mutableIntStateOf(0) }
    var currentMember by remember { mutableStateOf<RemoteMember?>(null) }
    var memberDetail by remember { mutableStateOf<RemoteMember?>(null) }
    var memberDetailBackScreen by remember { mutableStateOf(Screen.Feed) }
    var memberDetailLoading by remember { mutableStateOf(false) }
    var memberDetailError by remember { mutableStateOf<String?>(null) }
    var memberPostCount by remember { mutableStateOf<Long?>(null) }
    var openingDirectChat by remember { mutableStateOf(false) }
    var postDetailBackScreen by remember { mutableStateOf(Screen.Feed) }
    var selectedPostId by remember { mutableStateOf<Long?>(null) }
    var postDetail by remember { mutableStateOf<PostDetail?>(null) }
    var postDetailLoading by remember { mutableStateOf(false) }
    var postDetailError by remember { mutableStateOf<String?>(null) }
    var postDetailReload by remember { mutableIntStateOf(0) }
    var currentRoom by remember { mutableStateOf<ChatRoom?>(null) }
    var chatBackScreen by remember { mutableStateOf(Screen.Chats) }
    var loginLoading by remember { mutableStateOf(false) }
    var loginError by remember { mutableStateOf<String?>(null) }
    var feedLoading by remember { mutableStateOf(false) }
    var feedError by remember { mutableStateOf<String?>(null) }
    var nextFeedPage by remember { mutableStateOf<Int?>(null) }
    var commentsOpen by remember { mutableStateOf(false) }
    var commentsLoading by remember { mutableStateOf(false) }
    var commentsError by remember { mutableStateOf<String?>(null) }
    var selectedCommentPostId by remember { mutableStateOf<Long?>(null) }
    var favoritesOpen by remember { mutableStateOf(false) }
    var favoritesLoading by remember { mutableStateOf(false) }
    var favoritesError by remember { mutableStateOf<String?>(null) }
    var accountLoading by remember { mutableStateOf(false) }
    var accountError by remember { mutableStateOf<String?>(null) }
    var accountBackScreen by remember { mutableStateOf(Screen.Profile) }
    var accountHistory by remember { mutableStateOf<AccountHistory?>(null) }
    var chatLoading by remember { mutableStateOf(false) }
    var chatError by remember { mutableStateOf<String?>(null) }

    fun sessionExpired() { loggedIn = false }

    fun closeFeature() { features.removeLastOrNull() }

    fun openWeekReview() {
        weekOffset = 0
        features.add(FeatureRoute.Week)
    }

    fun backFromPost() {
        screen = postDetailBackScreen
        features.addAll(postReturn)
        postReturn = emptyList()
    }

    fun backFromMember() {
        screen = memberDetailBackScreen
        features.addAll(memberReturn)
        memberReturn = emptyList()
    }

    fun showError(exception: Exception, fallback: String) {
        val message = exception.requestError(fallback, ::sessionExpired)
        scope.launch { snackbar.showSnackbar(message) }
    }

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

    suspend fun loadFeed(append: Boolean = false) {
        if (feedLoading) return
        val page = if (append) nextFeedPage ?: return else 0
        feedLoading = true
        feedError = null
        try {
            val response = api.loadPosts(cursor = page)
            if (!append) posts.clear()
            val existing = posts.mapTo(mutableSetOf()) { it.id }
            posts.addAll(response.toUiPosts().filter { existing.add(it.id) })
            nextFeedPage = response.nextCursor?.takeIf { it > 0 }?.minus(1)
        } catch (exception: Exception) {
            feedError = exception.requestError("게시글을 불러오지 못했습니다", ::sessionExpired)
        } finally {
            feedLoading = false
        }
    }

    fun updatePost(id: Long, change: (Post) -> Post) {
        for (items in listOf(posts, memberDetailPosts)) {
            val index = items.indexOfFirst { it.id == id }
            if (index >= 0) items[index] = change(items[index])
        }
        postDetail?.takeIf { it.post.id == id }?.let { postDetail = it.copy(post = change(it.post)) }
    }

    fun findPost(id: Long): Post? = postDetail?.post?.takeIf { it.id == id } ?: posts.firstOrNull { it.id == id }

    fun toggleLike(id: Long) {
        val post = findPost(id) ?: return
        if (pendingLikes[id] == true) return
        pendingLikes[id] = true
        val liked = !post.liked
        updatePost(id) { it.copy(liked = liked, likeCount = (it.likeCount + if (liked) 1 else -1).coerceAtLeast(0)) }
        scope.launch {
            try {
                if (liked) api.likePost(id) else api.unlikePost(id)
            } catch (exception: Exception) {
                updatePost(id) { it.copy(liked = post.liked, likeCount = post.likeCount) }
                showError(exception, "좋아요를 변경하지 못했습니다")
            } finally {
                pendingLikes.remove(id)
            }
        }
    }

    fun toggleBookmark(id: Long) {
        val post = findPost(id) ?: return
        if (pendingBookmarks[id] == true) return
        pendingBookmarks[id] = true
        scope.launch {
            try {
                val bookmarked = api.setBookmark(id, !post.bookmarked)
                updatePost(id) { it.copy(bookmarked = bookmarked) }
            } catch (exception: Exception) {
                showError(exception, "북마크를 변경하지 못했습니다")
            } finally {
                pendingBookmarks.remove(id)
            }
        }
    }

    fun openPost(postId: Long) {
        if (screen != Screen.PostDetail) {
            postDetailBackScreen = screen
            postReturn = features.toList()
            features.clear()
        }
        selectedPostId = postId
        postDetail = null
        postDetailReload++
        screen = Screen.PostDetail
    }

    suspend fun refreshComments(postId: Long) {
        val response = api.loadComments(postId)
        if (selectedCommentPostId == postId) {
            val previous = comments.associateBy { it.id }
            val refreshed = response.list.map { item ->
                val comment = item.toUiPostComment()
                val loaded = previous[item.id]
                if (loaded != null && loaded.replyCount == comment.replyCount) {
                    comment.copy(replies = loaded.replies, repliesExpanded = loaded.repliesExpanded, repliesLoading = loaded.repliesLoading, repliesError = loaded.repliesError)
                } else comment
            }
            comments.clear()
            comments.addAll(refreshed)
        }
        updatePost(postId) { it.copy(commentCount = response.totalCount.toInt()) }
    }

    suspend fun openComments(postId: Long) {
        if (selectedCommentPostId != postId) comments.clear()
        selectedCommentPostId = postId
        commentsOpen = true
        commentsLoading = true
        commentsError = null
        try {
            refreshComments(postId)
        } catch (exception: Exception) {
            val message = exception.requestError("댓글을 불러오지 못했습니다", ::sessionExpired)
            if (selectedCommentPostId == postId) commentsError = message
        } finally {
            if (selectedCommentPostId == postId) commentsLoading = false
        }
    }

    suspend fun addComment(text: String): Boolean {
        val postId = selectedCommentPostId ?: return false
        if (text.isBlank()) return false
        commentsError = null
        try {
            api.addComment(postId, text)
        } catch (exception: Exception) {
            commentsError = exception.requestError("댓글을 등록하지 못했습니다", ::sessionExpired)
            return false
        }
        try {
            refreshComments(postId)
        } catch (exception: Exception) {
            exception.requestError("댓글을 불러오지 못했습니다", ::sessionExpired)
            if (selectedCommentPostId == postId) commentsError = "댓글을 등록했습니다. 새로고침 후 목록에서 확인해 주세요."
        }
        return true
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
                    repliesLoading = false,
                    repliesError = null,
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
        try {
            api.addReply(commentId, text)
        } catch (exception: Exception) {
            commentsError = exception.requestError("답글을 등록하지 못했습니다", ::sessionExpired)
            return false
        }
        try {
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
        } catch (exception: Exception) {
            exception.requestError("답글을 불러오지 못했습니다", ::sessionExpired)
            val index = comments.indexOfFirst { it.id == commentId }
            if (index >= 0) {
                val comment = comments[index]
                comments[index] = comment.copy(replyCount = comment.replyCount + 1, replies = emptyList(), repliesExpanded = false)
                commentsError = "답글을 등록했습니다. 답글 목록을 다시 열어 주세요."
            }
        }
        return true
    }

    suspend fun changeDiscussionItem(commentId: Long, replyId: Long?, newContent: String?): String? {
        val postId = selectedCommentPostId ?: return "댓글 목록을 다시 열어 주세요"
        val content = newContent?.trim()
        return try {
            when {
                replyId == null && content == null -> {
                    api.deleteComment(postId, commentId)
                    updatePost(postId) { it.copy(commentCount = (it.commentCount - 1).coerceAtLeast(0)) }
                }
                replyId == null -> api.updateComment(commentId, requireNotNull(content))
                content == null -> api.deleteReply(replyId)
                else -> api.updateReply(replyId, content)
            }
            if (selectedCommentPostId == postId) {
                val index = comments.indexOfFirst { it.id == commentId }
                if (index >= 0) {
                    val comment = comments[index]
                    when {
                        replyId == null && content == null -> comments.removeAt(index)
                        replyId == null -> comments[index] = comment.copy(body = requireNotNull(content))
                        content == null -> comments[index] = comment.copy(
                            replies = comment.replies.filterNot { it.id == replyId },
                            replyCount = (comment.replyCount - 1).coerceAtLeast(0),
                        )
                        else -> comments[index] = comment.copy(replies = comment.replies.map { reply ->
                            if (reply.id == replyId) reply.copy(body = content) else reply
                        })
                    }
                }
            }
            null
        } catch (exception: Exception) {
            exception.requestError("댓글을 변경하지 못했습니다", ::sessionExpired)
        }
    }

    suspend fun openFavorites(postId: Long) {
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
        memberDetailBackScreen = when (screen) {
            Screen.PostDetail -> postDetailBackScreen
            Screen.MemberDetail -> memberDetailBackScreen
            else -> screen
        }
        memberReturn = features.toList()
        features.clear()
        memberDetail = member
        memberDetailPosts.clear()
        memberPostCount = null
        memberDetailLoading = true
        memberDetailError = null
        screen = Screen.MemberDetail
        try {
            val response = api.loadMemberPosts(member.email)
            if (memberDetail?.email == member.email) {
                memberDetailPosts.addAll(response.toUiPosts())
                memberPostCount = response.totalCount
            }
        } catch (exception: Exception) {
            memberDetailError = exception.message ?: "회원 정보를 불러오지 못했습니다"
            if (exception is ApiException && exception.statusCode == 401) loggedIn = false
        } finally {
            memberDetailLoading = false
        }
    }

    suspend fun loadChatRooms() {
        if (chatLoading) return
        chatLoading = true
        chatError = null
        try {
            val rooms = api.loadChatRooms().map(RemoteChatRoom::toUiChatRoom)
            chatRooms.clear()
            chatRooms.addAll(rooms)
        } catch (exception: Exception) {
            chatError = exception.requestError("채팅 목록을 불러오지 못했습니다", ::sessionExpired)
        } finally {
            chatLoading = false
        }
    }

    fun openChatRoom(room: ChatRoom) {
        chatBackScreen = screen
        currentRoom = room
        screen = Screen.ChatRoom
    }

    suspend fun updateUnreadNotifications() {
        try {
            unreadNotifications = api.countUnreadNotifications().coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
        } catch (exception: Exception) {
            exception.requestError("읽지 않은 알림을 확인하지 못했습니다", ::sessionExpired)
        }
    }

    fun openAccountHistory(number: String, name: String? = null) {
        accountHistory = AccountHistory(number, name, screen)
        screen = Screen.AccountTransactions
    }

    fun openNotification(notification: RemoteNotification) {
        if (notification.notiGroup == "FOLLOW") {
            currentMember?.let { features.add(FeatureRoute.Follow(it, FollowListType.FOLLOWERS)) }
            return
        }
        val target = notification.url ?: return
        when (notification.notiGroup) {
            "FAVORITE", "COMMENT", "REPLY" -> {
                val id = target.toLongOrNull()
                    ?: notificationUrl(target)?.takeIf { it.encodedPath in setOf("/board/view", "/comment") }
                        ?.parameters?.get("id")?.toLongOrNull()
                    ?: return
                if (id <= 0) return
                openPost(id)
                if (notification.notiGroup != "FAVORITE") scope.launch { openComments(id) }
            }
            "CHAT", "CALL" -> {
                val roomId = target.takeIf { it.matches(Regex("[a-zA-Z0-9_-]{1,128}")) }
                    ?: notificationUrl(target)?.takeIf { it.encodedPath == "/chat/chatRoom" }?.parameters?.get("roomId")
                    ?: return
                scope.launch {
                    try {
                        val room = chatRooms.firstOrNull { it.roomId == roomId }
                            ?: api.loadChatRooms().firstOrNull { it.roomId == roomId }?.toUiChatRoom()
                        if (screen == Screen.Notifications) {
                            if (room != null) openChatRoom(room) else snackbar.showSnackbar("참여 중인 채팅방을 찾을 수 없습니다")
                        }
                    } catch (exception: Exception) {
                        showError(exception, "알림의 채팅방을 열지 못했습니다")
                    }
                }
            }
            "TRAN" -> {
                if (target.isNotBlank()) openAccountHistory(target, accounts.firstOrNull { it.number == target }?.name)
            }
        }
    }

    LaunchedEffect(loggedIn) {
        if (loggedIn) {
            try {
                currentMember = api.me()
                loadFeed()
            } catch (exception: Exception) {
                if (exception is ApiException && exception.statusCode == 401) loggedIn = false
                else feedError = exception.message ?: "서버에 연결하지 못했습니다"
            }
        }
        else {
            features.removeAll { it != FeatureRoute.Appeal }
            postReturn = emptyList()
            memberReturn = emptyList()
            chatMembershipJoin = null
            reportTarget = null
            voiceCall = null
            incomingCall = null
            dismissedCallId = null
            posts.clear()
            accounts.clear()
            chatRooms.clear()
            unreadNotifications = 0
            comments.clear()
            memberDetailPosts.clear()
            favoriteMembers.clear()
            commentsOpen = false
            favoritesOpen = false
            selectedCommentPostId = null
            selectedPostId = null
            postDetail = null
            nextFeedPage = null
            pendingLikes.clear()
            pendingBookmarks.clear()
            currentRoom = null
            accountHistory = null
            memberDetail = null
            currentMember = null
            settingsOpen = false
        }
    }

    LaunchedEffect(loggedIn, screen) {
        if (loggedIn && screen == Screen.Account && accounts.isEmpty()) loadAccounts()
        if (loggedIn && screen == Screen.Chats) loadChatRooms()
    }

    LaunchedEffect(loggedIn, screen) {
        if (loggedIn) updateUnreadNotifications()
    }

    LaunchedEffect(loggedIn, appInForeground, voiceCall, notificationRevision) {
        if (!loggedIn || !appInForeground || voiceCall != null) return@LaunchedEffect
        while (loggedIn) {
            try {
                incomingCall = api.loadIncomingCall()?.takeUnless { it.callId == dismissedCallId }
            } catch (exception: Exception) {
                exception.requestError("수신 통화를 확인하지 못했습니다", ::sessionExpired)
                if (exception is ApiException && exception.statusCode in setOf(401, 403, 404)) break
            }
            delay(8_000)
        }
    }

    LaunchedEffect(loggedIn, appInForeground) {
        if (!loggedIn || !appInForeground) return@LaunchedEffect
        coroutineScope {
            val changes = Channel<Unit>(Channel.CONFLATED)
            launch {
                for (change in changes) {
                    delay(300)
                    updateUnreadNotifications()
                    notificationRevision++
                }
            }
            var backoff = 1_000L
            try {
                while (loggedIn) {
                    try {
                        unreadNotifications = api.countUnreadNotifications().coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
                        api.watchNotificationChanges {
                            backoff = 1_000L
                            changes.trySend(Unit)
                        }
                    } catch (exception: Exception) {
                        exception.requestError("실시간 알림에 연결하지 못했습니다", ::sessionExpired)
                        if (exception is ApiException && exception.statusCode in setOf(401, 403)) break
                    }
                    delay(backoff)
                    backoff = (backoff * 2).coerceAtMost(30_000)
                }
            } finally {
                changes.close()
            }
        }
    }

    LaunchedEffect(loggedIn, screen, selectedPostId, postDetailReload) {
        val id = selectedPostId
        if (!loggedIn || screen != Screen.PostDetail || id == null) return@LaunchedEffect
        postDetailLoading = true
        postDetailError = null
        try {
            val detail = api.loadPost(id).toUiDetail()
            updatePost(id) { detail.post }
            postDetail = detail
        } catch (exception: Exception) {
            postDetailError = exception.requestError("게시글을 불러오지 못했습니다", ::sessionExpired)
        } finally {
            postDetailLoading = false
        }
    }

    KwanwooTheme(darkTheme = themeMode.isDark(systemDarkMode)) {
        val feature = features.lastOrNull()
        val previousScreen = when (screen) {
            Screen.PostDetail -> postDetailBackScreen
            Screen.ChatRoom -> chatBackScreen
            Screen.MemberDetail -> memberDetailBackScreen
            Screen.Account -> accountBackScreen
            Screen.AccountTransactions -> accountHistory?.backScreen
            Screen.Todos -> Screen.Profile
            else -> null
        }
        if (loggedIn && feature == null && previousScreen != null && !settingsOpen && !commentsOpen && !favoritesOpen) {
            SystemBackHandler {
                when (screen) {
                    Screen.PostDetail -> backFromPost()
                    Screen.MemberDetail -> backFromMember()
                    else -> screen = previousScreen
                }
            }
        }
        Box(modifier = Modifier.fillMaxSize()) {
            if (feature != null && (loggedIn || feature == FeatureRoute.Appeal)) key(feature) {
                when (feature) {
                    is FeatureRoute.Diary -> DiaryScreen(api, feature.id, ::closeFeature, ::sessionExpired)
                    FeatureRoute.Collection -> CollectionScreen(api, openExternalUrl, ::closeFeature, ::sessionExpired)
                    FeatureRoute.BookReviews -> BookReviewsScreen(api, currentMember?.role == "ADMIN", ::closeFeature, ::sessionExpired)
                    FeatureRoute.Week -> WeekReviewScreen(api, weekOffset, { weekOffset = it }, ::closeFeature, { features.add(FeatureRoute.Diary(it)) }, ::sessionExpired)
                    FeatureRoute.SavedBoards -> SavedBoardsScreen(
                        api, ::closeFeature, ::openPost, { id -> updatePost(id) { it.copy(bookmarked = false) } }, ::sessionExpired,
                    )
                    is FeatureRoute.Follow -> FollowScreen(
                        api, feature.member, currentMember?.email.orEmpty(), feature.type, ::closeFeature,
                        onMember = { member -> scope.launch { openMemberDetail(member) } },
                        onUnauthorized = ::sessionExpired,
                    )
                    FeatureRoute.Reports -> ReportsScreen(api, ::closeFeature, { features.add(FeatureRoute.Appeal) }, ::sessionExpired)
                    FeatureRoute.Appeal -> AppealScreen(api, loggedIn, ::closeFeature, ::sessionExpired)
                    FeatureRoute.AccountManagement -> AccountManagementScreen(
                        api, ::closeFeature,
                        onHistory = { account -> features.add(FeatureRoute.Transaction(account.account, account.name)) },
                        onChanged = { scope.launch { loadAccounts() } }, onUnauthorized = ::sessionExpired,
                    )
                    is FeatureRoute.Transaction -> TransactionScreen(feature.account, feature.name, api, {
                        closeFeature()
                        scope.launch { loadAccounts() }
                    }, ::sessionExpired)
                }
            } else if (!loggedIn) {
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
                    onRegister = { openExternalUrl("${KwanwooApi.BASE_URL}/member/register") },
                    onRecoverAccount = { openExternalUrl("${KwanwooApi.BASE_URL}/member/find") },
                    onAppeal = { features.add(FeatureRoute.Appeal) },
                )
            } else {
                Scaffold(
                    containerColor = MaterialTheme.colorScheme.background,
                    snackbarHost = { SnackbarHost(snackbar) },
                    bottomBar = {
                        if (screen !in setOf(Screen.ChatRoom, Screen.MemberDetail, Screen.PostDetail, Screen.Todos, Screen.Memos, Screen.AccountTransactions)) {
                            BottomNavigation(
                                current = screen,
                                unreadNotifications = unreadNotifications,
                                onNavigate = { screen = it },
                                onSettings = { visibilityError = null; settingsOpen = true },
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
                            hasMore = nextFeedPage != null,
                            onRefresh = { scope.launch { loadFeed() } },
                            onLoadMore = { scope.launch { loadFeed(append = true) } },
                            onLike = ::toggleLike,
                            onBookmark = ::toggleBookmark,
                            onComments = { id -> scope.launch { openComments(id) } },
                            onLikes = { id -> scope.launch { openFavorites(id) } },
                            onOpen = ::openPost,
                            onAuthorClick = { post ->
                                scope.launch {
                                    openMemberDetail(post.toAuthor())
                                }
                            },
                        )
                        Screen.PostDetail -> {
                            val detail = postDetail
                            val post = detail?.post
                            PostDetailScreen(
                                post = post,
                                isLoading = postDetailLoading,
                                errorMessage = postDetailError,
                                canManage = post != null && post.memberEmail == currentMember?.email,
                                onBack = ::backFromPost,
                                onRetry = { postDetailReload++ },
                                onLike = { post?.let { toggleLike(it.id) } },
                                onBookmark = { post?.let { toggleBookmark(it.id) } },
                                onComments = { post?.let { scope.launch { openComments(it.id) } } },
                                onLikes = { post?.let { scope.launch { openFavorites(it.id) } } },
                                onAuthorClick = {
                                    if (postDetailBackScreen == Screen.MemberDetail && post?.memberEmail == memberDetail?.email) {
                                        screen = Screen.MemberDetail
                                    } else if (post != null) {
                                        scope.launch { openMemberDetail(post.toAuthor()) }
                                    }
                                },
                                onPrevious = detail?.previous?.takeIf { it > 0 }?.let { id -> { openPost(id) } },
                                onNext = detail?.next?.takeIf { it > 0 }?.let { id -> { openPost(id) } },
                                onEdit = { content, visibility ->
                                    if (post == null) "게시글을 다시 열어 주세요" else try {
                                        api.updatePost(post.id, content, visibility)
                                        updatePost(post.id) { it.copy(content = content.trim(), visibility = visibility) }
                                        null
                                    } catch (exception: Exception) {
                                        exception.requestError("게시글을 수정하지 못했습니다", ::sessionExpired)
                                    }
                                },
                                onDelete = {
                                    if (post == null) "게시글을 다시 열어 주세요" else try {
                                        api.deletePost(post.id)
                                        posts.removeAll { it.id == post.id }
                                        memberDetailPosts.removeAll { it.id == post.id }
                                        if (memberDetail?.email == post.memberEmail) memberPostCount = memberPostCount?.minus(1)?.coerceAtLeast(0)
                                        backFromPost()
                                        null
                                    } catch (exception: Exception) {
                                        exception.requestError("게시글을 삭제하지 못했습니다", ::sessionExpired)
                                    }
                                },
                                onReport = post?.takeIf { it.memberEmail != currentMember?.email }?.let { item ->
                                    { reportTarget = ReportTarget(ReportTargetType.BOARD, item.id.toString(), item.content) }
                                },
                            )
                        }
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
                            name = currentMember?.name.orEmpty(),
                            profileUrl = currentMember?.profile?.absoluteServerUrl().orEmpty(),
                            api = api,
                            onPublished = { id ->
                                screen = Screen.Feed
                                openPost(id)
                                scope.launch { loadFeed() }
                            },
                            onUnauthorized = ::sessionExpired,
                        )
                        Screen.Chats -> ChatListScreen(
                            contentPadding = padding,
                            rooms = chatRooms,
                            isLoading = chatLoading,
                            errorMessage = chatError,
                            onRetry = { scope.launch { loadChatRooms() } },
                            onOpenRoom = ::openChatRoom,
                            onCreateRoom = { chatMembershipJoin = false },
                            onJoinRoom = { chatMembershipJoin = true },
                        )
                        Screen.ChatRoom -> currentRoom?.let { room ->
                            ChatRoomScreen(
                                room = room,
                                api = api,
                                email = currentMember?.email,
                                isAdmin = currentMember?.role == "ADMIN",
                                appInForeground = appInForeground && voiceCall == null,
                                onBack = { screen = chatBackScreen },
                                onLeave = {
                                    chatRooms.removeAll { it.roomId == room.roomId }
                                    currentRoom = null
                                    screen = Screen.Chats
                                },
                                onShare = shareLink,
                                onVoiceCall = { voiceCall = VoiceCall(room.roomId) },
                                onReport = { reportTarget = it },
                                onUnauthorized = ::sessionExpired,
                            )
                        }
                        Screen.Notifications -> NotificationScreen(
                            contentPadding = padding,
                            api = api,
                            liveRevision = notificationRevision,
                            onUnreadChanged = { scope.launch { updateUnreadNotifications() } },
                            onOpen = ::openNotification,
                            onUnauthorized = ::sessionExpired,
                        )
                        Screen.Profile -> ProfileScreen(
                            contentPadding = padding,
                            name = currentMember?.name ?: "회원",
                            email = currentMember?.email.orEmpty(),
                            profileUrl = currentMember?.profile?.absoluteServerUrl() ?: "",
                            onOpenPosts = { currentMember?.let { member -> scope.launch { openMemberDetail(member) } } },
                            onOpenTodos = { screen = Screen.Todos },
                            onOpenMemos = { screen = Screen.Memos },
                            onOpenBookmarks = { features.add(FeatureRoute.SavedBoards) },
                            onOpenAccount = { accountBackScreen = Screen.Profile; screen = Screen.Account },
                            additionalActions = {
                                val pages = listOf(
                                    "일기" to FeatureRoute.Diary(), "컬렉션" to FeatureRoute.Collection,
                                    "독후감" to FeatureRoute.BookReviews, "내 신고·이의제기" to FeatureRoute.Reports,
                                )
                                pages.forEach { (label, destination) ->
                                    OutlinedButton(onClick = { features.add(destination) }, modifier = Modifier.fillMaxWidth()) { Text(label) }
                                }
                                OutlinedButton(onClick = ::openWeekReview, modifier = Modifier.fillMaxWidth()) { Text("주간 회고") }
                                currentMember?.let { member ->
                                    OutlinedButton(onClick = { features.add(FeatureRoute.Follow(member, FollowListType.FOLLOWERS)) }, modifier = Modifier.fillMaxWidth()) {
                                        Text("팔로워·팔로잉")
                                    }
                                }
                            },
                        )
                        Screen.MemberDetail -> MemberDetailScreen(
                            memberName = memberDetail?.name ?: "회원",
                            profileUrl = memberDetail?.profile?.absoluteServerUrl() ?: "",
                            posts = memberDetailPosts,
                            postCount = memberPostCount,
                            isLoading = memberDetailLoading,
                            errorMessage = memberDetailError,
                            onBack = ::backFromMember,
                            onOpenPost = ::openPost,
                            onChat = memberDetail?.takeIf { it.email != currentMember?.email && it.email.isNotBlank() }?.let { member ->
                                {
                                    if (!openingDirectChat) scope.launch {
                                        openingDirectChat = true
                                        try {
                                            val room = api.createDirectChat(member.email).toUiChatRoom()
                                            if (screen == Screen.MemberDetail && memberDetail?.email == member.email) {
                                                openChatRoom(room.copy(name = member.name, profileUrl = member.profile.absoluteServerUrl()))
                                            }
                                        } catch (exception: Exception) {
                                            showError(exception, "채팅방을 열지 못했습니다")
                                        } finally {
                                            openingDirectChat = false
                                        }
                                    }
                                }
                            },
                            isOpeningChat = openingDirectChat,
                            additionalActions = {
                                val profile = memberDetail
                                val viewer = currentMember
                                if (profile != null && viewer != null && profile.email.isNotBlank()) {
                                    FollowProfileActions(
                                        api, viewer.email, profile, { features.add(FeatureRoute.Follow(profile, it)) },
                                        onReport = if (profile.email != viewer.email) ({
                                            reportTarget = ReportTarget(ReportTargetType.MEMBER, profile.email, profile.name)
                                        }) else null,
                                        onUnauthorized = ::sessionExpired,
                                    )
                                }
                            },
                        )
                        Screen.Account -> AccountScreen(
                            contentPadding = padding,
                            accounts = accounts,
                            isLoading = accountLoading,
                            errorMessage = accountError,
                            onRetry = { scope.launch { loadAccounts() } },
                            onBack = { screen = accountBackScreen },
                            onOpenHistory = { account -> openAccountHistory(account.number, account.name) },
                            onOpenManagement = { features.add(FeatureRoute.AccountManagement) },
                        )
                        Screen.AccountTransactions -> accountHistory?.let { history ->
                            TransactionScreen(history.number, history.name, api, onBack = { screen = history.backScreen }, onUnauthorized = ::sessionExpired)
                        }
                        Screen.Todos -> TodoScreen(api, onBack = { screen = Screen.Profile }, onWeekReview = ::openWeekReview, onUnauthorized = ::sessionExpired)
                        Screen.Memos -> MemoScreen(api, onBack = { screen = Screen.Profile }, onUnauthorized = ::sessionExpired)
                    }
                }
                if (commentsOpen) {
                    CommentBottomSheet(
                        comments = comments,
                        isLoading = commentsLoading,
                        errorMessage = commentsError,
                        memberEmail = currentMember?.email,
                        isAdmin = currentMember?.role == "ADMIN",
                        onDismiss = { commentsOpen = false; selectedCommentPostId = null },
                        onReload = { selectedCommentPostId?.let { id -> scope.launch { openComments(id) } } },
                        onAddComment = ::addComment,
                        onAddReply = ::addReply,
                        onToggleReplies = { id -> scope.launch { loadReplies(id) } },
                        onChangeItem = ::changeDiscussionItem,
                        onReport = { comment -> reportTarget = ReportTarget(ReportTargetType.COMMENT, comment.id.toString(), comment.body) },
                    )
                }
                if (favoritesOpen) {
                    FavoriteBottomSheet(
                        members = favoriteMembers,
                        isLoading = favoritesLoading,
                        errorMessage = favoritesError,
                        onDismiss = { favoritesOpen = false },
                        onMemberClick = { member ->
                            favoritesOpen = false
                            scope.launch { openMemberDetail(RemoteMember(email = member.email, name = member.name, profile = member.profileUrl)) }
                        },
                    )
                }
            }

            if (loggedIn) {
                chatMembershipJoin?.let { joining ->
                    RoomMembershipDialog(api, joining, { chatMembershipJoin = null }, onComplete = { room ->
                        chatMembershipJoin = null
                        scope.launch { loadChatRooms() }
                        if (room != null) openChatRoom(room.toUiChatRoom())
                        else scope.launch { snackbar.showSnackbar("채팅방을 만들었습니다. 목록에서 선택하세요.") }
                    }, onUnauthorized = ::sessionExpired)
                }
                reportTarget?.let { target ->
                    ReportDialog(api, target, onDismiss = { reportTarget = null }, onSent = {
                        reportTarget = null
                        scope.launch { snackbar.showSnackbar("신고를 접수했습니다") }
                    }, onUnauthorized = ::sessionExpired)
                }
                val activeVoiceCall = voiceCall
                if (activeVoiceCall != null) {
                    VoiceCallWindow(api, activeVoiceCall, onClose = { voiceCall = null }, onUnauthorized = ::sessionExpired)
                } else if (appInForeground && reportTarget == null && chatMembershipJoin == null && !settingsOpen && !commentsOpen) {
                    incomingCall?.let { call ->
                        fun clearCall() {
                            dismissedCallId = call.callId
                            incomingCall = null
                        }
                        IncomingCallDialog(
                            api, call, onAccept = { clearCall(); voiceCall = VoiceCall(call.roomId, call.callId) },
                            onDismiss = ::clearCall, onUnauthorized = ::sessionExpired,
                        )
                    }
                }
            }

            if (settingsOpen && loggedIn) {
                SettingsDialog(
                    themeMode = themeMode,
                    onThemeChange = { mode -> themePreference.save(mode); themeMode = mode },
                    profilePublic = currentMember?.let { it.visibility == "PUBLIC" },
                    savingVisibility = savingVisibility,
                    errorMessage = visibilityError,
                    onVisibilityChange = { isPublic ->
                        if (!savingVisibility) scope.launch {
                            savingVisibility = true
                            visibilityError = null
                            try {
                                val visibility = api.updateProfileVisibility(isPublic)
                                currentMember = currentMember?.copy(visibility = visibility)
                            } catch (exception: Exception) {
                                visibilityError = exception.requestError("프로필 공개 범위를 바꾸지 못했습니다", ::sessionExpired)
                            } finally {
                                savingVisibility = false
                            }
                        }
                    },
                    onPassword = { openExternalUrl("${KwanwooApi.BASE_URL}/member/updatePassword") },
                    onAdmin = if (currentMember?.role == "ADMIN") ({ openExternalUrl("${KwanwooApi.BASE_URL}/admin/administrator") }) else null,
                    onWithdrawal = { openExternalUrl("${KwanwooApi.BASE_URL}/member/withdrawal") },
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

private sealed interface FeatureRoute {
    data class Diary(val id: Long? = null) : FeatureRoute
    data object Collection : FeatureRoute
    data object BookReviews : FeatureRoute
    data object Week : FeatureRoute
    data object SavedBoards : FeatureRoute
    data class Follow(val member: RemoteMember, val type: FollowListType) : FeatureRoute
    data object Reports : FeatureRoute
    data object Appeal : FeatureRoute
    data object AccountManagement : FeatureRoute
    data class Transaction(val account: String, val name: String) : FeatureRoute
}

private data class PostDetail(val post: Post, val previous: Long, val next: Long)

private data class AccountHistory(val number: String, val name: String?, val backScreen: Screen)

private fun BoardLoadResponse.toUiPosts(): List<Post> = boards.map { board ->
    val key = board.id.toString()
    board.toUiPost(like[key] == true, like_count[key] ?: 0, comment_count[key] ?: 0, board.id in bookmarkedIds)
}

private fun BoardDetailResponse.toUiDetail(): PostDetail =
    PostDetail(board.toUiPost(like, like_count, comment_count, bookmarked), previous, next)

private fun RemoteBoard.toUiPost(liked: Boolean, likeCount: Long, commentCount: Long, bookmarked: Boolean): Post = Post(
    id = id,
    author = member.name,
    handle = member.email.substringBefore('@'),
    content = content,
    images = img.filter { it.imgSrc.isNotBlank() }.map { AppImage(remoteUrl = it.imgSrc.absoluteServerUrl()) },
    likeCount = likeCount.toInt(),
    commentCount = commentCount.toInt(),
    date = registerTime.replace('T', ' ').take(16),
    liked = liked,
    profileUrl = member.profile.absoluteServerUrl(),
    memberEmail = member.email,
    bookmarked = bookmarked,
    visibility = visibility,
)

private fun Post.toAuthor() = RemoteMember(email = memberEmail, name = author, profile = profileUrl)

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
    authorEmail = member.email,
)

private fun RemoteReply.toUiPostReply(): PostReply = PostReply(
    id = id,
    author = member.name,
    handle = member.email.substringBefore('@'),
    body = reply.removePrefix("@${commentMember.name} "),
    targetAuthor = commentMember.name,
    profileUrl = member.profile.absoluteServerUrl(),
    authorEmail = member.email,
)

private fun RemoteAccount.toUiAccount(): Account = Account(
    name = name,
    type = accountTypeName,
    number = account,
    amount = "${amount.groupedDigits()}원",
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

private fun notificationUrl(value: String): Url? {
    val site = Url(KwanwooApi.BASE_URL)
    val url = runCatching { Url(if (value.startsWith('/')) KwanwooApi.BASE_URL + value else value) }.getOrNull()
    return url?.takeIf { it.protocol == URLProtocol.HTTPS && it.host == site.host && it.port == site.port }
}
