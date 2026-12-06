package com.kwanwoo.app

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.kwanwoo.app.data.ApiException
import com.kwanwoo.app.data.EmbeddedPage
import com.kwanwoo.app.data.FollowListType
import com.kwanwoo.app.data.IncomingCall
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.RemoteMember
import com.kwanwoo.app.data.RemoteNotification
import com.kwanwoo.app.data.ReportTarget
import com.kwanwoo.app.data.ReportTargetType
import com.kwanwoo.app.data.absoluteServerUrl
import com.kwanwoo.app.data.countUnreadNotifications
import com.kwanwoo.app.data.createDirectChat
import com.kwanwoo.app.data.isTodoReminder
import com.kwanwoo.app.data.loadIncomingCall
import com.kwanwoo.app.data.markNotificationRead
import com.kwanwoo.app.data.nextPageIndex
import com.kwanwoo.app.data.rememberEditorDraftStore
import com.kwanwoo.app.data.rememberTokenStore
import com.kwanwoo.app.data.oauthCallbacks
import com.kwanwoo.app.data.rememberExternalUrlOpener
import com.kwanwoo.app.data.rememberThemePreference
import com.kwanwoo.app.data.secureStudyUrl
import com.kwanwoo.app.data.withdrawMembership
import com.kwanwoo.app.ui.AccountScreen
import com.kwanwoo.app.ui.AccountManagementScreen
import com.kwanwoo.app.ui.AppealHistoryScreen
import com.kwanwoo.app.ui.GuestAppealScreen
import com.kwanwoo.app.ui.AudioCallSetting
import com.kwanwoo.app.ui.BookReviewsScreen
import com.kwanwoo.app.ui.BottomNavigation
import com.kwanwoo.app.ui.ChatListScreen
import com.kwanwoo.app.ui.ChatRoomScreen
import com.kwanwoo.app.ui.CommentBottomSheet
import com.kwanwoo.app.ui.CommentSheetState
import com.kwanwoo.app.ui.CollectionScreen
import com.kwanwoo.app.ui.ConfirmFeatureAction
import com.kwanwoo.app.ui.ContactInformationScreen
import com.kwanwoo.app.ui.DiaryScreen
import com.kwanwoo.app.ui.EmbeddedStudyScreen
import com.kwanwoo.app.ui.FavoriteBottomSheet
import com.kwanwoo.app.ui.FeedScreen
import com.kwanwoo.app.ui.FollowProfileActions
import com.kwanwoo.app.ui.FollowScreen
import com.kwanwoo.app.ui.ForbiddenWordsScreen
import com.kwanwoo.app.ui.IncomingCallDialog
import com.kwanwoo.app.ui.KwanwooTheme
import com.kwanwoo.app.ui.LoginScreen
import com.kwanwoo.app.ui.MemberSearchScreen
import com.kwanwoo.app.ui.MemberDetailScreen
import com.kwanwoo.app.ui.MemoScreen
import com.kwanwoo.app.ui.NotificationScreen
import com.kwanwoo.app.ui.PasswordScreen
import com.kwanwoo.app.ui.PostDetailScreen
import com.kwanwoo.app.ui.ProfileScreen
import com.kwanwoo.app.ui.ProfilePhotoDialog
import com.kwanwoo.app.ui.ProfileTransferScreen
import com.kwanwoo.app.ui.PublicDemoScreen
import com.kwanwoo.app.ui.RealtimeNotificationBanner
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
import com.kwanwoo.app.ui.rememberCallAlerts
import com.kwanwoo.app.ui.rememberShareLink
import com.kwanwoo.app.ui.model.ChatRoom
import com.kwanwoo.app.ui.model.Account
import com.kwanwoo.app.ui.model.Post
import com.kwanwoo.app.ui.model.Screen
import com.kwanwoo.app.ui.model.toUiPosts
import com.kwanwoo.app.ui.model.toUiMember
import com.kwanwoo.app.ui.model.toUiDetail
import com.kwanwoo.app.ui.model.toUiChatRoom
import com.kwanwoo.app.ui.model.toUiAccount
import com.kwanwoo.app.ui.model.toAuthor
import com.kwanwoo.app.ui.model.PostDiscussionState
import kotlinx.coroutines.launch
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay

@Composable
fun App() {
    val systemDarkMode = isSystemInDarkTheme()
    val tokenStore = rememberTokenStore()
    val editorDrafts = rememberEditorDraftStore()
    val callAlerts = rememberCallAlerts()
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
    val navigation = remember { AppNavigation() }
    val features = navigation.features
    var weekOffset by remember { mutableIntStateOf(0) }
    var chatMembershipJoin by remember { mutableStateOf<Boolean?>(null) }
    var reportTarget by remember { mutableStateOf<ReportTarget?>(null) }
    var voiceCall by remember { mutableStateOf<VoiceCall?>(null) }
    var incomingCall by remember { mutableStateOf<IncomingCall?>(null) }
    var dismissedCallId by remember { mutableStateOf<String?>(null) }
    var callEventRevision by remember { mutableIntStateOf(0) }
    var banner by remember { mutableStateOf<RemoteNotification?>(null) }
    var editingProfilePhoto by remember { mutableStateOf(false) }
    var confirmingWithdrawal by remember { mutableStateOf(false) }
    var settingsOpen by remember { mutableStateOf(false) }
    var loadingVisibility by remember { mutableStateOf(false) }
    var savingVisibility by remember { mutableStateOf(false) }
    var visibilityError by remember { mutableStateOf<String?>(null) }
    val posts = remember { mutableStateListOf<Post>() }
    val feedListState = remember(loggedIn) { LazyListState() }
    val pendingLikes = remember { mutableSetOf<Long>() }
    val pendingBookmarks = remember { mutableSetOf<Long>() }
    val accounts = remember { mutableStateListOf<Account>() }
    val chatRooms = remember { mutableStateListOf<ChatRoom>() }
    var unreadNotifications by remember { mutableIntStateOf(0) }
    var notificationRevision by remember { mutableIntStateOf(0) }
    var currentMember by remember { mutableStateOf<RemoteMember?>(null) }
    var openingDirectChat by remember { mutableStateOf(false) }
    var currentRoom by remember { mutableStateOf<ChatRoom?>(null) }
    var loginLoading by remember { mutableStateOf(false) }
    var loginError by remember { mutableStateOf<String?>(null) }
    var feedLoading by remember { mutableStateOf(false) }
    var feedError by remember { mutableStateOf<String?>(null) }
    var nextFeedPage by remember { mutableStateOf<Int?>(null) }
    var accountLoading by remember { mutableStateOf(false) }
    var accountError by remember { mutableStateOf<String?>(null) }
    var chatLoading by remember { mutableStateOf(false) }
    var chatError by remember { mutableStateOf<String?>(null) }

    fun sessionExpired() { loggedIn = false }

    fun openWeekReview() {
        weekOffset = 0
        features.add(FeatureRoute.Week)
    }

    fun showError(exception: Exception, fallback: String) {
        val message = exception.requestError(fallback, ::sessionExpired)
        scope.launch { snackbar.showSnackbar(message) }
    }

    LaunchedEffect(api) {
        oauthCallbacks.collect { callback ->
            val code = callback.code
            if (code == null) {
                loginError = "소셜 로그인을 완료하지 못했습니다. 다시 시도해주세요."
                loginLoading = false
                return@collect
            }

            loginLoading = true
            loginError = null
            try {
                currentMember = api.exchangeOAuthCode(code)
                navigation.screen = Screen.Feed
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
            if (currentMember == null) currentMember = api.me()
            val response = api.loadPosts(cursor = page)
            if (!append) posts.clear()
            val existing = posts.mapTo(mutableSetOf()) { it.id }
            posts.addAll(response.toUiPosts().filter { existing.add(it.id) })
            nextFeedPage = nextPageIndex(page, response.nextCursor)
        } catch (exception: Exception) {
            feedError = exception.requestError("게시글을 불러오지 못했습니다", ::sessionExpired)
        } finally {
            feedLoading = false
        }
    }

    fun updatePost(id: Long, change: (Post) -> Post) {
        for (items in listOfNotNull(posts, navigation.memberProfile?.posts)) {
            val index = items.indexOfFirst { it.id == id }
            if (index >= 0) items[index] = change(items[index])
        }
        navigation.postPage?.let { page ->
            page.detail?.takeIf { it.post.id == id }?.let { page.detail = it.copy(post = change(it.post)) }
        }
    }

    fun findPost(id: Long): Post? = navigation.postPage?.detail?.post?.takeIf { it.id == id } ?: posts.firstOrNull { it.id == id }

    fun openComments(id: Long) {
        val discussion = PostDiscussionState(
            api, id,
            onCommentCountChanged = { change -> updatePost(id) { it.copy(commentCount = change(it.commentCount)) } },
            onUnauthorized = ::sessionExpired,
        )
        navigation.openPostSheet(PostSheet.Comments(id, CommentSheetState(discussion)))
    }

    fun toggleLike(id: Long) {
        val post = findPost(id) ?: return
        if (!pendingLikes.add(id)) return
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
        if (!pendingBookmarks.add(id)) return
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

    suspend fun loadAccounts() {
        accountLoading = true
        accountError = null
        try {
            val response = api.loadAccounts()
            accounts.clear()
            accounts.addAll(response.list.map { it.toUiAccount() })
        } catch (exception: Exception) {
            accountError = exception.message ?: "계좌를 불러오지 못했습니다"
            if (exception is ApiException && exception.statusCode == 401) loggedIn = false
        } finally {
            accountLoading = false
        }
    }

    suspend fun loadMemberPostPage(profile: MemberProfileState) {
        val page = profile.nextPage ?: return
        if (profile.loading) return
        profile.loading = true
        profile.error = null
        try {
            val response = api.loadMemberPosts(profile.member.email, cursor = page, limit = 30)
            val ids = profile.posts.mapTo(mutableSetOf()) { it.id }
            profile.posts.addAll(response.toUiPosts().filter { ids.add(it.id) })
            profile.postCount = response.totalCount
            profile.nextPage = nextPageIndex(page, response.nextCursor)?.takeIf { response.boards.isNotEmpty() }
        } catch (exception: Exception) {
            profile.error = exception.requestError("회원 게시글을 불러오지 못했습니다") {
                if (navigation.memberProfile === profile) sessionExpired()
            }
        } finally {
            profile.loading = false
        }
    }

    suspend fun openMemberDetail(member: RemoteMember, fromSheet: PostSheet? = null) {
        navigation.openMember(member, fromSheet)?.let { loadMemberPostPage(it) }
    }

    suspend fun loadChatRooms() {
        if (chatLoading) return
        chatLoading = true
        chatError = null
        try {
            val rooms = api.loadChatRooms().map { it.toUiChatRoom() }
            chatRooms.clear()
            chatRooms.addAll(rooms)
        } catch (exception: Exception) {
            chatError = exception.requestError("채팅 목록을 불러오지 못했습니다", ::sessionExpired)
        } finally {
            chatLoading = false
        }
    }

    fun openChatRoom(room: ChatRoom) {
        currentRoom = room
        navigation.openChatRoom()
    }

    suspend fun updateUnreadNotifications() {
        try {
            unreadNotifications = api.countUnreadNotifications().coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
        } catch (exception: Exception) {
            exception.requestError("읽지 않은 알림을 확인하지 못했습니다", ::sessionExpired)
        }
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
                    ?: secureStudyUrl(target)?.takeIf { it.encodedPath in setOf("/board/view", "/comment") }
                        ?.parameters?.get("id")?.toLongOrNull()
                    ?: return
                if (id <= 0) return
                navigation.openPost(id)
                if (notification.notiGroup != "FAVORITE") openComments(id)
            }
            "CHAT", "CALL" -> {
                val roomId = target.takeIf { it.matches(Regex("[a-zA-Z0-9_-]{1,128}")) }
                    ?: secureStudyUrl(target)?.takeIf { it.encodedPath == "/chat/chatRoom" }?.parameters?.get("roomId")
                    ?: return
                scope.launch {
                    try {
                        val room = chatRooms.firstOrNull { it.roomId == roomId }
                            ?: api.loadChatRooms().firstOrNull { it.roomId == roomId }?.toUiChatRoom()
                        if (loggedIn) {
                            if (room != null) openChatRoom(room) else snackbar.showSnackbar("참여 중인 채팅방을 찾을 수 없습니다")
                        }
                    } catch (exception: Exception) {
                        showError(exception, "알림의 채팅방을 열지 못했습니다")
                    }
                }
            }
            "TRAN" -> {
                if (target.isNotBlank()) navigation.openAccountHistory(target, accounts.firstOrNull { it.number == target }?.name)
            }
            "ADMIN" -> {
                if (notification.isTodoReminder()) {
                    features.add(FeatureRoute.TodoReminder)
                    return
                }
                val url = secureStudyUrl(target) ?: return
                val path = url.encodedPath
                if (currentMember?.role == "ADMIN" && (path in setOf("/admin/report", "/admin/appeal") ||
                    path.startsWith("/admin/report/") || path.startsWith("/admin/appeal/"))
                ) {
                    val query = url.encodedQuery.takeIf { it.isNotBlank() }?.let { "?$it" }.orEmpty()
                    features.add(FeatureRoute.Web(EmbeddedPage.ADMIN, path + query))
                }
            }
        }
    }

    LaunchedEffect(loggedIn) {
        if (loggedIn) loadFeed() else {
            navigation.clearSession()
            chatMembershipJoin = null
            reportTarget = null
            voiceCall = null
            incomingCall = null
            dismissedCallId = null
            banner = null
            editingProfilePhoto = false
            confirmingWithdrawal = false
            posts.clear()
            accounts.clear()
            chatRooms.clear()
            unreadNotifications = 0
            nextFeedPage = null
            pendingLikes.clear()
            pendingBookmarks.clear()
            currentRoom = null
            currentMember = null
            settingsOpen = false
        }
    }

    LaunchedEffect(loggedIn, navigation.screen) {
        if (loggedIn && navigation.screen == Screen.Account && accounts.isEmpty()) loadAccounts()
        if (loggedIn && navigation.screen == Screen.Chats) loadChatRooms()
    }

    LaunchedEffect(loggedIn, navigation.screen) {
        if (loggedIn) updateUnreadNotifications()
    }

    LaunchedEffect(loggedIn, settingsOpen) {
        if (!loggedIn || !settingsOpen) return@LaunchedEffect
        loadingVisibility = true
        visibilityError = null
        try {
            currentMember = api.me()
        } catch (exception: Exception) {
            visibilityError = exception.requestError("프로필 공개 설정을 불러오지 못했습니다", ::sessionExpired)
        } finally {
            loadingVisibility = false
        }
    }

    val foreground by rememberUpdatedState(appInForeground)
    LaunchedEffect(loggedIn, appInForeground, voiceCall, callEventRevision) {
        if (!loggedIn || voiceCall != null) return@LaunchedEffect
        while (loggedIn) {
            try {
                incomingCall = api.loadIncomingCall()?.takeUnless { it.callId == dismissedCallId }
            } catch (exception: Exception) {
                exception.requestError("수신 통화를 확인하지 못했습니다", ::sessionExpired)
                if (exception is ApiException && exception.statusCode in setOf(401, 403, 404)) break
            }
            if (!appInForeground) break
            delay(8_000)
        }
    }

    val callToAlert = incomingCall
    DisposableEffect(callAlerts, callToAlert?.callId, loggedIn) {
        if (loggedIn && callToAlert != null) callAlerts.show(callToAlert)
        onDispose { callToAlert?.let { callAlerts.dismiss(it.callId) } }
    }

    LaunchedEffect(banner) {
        if (banner != null) {
            delay(5_000)
            banner = null
        }
    }

    LaunchedEffect(loggedIn) {
        if (!loggedIn) return@LaunchedEffect
        coroutineScope {
            val changes = Channel<Unit>(Channel.CONFLATED)
            val seenNotifications = linkedMapOf<Long, String?>()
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
                        api.watchNotificationChanges(onNotification = { event ->
                            if (event.notiGroup == "CALL") callEventRevision++
                            val revision = event.updateTime ?: event.registerTime
                            if (!seenNotifications.containsKey(event.id) || seenNotifications[event.id] != revision) {
                                seenNotifications[event.id] = revision
                                if (seenNotifications.size > 100) seenNotifications.remove(seenNotifications.keys.first())
                                if (foreground && event.readStatus == "UNREAD" && event.notiGroup != "CALL") banner = event
                            }
                        }, onRead = { event ->
                            if (banner?.let(event::covers) == true) banner = null
                            if (event.notiGroup == "CALL") callEventRevision++
                        }) {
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

    val activePost = navigation.postPage.takeIf { navigation.screen == Screen.PostDetail }
    LaunchedEffect(loggedIn, activePost, activePost?.retry) {
        if (!loggedIn || activePost == null) return@LaunchedEffect
        activePost.loading = true
        activePost.error = null
        try {
            val detail = api.loadPost(activePost.id).toUiDetail()
            if (navigation.postPage === activePost) {
                updatePost(activePost.id) { detail.post }
                activePost.detail = detail
            }
        } catch (exception: Exception) {
            activePost.error = exception.requestError("게시글을 불러오지 못했습니다", ::sessionExpired)
            if (exception is ApiException && exception.statusCode in setOf(403, 404)) activePost.detail = null
        } finally {
            activePost.loading = false
        }
    }

    KwanwooTheme(darkTheme = themeMode.isDark(systemDarkMode)) {
        val feature = features.lastOrNull()
        if (loggedIn && feature == null && navigation.backScreen != null && !settingsOpen && navigation.postSheet == null) {
            SystemBackHandler(onBack = navigation::back)
        }
        Box(modifier = Modifier.fillMaxSize()) {
            if (feature != null && (loggedIn || feature.guestAccessible())) key(feature) {
                when (feature) {
                    is FeatureRoute.Diary -> DiaryScreen(api, currentMember?.id ?: 0, feature.id, navigation::closeFeature, ::sessionExpired)
                    FeatureRoute.Collection -> CollectionScreen(api, openExternalUrl, navigation::closeFeature, ::sessionExpired)
                    FeatureRoute.BookReviews -> BookReviewsScreen(api, currentMember?.role == "ADMIN", navigation::closeFeature, ::sessionExpired)
                    FeatureRoute.Week -> WeekReviewScreen(api, weekOffset, { weekOffset = it }, navigation::closeFeature, { features.add(FeatureRoute.Diary(it)) }, ::sessionExpired)
                    FeatureRoute.SavedBoards -> SavedBoardsScreen(
                        api, navigation::closeFeature, navigation::openPost, { id -> updatePost(id) { it.copy(bookmarked = false) } }, ::sessionExpired,
                    )
                    is FeatureRoute.Follow -> FollowScreen(
                        api, feature.member, currentMember?.email.orEmpty(), feature.type, navigation::closeFeature,
                        onMember = { member -> scope.launch { openMemberDetail(member) } },
                        onUnauthorized = ::sessionExpired,
                    )
                    FeatureRoute.Reports -> ReportsScreen(api, navigation::closeFeature, ::sessionExpired)
                    FeatureRoute.AppealHistory -> AppealHistoryScreen(api, navigation::closeFeature, ::sessionExpired)
                    FeatureRoute.Appeal -> GuestAppealScreen(api, navigation::closeFeature)
                    FeatureRoute.Forbidden -> ForbiddenWordsScreen(api, navigation::closeFeature, ::sessionExpired)
                    FeatureRoute.Contact -> ContactInformationScreen(api, navigation::closeFeature, {
                        navigation.closeFeature()
                        scope.launch { snackbar.showSnackbar("회원 정보를 저장했습니다") }
                    }, ::sessionExpired)
                    FeatureRoute.Password, FeatureRoute.Recover -> PasswordScreen(
                        api, currentMember.takeIf { feature == FeatureRoute.Password }, navigation::closeFeature, {
                            navigation.closeFeature()
                            if (loggedIn) sessionExpired()
                            navigation.screen = Screen.Feed
                            loginError = null
                        }, ::sessionExpired,
                    )
                    FeatureRoute.Demo -> PublicDemoScreen(navigation::closeFeature)
                    is FeatureRoute.Web -> EmbeddedStudyScreen(
                        api, feature.page, feature.path, navigation::closeFeature, openExternalUrl, ::sessionExpired,
                        signedIn = loggedIn,
                    )
                    FeatureRoute.TodoReminder -> TodoScreen(api, navigation::closeFeature, ::openWeekReview, ::sessionExpired)
                    is FeatureRoute.Transfer -> ProfileTransferScreen(
                        api, feature.email, feature.name, navigation::closeFeature, { scope.launch { loadAccounts() } }, ::sessionExpired,
                    )
                    FeatureRoute.AccountManagement -> AccountManagementScreen(
                        api, navigation::closeFeature,
                        onHistory = { account -> features.add(FeatureRoute.Transaction(account.account, account.name)) },
                        onChanged = { scope.launch { loadAccounts() } }, onUnauthorized = ::sessionExpired,
                    )
                    is FeatureRoute.Transaction -> TransactionScreen(feature.account, feature.name, api, {
                        navigation.closeFeature()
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
                                currentMember = api.login(email, password)
                                loggedIn = true
                                navigation.screen = Screen.Feed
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
                    onRegister = { features.add(FeatureRoute.Web(EmbeddedPage.SIGN_UP)) },
                    onRecoverAccount = { features.add(FeatureRoute.Recover) },
                    onAppeal = { features.add(FeatureRoute.Appeal) },
                    onDemo = { features.add(FeatureRoute.Demo) },
                    onPortfolio = { features.add(FeatureRoute.Web(EmbeddedPage.PORTFOLIO)) },
                    onGames = { features.add(FeatureRoute.Web(EmbeddedPage.GAMES)) },
                )
            } else {
                Scaffold(
                    containerColor = MaterialTheme.colorScheme.background,
                    snackbarHost = { SnackbarHost(snackbar) },
                    bottomBar = {
                        if (navigation.screen !in setOf(Screen.ChatRoom, Screen.MemberDetail, Screen.PostDetail, Screen.Todos, Screen.Memos, Screen.AccountTransactions)) {
                            BottomNavigation(
                                current = navigation.screen,
                                unreadNotifications = unreadNotifications,
                                onNavigate = { navigation.screen = it },
                                onSettings = { visibilityError = null; settingsOpen = true },
                            )
                        }
                    },
                ) { padding ->
                    when (navigation.screen) {
                        Screen.Feed -> FeedScreen(
                            contentPadding = padding,
                            listState = feedListState,
                            posts = posts,
                            isLoading = feedLoading,
                            errorMessage = feedError,
                            hasMore = nextFeedPage != null,
                            onRefresh = { scope.launch { loadFeed() } },
                            onLoadMore = { scope.launch { loadFeed(append = true) } },
                            onLike = ::toggleLike,
                            onBookmark = ::toggleBookmark,
                            onComments = ::openComments,
                            onLikes = { id -> navigation.openPostSheet(PostSheet.Favorites(id)) },
                            onOpen = navigation::openPost,
                            onGames = { features.add(FeatureRoute.Web(EmbeddedPage.GAMES)) },
                            onAuthorClick = { post ->
                                scope.launch {
                                    openMemberDetail(post.toAuthor())
                                }
                            },
                        )
                        Screen.PostDetail -> navigation.postPage?.let { page ->
                            val detail = page.detail
                            val post = detail?.post
                            PostDetailScreen(
                                post = post,
                                listState = page.listState,
                                isLoading = page.loading,
                                errorMessage = page.error,
                                canManage = post != null && post.memberEmail == currentMember?.email,
                                onBack = navigation::backFromPost,
                                onRetry = { page.retry++ },
                                onLike = { post?.let { toggleLike(it.id) } },
                                onBookmark = { post?.let { toggleBookmark(it.id) } },
                                onComments = { post?.let { openComments(it.id) } },
                                onLikes = { post?.let { navigation.openPostSheet(PostSheet.Favorites(it.id)) } },
                                onAuthorClick = {
                                    if (page.backScreen == Screen.MemberDetail && post?.memberEmail == navigation.memberProfile?.member?.email) {
                                        navigation.backFromPost()
                                    } else if (post != null) {
                                        scope.launch { openMemberDetail(post.toAuthor()) }
                                    }
                                },
                                onPrevious = detail?.previous?.takeIf { it > 0 }?.let { id -> { navigation.openPost(id) } },
                                onNext = detail?.next?.takeIf { it > 0 }?.let { id -> { navigation.openPost(id) } },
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
                                        navigation.memberProfile?.takeIf { it.member.email == post.memberEmail }?.let { profile ->
                                            profile.posts.removeAll { it.id == post.id }
                                            profile.postCount = profile.postCount?.minus(1)?.coerceAtLeast(0)
                                        }
                                        if (navigation.postPage === page) navigation.backFromPost()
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
                            memberId = currentMember?.id ?: 0,
                            onPublished = { id ->
                                navigation.screen = Screen.Feed
                                navigation.openPost(id)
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
                                onBack = navigation::back,
                                onLeave = {
                                    chatRooms.removeAll { it.roomId == room.roomId }
                                    currentRoom = null
                                    navigation.leaveChatRoom()
                                },
                                onShare = shareLink,
                                onVoiceCall = { voiceCall = VoiceCall(room.roomId) },
                                onReport = { reportTarget = it },
                                onMember = { member -> scope.launch { openMemberDetail(member) } },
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
                            onOpenTodos = { navigation.screen = Screen.Todos },
                            onOpenMemos = { navigation.screen = Screen.Memos },
                            onOpenBookmarks = { features.add(FeatureRoute.SavedBoards) },
                            onOpenAccount = { navigation.screen = Screen.Account },
                            additionalActions = {
                                val pages = listOf(
                                    "일기" to FeatureRoute.Diary(), "컬렉션" to FeatureRoute.Collection,
                                    "독후감" to FeatureRoute.BookReviews,
                                    "내 신고 내역" to FeatureRoute.Reports,
                                    "제재·이의제기 내역" to FeatureRoute.AppealHistory,
                                    "금지어" to FeatureRoute.Forbidden, "개발 포트폴리오" to FeatureRoute.Web(EmbeddedPage.PORTFOLIO),
                                )
                                pages.forEach { (label, destination) ->
                                    OutlinedButton(
                                        enabled = destination !is FeatureRoute.Diary || currentMember != null,
                                        onClick = { features.add(destination) }, modifier = Modifier.fillMaxWidth(),
                                    ) { Text(label) }
                                }
                                OutlinedButton(onClick = ::openWeekReview, modifier = Modifier.fillMaxWidth()) { Text("주간 회고") }
                                currentMember?.let { member ->
                                    OutlinedButton(onClick = { editingProfilePhoto = true }, modifier = Modifier.fillMaxWidth()) { Text("프로필 사진 변경") }
                                    OutlinedButton(onClick = { features.add(FeatureRoute.Contact) }, modifier = Modifier.fillMaxWidth()) { Text("전화번호·생년월일") }
                                    OutlinedButton(onClick = { features.add(FeatureRoute.Follow(member, FollowListType.FOLLOWERS)) }, modifier = Modifier.fillMaxWidth()) {
                                        Text("팔로워·팔로잉")
                                    }
                                }
                            },
                        )
                        Screen.MemberDetail -> navigation.memberProfile?.let { profile ->
                            val member = profile.member
                            MemberDetailScreen(
                                memberName = member.name,
                                listState = profile.listState,
                                profileUrl = member.profile.absoluteServerUrl(),
                                posts = profile.posts,
                                postCount = profile.postCount,
                                isLoading = profile.loading,
                                errorMessage = profile.error,
                                onBack = navigation::backFromMember,
                                onOpenPost = navigation::openPost,
                                onChat = if (member.email.isNotBlank() && member.email != currentMember?.email) {
                                    {
                                        if (!openingDirectChat) scope.launch {
                                            openingDirectChat = true
                                            try {
                                                val room = api.createDirectChat(member.email).toUiChatRoom()
                                                if (navigation.screen == Screen.MemberDetail && navigation.memberProfile === profile) {
                                                    openChatRoom(room.copy(name = member.name, profileUrl = member.profile.absoluteServerUrl()))
                                                }
                                            } catch (exception: Exception) {
                                                showError(exception, "채팅방을 열지 못했습니다")
                                            } finally {
                                                openingDirectChat = false
                                            }
                                        }
                                    }
                                } else null,
                                isOpeningChat = openingDirectChat,
                                onLoadMore = if (profile.nextPage != null) ({ scope.launch { loadMemberPostPage(profile) } }) else null,
                                additionalActions = {
                                    val viewer = currentMember
                                    if (viewer != null && member.email.isNotBlank()) {
                                        FollowProfileActions(
                                            api, viewer.email, member, { features.add(FeatureRoute.Follow(member, it)) },
                                            onReport = if (member.email != viewer.email) ({
                                                reportTarget = ReportTarget(ReportTargetType.MEMBER, member.email, member.name)
                                            }) else null,
                                            onUnauthorized = ::sessionExpired,
                                        )
                                        if (member.email != viewer.email && profile.error == null && !profile.loading) {
                                            OutlinedButton(onClick = { features.add(FeatureRoute.Transfer(member.email, member.name)) }) { Text("계좌이체") }
                                        }
                                    }
                                },
                            )
                        }
                        Screen.Account -> AccountScreen(
                            contentPadding = padding,
                            accounts = accounts,
                            isLoading = accountLoading,
                            errorMessage = accountError,
                            onRetry = { scope.launch { loadAccounts() } },
                            onBack = navigation::back,
                            onOpenHistory = { account -> navigation.openAccountHistory(account.number, account.name) },
                            onOpenManagement = { features.add(FeatureRoute.AccountManagement) },
                        )
                        Screen.AccountTransactions -> navigation.accountHistory?.let { history ->
                            TransactionScreen(history.number, history.name, api, onBack = navigation::back, onUnauthorized = ::sessionExpired)
                        }
                        Screen.Todos -> TodoScreen(api, onBack = { navigation.screen = Screen.Profile }, onWeekReview = ::openWeekReview, onUnauthorized = ::sessionExpired)
                        Screen.Memos -> MemoScreen(api, onBack = { navigation.screen = Screen.Profile }, onUnauthorized = ::sessionExpired)
                    }
                }
                navigation.postSheet?.let { sheet ->
                    val id = sheet.postId
                    key(sheet) {
                        val dismiss = { navigation.dismissPostSheet(sheet) }
                        val openProfile: (RemoteMember) -> Unit = { member ->
                            scope.launch { openMemberDetail(member, fromSheet = sheet) }
                        }
                        when (sheet) {
                            is PostSheet.Comments -> CommentBottomSheet(
                                state = sheet.state,
                                memberEmail = currentMember?.email,
                                isAdmin = currentMember?.role == "ADMIN",
                                onDismiss = dismiss,
                                onMemberClick = openProfile,
                                onReport = { comment -> reportTarget = ReportTarget(ReportTargetType.COMMENT, comment.id.toString(), comment.body) },
                            )
                            is PostSheet.Favorites -> FavoriteBottomSheet(
                                postId = id,
                                listState = sheet.listState,
                                viewerEmail = currentMember?.email,
                                api = api,
                                onDismiss = dismiss,
                                onMemberClick = { member ->
                                    openProfile(RemoteMember(email = member.email, name = member.name, profile = member.profileUrl))
                                },
                                onUnauthorized = ::sessionExpired,
                            )
                        }
                    }
                }
            }

            if (loggedIn) {
                val currentBanner = banner
                if (currentBanner != null && appInForeground && feature !is FeatureRoute.Web && voiceCall == null &&
                    !settingsOpen && navigation.postSheet == null && incomingCall == null
                ) {
                    RealtimeNotificationBanner(
                        currentBanner, Modifier.align(Alignment.TopCenter).safeDrawingPadding().padding(12.dp),
                        onOpen = {
                            banner = null
                            scope.launch {
                                try {
                                    api.markNotificationRead(currentBanner.id)
                                    updateUnreadNotifications()
                                } catch (exception: Exception) {
                                    showError(exception, "알림을 읽음 처리하지 못했습니다")
                                }
                            }
                            openNotification(currentBanner)
                        },
                        onDismiss = { banner = null },
                    )
                }
                if (editingProfilePhoto) currentMember?.let { member ->
                    ProfilePhotoDialog(api, member, { editingProfilePhoto = false }, {
                        editingProfilePhoto = false
                        scope.launch {
                            try {
                                val updated = api.me()
                                currentMember = updated
                                navigation.memberProfile?.takeIf { it.member.id == updated.id }?.member = updated
                                loadFeed()
                                snackbar.showSnackbar("프로필 사진을 변경했습니다")
                            } catch (exception: Exception) {
                                showError(exception, "사진은 변경했지만 프로필을 다시 불러오지 못했습니다")
                            }
                        }
                    }, ::sessionExpired)
                }
                if (confirmingWithdrawal) currentMember?.let { member ->
                    ConfirmFeatureAction(
                        "회원에서 탈퇴할까요?", "회원 정보와 작성한 콘텐츠가 삭제됩니다.", "탈퇴",
                        onDismiss = { confirmingWithdrawal = false }, onUnauthorized = ::sessionExpired,
                        action = { api.withdrawMembership() }, onSuccess = {
                            editorDrafts.clearMember(member.id)
                            confirmingWithdrawal = false
                            navigation.screen = Screen.Feed
                            sessionExpired()
                        },
                    )
                }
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
                    VoiceCallWindow(
                        api, activeVoiceCall, onClose = { voiceCall = null }, onUnauthorized = ::sessionExpired,
                        keepGameSession = (feature as? FeatureRoute.Web)?.page == EmbeddedPage.GAMES,
                    )
                } else if (appInForeground && feature.canShowIncomingCall() && reportTarget == null && chatMembershipJoin == null &&
                    !settingsOpen && navigation.postSheet == null && !editingProfilePhoto && !confirmingWithdrawal
                ) {
                    incomingCall?.let { call ->
                        fun clearCall() {
                            dismissedCallId = call.callId
                            incomingCall = null
                        }
                        IncomingCallDialog(
                            api, call, onAccept = { clearCall(); voiceCall = VoiceCall(call.roomId, call.callId, call.video) },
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
                    savingVisibility = savingVisibility || loadingVisibility,
                    errorMessage = visibilityError,
                    onVisibilityChange = { isPublic ->
                        if (!savingVisibility && !loadingVisibility) scope.launch {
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
                    audioSettings = { AudioCallSetting(api, ::sessionExpired, callAlerts::requestPermission) },
                    onPassword = { settingsOpen = false; features.add(FeatureRoute.Password) },
                    onAdmin = if (currentMember?.role == "ADMIN") ({ settingsOpen = false; features.add(FeatureRoute.Web(EmbeddedPage.ADMIN)) }) else null,
                    onWithdrawal = { settingsOpen = false; confirmingWithdrawal = true },
                    onDismiss = { settingsOpen = false },
                    onLogout = {
                        settingsOpen = false
                        scope.launch {
                            runCatching { api.logout() }
                            loggedIn = false
                            navigation.screen = Screen.Feed
                        }
                    },
                )
            }
        }
    }
}
