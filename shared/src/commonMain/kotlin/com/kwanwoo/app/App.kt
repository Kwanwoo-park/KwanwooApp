package com.kwanwoo.app

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.TextButton
import com.kwanwoo.app.data.TodoSource
import com.kwanwoo.app.data.secureStudyUrl
import com.kwanwoo.app.ui.DeviceSessionsDialog
import com.kwanwoo.app.ui.TaskFromSourceDialog
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.kwanwoo.app.data.ApiException
import com.kwanwoo.app.data.EmbeddedPage
import com.kwanwoo.app.data.FollowListType
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.RemoteMember
import com.kwanwoo.app.data.RemoteNotification
import com.kwanwoo.app.data.ReportTarget
import com.kwanwoo.app.data.ReportTargetType
import com.kwanwoo.app.data.absoluteServerUrl
import com.kwanwoo.app.data.createDirectChat
import com.kwanwoo.app.data.markNotificationRead
import com.kwanwoo.app.data.nextPageIndex
import com.kwanwoo.app.data.rememberDraftStore
import com.kwanwoo.app.data.rememberTokenStore
import com.kwanwoo.app.data.oauthCallbacks
import com.kwanwoo.app.data.openedPush
import com.kwanwoo.app.data.pushToken
import com.kwanwoo.app.data.readPushNotification
import com.kwanwoo.app.data.registerPush
import com.kwanwoo.app.data.rememberPushInstallation
import com.kwanwoo.app.data.rememberPushPermission
import com.kwanwoo.app.data.unregisterPush
import com.kwanwoo.app.data.rememberUrlOpener
import com.kwanwoo.app.data.rememberThemePreference
import com.kwanwoo.app.data.withdrawMembership
import com.kwanwoo.app.ui.AccountScreen
import com.kwanwoo.app.ui.ManageAccountsScreen
import com.kwanwoo.app.ui.AppealHistoryScreen
import com.kwanwoo.app.ui.GuestAppealScreen
import com.kwanwoo.app.ui.AudioCallSetting
import com.kwanwoo.app.ui.BoardActions
import com.kwanwoo.app.ui.BoardSearchScreen
import com.kwanwoo.app.ui.BookReviewsScreen
import com.kwanwoo.app.ui.BottomNavigation
import com.kwanwoo.app.ui.ChatListScreen
import com.kwanwoo.app.ui.ChatRoomScreen
import com.kwanwoo.app.ui.CommentBottomSheet
import com.kwanwoo.app.ui.CommentSheetState
import com.kwanwoo.app.ui.CollectionScreen
import com.kwanwoo.app.ui.ConfirmFeatureAction
import com.kwanwoo.app.ui.ContactScreen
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
import com.kwanwoo.app.ui.TransferScreen
import com.kwanwoo.app.ui.PublicDemoScreen
import com.kwanwoo.app.ui.NotificationBanner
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

@Composable
fun App() {
    val systemDarkMode = isSystemInDarkTheme()
    val tokenStore = rememberTokenStore()
    val editorDrafts = rememberDraftStore()
    val callAlerts = rememberCallAlerts()
    val pushInstallation = rememberPushInstallation()
    val requestPush = rememberPushPermission()
    val devicePushToken by pushToken.collectAsState()
    val pushNotificationId by openedPush.collectAsState()
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    val appInForeground = lifecycle.isAtLeast(Lifecycle.State.STARTED)
    val themePreference = rememberThemePreference()
    var themeMode by remember(themePreference) { mutableStateOf(themePreference.load()) }
    val api = remember(tokenStore) { KwanwooApi(tokenStore) }
    val openExternalUrl = rememberUrlOpener()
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
    var editingProfilePhoto by remember { mutableStateOf(false) }
    var confirmingWithdrawal by remember { mutableStateOf(false) }
    var settingsOpen by remember { mutableStateOf(false) }
    var deviceSettingsOpen by remember { mutableStateOf(false) }
    var taskBoardId by remember { mutableStateOf<Long?>(null) }
    var sourceMessageId by remember { mutableStateOf<String?>(null) }
    var loadingVisibility by remember { mutableStateOf(false) }
    var savingVisibility by remember { mutableStateOf(false) }
    var visibilityError by remember { mutableStateOf<String?>(null) }
    val posts = remember { mutableStateListOf<Post>() }
    val feedListState = remember(loggedIn) { LazyListState() }
    val pendingLikes = remember { mutableSetOf<Long>() }
    val pendingBookmarks = remember { mutableSetOf<Long>() }
    val accounts = remember { mutableStateListOf<Account>() }
    val chatRooms = remember { mutableStateListOf<ChatRoom>() }
    var currentMember by remember { mutableStateOf<RemoteMember?>(null) }
    var openingDirectChat by remember { mutableStateOf(false) }
    var currentRoom by remember { mutableStateOf<ChatRoom?>(null) }
    var loginLoading by remember { mutableStateOf(false) }
    var loginError by remember { mutableStateOf<String?>(null) }
    var feedLoading by remember { mutableStateOf(false) }
    var feedError by remember { mutableStateOf<String?>(null) }
    var feedAppendError by remember { mutableStateOf<String?>(null) }
    var nextFeedPage by remember { mutableStateOf<Int?>(null) }
    var accountLoading by remember { mutableStateOf(false) }
    var accountError by remember { mutableStateOf<String?>(null) }
    var chatLoading by remember { mutableStateOf(false) }
    var chatError by remember { mutableStateOf<String?>(null) }

    fun sessionExpired() { loggedIn = false }

    val notifications = rememberNotifications(
        api, loggedIn, appInForeground, voiceCall != null, callAlerts, ::sessionExpired,
    )

    fun openWeekReview() {
        weekOffset = 0
        features.add(FeatureRoute.Week)
    }

    fun showError(exception: Exception, fallback: String) {
        val message = exception.requestError(fallback, ::sessionExpired)
        scope.launch { snackbar.showSnackbar(message) }
    }

    suspend fun signIn(errorFallback: String, authenticate: suspend () -> RemoteMember) {
        loginLoading = true
        loginError = null
        try {
            currentMember = authenticate()
            navigation.screen = Screen.Feed
            loggedIn = true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (exception: Exception) {
            loginError = exception.message ?: errorFallback
        } finally {
            loginLoading = false
        }
    }

    LaunchedEffect(api) {
        oauthCallbacks.collect { callback ->
            val code = callback.code
            if (code == null) {
                loginError = "소셜 로그인을 완료하지 못했습니다. 다시 시도해주세요."
                loginLoading = false
                return@collect
            }

            signIn("소셜 로그인에 실패했습니다") { api.exchangeOAuthCode(code) }
        }
    }

    suspend fun loadFeed(append: Boolean = false) {
        if (feedLoading) return
        val page = if (append) nextFeedPage ?: return else 0
        feedLoading = true
        feedError = null
        feedAppendError = null
        try {
            if (currentMember == null) currentMember = api.me()
            val response = api.loadPosts(cursor = page, limit = 10)
            if (!append) posts.clear()
            val existing = posts.mapTo(mutableSetOf()) { it.id }
            posts.addAll(response.toUiPosts().filter { existing.add(it.id) })
            nextFeedPage = nextPageIndex(page, response.nextCursor)
        } catch (exception: Exception) {
            val message = exception.requestError("게시글을 불러오지 못했습니다", ::sessionExpired)
            if (append) feedAppendError = message else feedError = message
        } finally {
            feedLoading = false
        }
    }

    fun updatePost(id: Long, change: (Post) -> Post) {
        for (items in listOfNotNull(posts, navigation.memberProfile?.posts)) {
            val index = items.indexOfFirst { it.id == id }
            if (index >= 0) items[index] = change(items[index])
        }
        navigation.boardSearch?.updatePost(id, change)
        navigation.postPage?.let { page ->
            page.detail?.takeIf { it.post.id == id }?.let { page.detail = it.copy(post = change(it.post)) }
        }
    }

    fun findPost(id: Long): Post? = navigation.postPage?.detail?.post?.takeIf { it.id == id }
        ?: navigation.boardSearch?.findPost(id)
        ?: posts.firstOrNull { it.id == id }
        ?: navigation.memberProfile?.posts?.firstOrNull { it.id == id }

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
        sourceMessageId = null
        currentRoom = room
        navigation.openChatRoom()
    }

    fun openTodoSource(source: String) {
        val url = secureStudyUrl(source) ?: return
        when (url.encodedPath) {
            "/board/view" -> url.parameters["id"]?.toLongOrNull()?.let { id ->
                navigation.closeFeature()
                navigation.openPost(id)
            }
            "/chat/chatRoom" -> scope.launch {
                val roomId = url.parameters["roomId"] ?: return@launch
                try {
                    val room = chatRooms.firstOrNull { it.roomId == roomId }
                        ?: api.loadChatRooms().firstOrNull { it.roomId == roomId }?.toUiChatRoom()
                    if (room == null) snackbar.showSnackbar("원문 채팅방을 열 수 없습니다")
                    else {
                        navigation.closeFeature()
                        openChatRoom(room)
                        sourceMessageId = url.parameters["messageId"]
                    }
                } catch (exception: Exception) {
                    showError(exception, "원문 채팅방을 열 수 없습니다")
                }
            }
        }
    }

    fun openNotification(notification: RemoteNotification) {
        when (val destination = notification.destination()) {
            NotificationDestination.Followers -> currentMember?.let { member ->
                features.add(FeatureRoute.Follow(member, FollowListType.FOLLOWERS))
            }
            NotificationDestination.TodoReminder -> features.add(FeatureRoute.TodoReminder)
            is NotificationDestination.Post -> {
                navigation.openPost(destination.id)
                if (destination.showComments) openComments(destination.id)
            }
            is NotificationDestination.Chat -> scope.launch {
                try {
                    val roomId = destination.roomId
                    val cachedRoom = chatRooms.firstOrNull { it.roomId == roomId }
                    val room = cachedRoom ?: api.loadChatRooms().firstOrNull { it.roomId == roomId }?.toUiChatRoom()
                    if (!loggedIn) return@launch
                    if (room != null) openChatRoom(room)
                    else snackbar.showSnackbar("참여 중인 채팅방을 찾을 수 없습니다")
                } catch (exception: Exception) {
                    showError(exception, "알림의 채팅방을 열지 못했습니다")
                }
            }
            is NotificationDestination.Account -> {
                val accountName = accounts.firstOrNull { it.number == destination.number }?.name
                navigation.openAccountHistory(destination.number, accountName)
            }
            is NotificationDestination.Admin -> {
                if (currentMember?.role == "ADMIN") features.add(FeatureRoute.Web(EmbeddedPage.ADMIN, destination.path))
            }
            null -> Unit
        }
    }

    LaunchedEffect(loggedIn, appInForeground, devicePushToken) {
        val token = devicePushToken ?: return@LaunchedEffect
        if (loggedIn && appInForeground) {
            try {
                api.registerPush(pushInstallation, token)
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: Exception) {
                // Retry registration when the app next enters the foreground.
            }
        }
    }

    LaunchedEffect(loggedIn, appInForeground, pushNotificationId) {
        if (!loggedIn || !appInForeground) return@LaunchedEffect
        val id = pushNotificationId ?: return@LaunchedEffect
        val notification = try {
            api.readPushNotification(id)
        } catch (exception: Exception) {
            if (exception is ApiException && exception.statusCode == 404) openedPush.compareAndSet(id, null)
            showError(exception, "푸시 알림을 열지 못했습니다")
            return@LaunchedEffect
        }
        openNotification(notification)
        // App navigation can replace the current screen while the read marker is sent.
        scope.launch {
            try {
                if (notification.readStatus == "UNREAD") api.markNotificationRead(id)
                notifications.refreshUnreadCount(::sessionExpired)
            } catch (exception: Exception) {
                showError(exception, "알림을 읽음 처리하지 못했습니다")
            }
        }
        openedPush.compareAndSet(id, null)
    }

    LaunchedEffect(loggedIn) {
        if (loggedIn) loadFeed() else {
            navigation.clearSession()
            chatMembershipJoin = null
            reportTarget = null
            voiceCall = null
            editingProfilePhoto = false
            confirmingWithdrawal = false
            posts.clear()
            accounts.clear()
            chatRooms.clear()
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
        if (loggedIn) notifications.refreshUnreadCount(::sessionExpired)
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
        val bottomNavigation: @Composable () -> Unit = {
            BottomNavigation(
                current = navigation.screen,
                unreadNotifications = notifications.unreadCount,
                onNavigate = navigation::openScreen,
                onSettings = { visibilityError = null; settingsOpen = true },
                profileName = currentMember?.name.orEmpty(),
                profileUrl = currentMember?.profile,
            )
        }
        val boardActions = BoardActions(
            viewerEmail = currentMember?.email,
            onLike = ::toggleLike,
            onBookmark = ::toggleBookmark,
            onSaveTask = { taskBoardId = it },
            onComments = ::openComments,
            onLikes = { navigation.openPostSheet(PostSheet.Favorites(it)) },
            onOpen = navigation::openPost,
            onAuthorClick = { post -> scope.launch { openMemberDetail(post.toAuthor()) } },
            onReport = { post -> reportTarget = ReportTarget(ReportTargetType.BOARD, post.id.toString(), post.content) },
        )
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
                    is FeatureRoute.BoardSearch -> Scaffold(bottomBar = bottomNavigation, snackbarHost = { SnackbarHost(snackbar) }) { padding ->
                        BoardSearchScreen(
                            padding, feature.state, api, navigation::back, { navigation.openScreen(Screen.Feed) }, boardActions, ::sessionExpired,
                        )
                    }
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
                    FeatureRoute.Contact -> ContactScreen(api, navigation::closeFeature, {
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
                    FeatureRoute.TodoReminder -> TodoScreen(api, navigation::closeFeature, ::openWeekReview, ::sessionExpired, ::openTodoSource)
                    is FeatureRoute.Transfer -> TransferScreen(
                        api, feature.email, feature.name, navigation::closeFeature, { scope.launch { loadAccounts() } }, ::sessionExpired,
                    )
                    FeatureRoute.AccountManagement -> ManageAccountsScreen(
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
                            signIn("로그인에 실패했습니다") { api.login(email, password) }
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
                            bottomNavigation()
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
                            appendError = feedAppendError,
                            nextPage = nextFeedPage,
                            onRefresh = { scope.launch { loadFeed() } },
                            onLoadMore = { scope.launch { loadFeed(append = true) } },
                            actions = boardActions,
                            onBookReviews = { features.add(FeatureRoute.BookReviews) },
                            onSavedBoards = { features.add(FeatureRoute.SavedBoards) },
                            onSearch = { features.add(FeatureRoute.BoardSearch()) },
                            onGames = { features.add(FeatureRoute.Web(EmbeddedPage.GAMES)) },
                        )
                        Screen.PostDetail -> navigation.postPage?.let { page ->
                            val detail = page.detail
                            val post = detail?.post
                            PostDetailScreen(
                                post = post,
                                onSaveTask = { taskBoardId = post?.id },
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
                                        navigation.boardSearch?.postDeleted(post.id)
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
                                initialReferenceId = sourceMessageId,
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
                            liveRevision = notifications.listRevision,
                            onUnreadChanged = { scope.launch { notifications.refreshUnreadCount(::sessionExpired) } },
                            onOpen = ::openNotification,
                            onUnauthorized = ::sessionExpired,
                        )
                        Screen.Profile -> {
                            val member = currentMember
                            ProfileScreen(
                                contentPadding = padding,
                                name = member?.name ?: "회원",
                                email = member?.email.orEmpty(),
                                profileUrl = member?.profile?.absoluteServerUrl().orEmpty(),
                                onOpenPosts = member?.let { { scope.launch { openMemberDetail(it) } } },
                                onOpenFollowers = member?.let { { features.add(FeatureRoute.Follow(it, FollowListType.FOLLOWERS)) } },
                                onOpenFollowing = member?.let { { features.add(FeatureRoute.Follow(it, FollowListType.FOLLOWING)) } },
                                onEditPhoto = member?.let { { editingProfilePhoto = true } },
                                menuActions = buildList {
                                    if (member != null) add("내 일기" to { features.add(FeatureRoute.Diary()) })
                                    add("할 일" to { navigation.screen = Screen.Todos })
                                    add("내 메모" to { navigation.screen = Screen.Memos })
                                    add("계좌 조회" to { navigation.screen = Screen.Account })
                                    add("컬렉션" to { features.add(FeatureRoute.Collection) })
                                    add("금지어 확인" to { features.add(FeatureRoute.Forbidden) })
                                    add("내 신고 내역" to { features.add(FeatureRoute.Reports) })
                                    add("제재·이의제기 내역" to { features.add(FeatureRoute.AppealHistory) })
                                    add("저장한 게시글" to { features.add(FeatureRoute.SavedBoards) })
                                    add("독후감" to { features.add(FeatureRoute.BookReviews) })
                                    add("주간 회고" to ::openWeekReview)
                                    if (member != null) {
                                        add("프로필 사진 변경" to { editingProfilePhoto = true })
                                        add("전화번호·생년월일" to { features.add(FeatureRoute.Contact) })
                                    }
                                    add("개발 포트폴리오" to { features.add(FeatureRoute.Web(EmbeddedPage.PORTFOLIO)) })
                                },
                            )
                        }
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
                        Screen.Todos -> TodoScreen(api, onBack = { navigation.screen = Screen.Profile }, onWeekReview = ::openWeekReview, onUnauthorized = ::sessionExpired, onOpenSource = ::openTodoSource)
                        Screen.Memos -> MemoScreen(api, onBack = { navigation.screen = Screen.Profile }, onUnauthorized = ::sessionExpired)
                    }
                }
            }

            if (loggedIn) {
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
                val currentBanner = notifications.banner
                if (currentBanner != null && appInForeground && feature !is FeatureRoute.Web && voiceCall == null &&
                    !settingsOpen && navigation.postSheet == null && notifications.incomingCall == null
                ) {
                    NotificationBanner(
                        currentBanner, Modifier.align(Alignment.TopCenter).safeDrawingPadding().padding(12.dp),
                        onOpen = {
                            notifications.dismissBanner(currentBanner)
                            scope.launch {
                                try {
                                    api.markNotificationRead(currentBanner.id)
                                    notifications.refreshUnreadCount(::sessionExpired)
                                } catch (exception: Exception) {
                                    showError(exception, "알림을 읽음 처리하지 못했습니다")
                                }
                            }
                            openNotification(currentBanner)
                        },
                        onDismiss = { notifications.dismissBanner(currentBanner) },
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
                    notifications.incomingCall?.let { call ->
                        IncomingCallDialog(
                            api, call,
                            onAccept = {
                                notifications.dismissCall(call.callId)
                                voiceCall = VoiceCall(call.roomId, call.callId, call.video)
                            },
                            onDismiss = { notifications.dismissCall(call.callId) },
                            onUnauthorized = ::sessionExpired,
                        )
                    }
                }
            }

            if (deviceSettingsOpen && loggedIn) {
                DeviceSessionsDialog(api, ::sessionExpired) { deviceSettingsOpen = false }
            }
            taskBoardId?.takeIf { loggedIn }?.let { id ->
                TaskFromSourceDialog(api, TodoSource(boardId = id), ::sessionExpired) { taskBoardId = null }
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
                                val visibility = api.setProfileVisibility(isPublic)
                                currentMember = currentMember?.copy(visibility = visibility)
                            } catch (exception: Exception) {
                                visibilityError = exception.requestError("프로필 공개 범위를 바꾸지 못했습니다", ::sessionExpired)
                            } finally {
                                savingVisibility = false
                            }
                        }
                    },
                    audioSettings = {
                        AudioCallSetting(api, ::sessionExpired, callAlerts::requestPermission)
                    },
                    deviceSettings = {
                        TextButton(onClick = { settingsOpen = false; deviceSettingsOpen = true }) { Text("내 로그인 기기") }
                        if (requestPush != null) {
                            TextButton(onClick = requestPush) { Text("채팅·할 일 푸시 알림 허용") }
                        }
                    },
                    onMemos = { settingsOpen = false; navigation.openScreen(Screen.Memos) },
                    onPassword = { settingsOpen = false; features.add(FeatureRoute.Password) },
                    onAdmin = if (currentMember?.role == "ADMIN") ({ settingsOpen = false; features.add(FeatureRoute.Web(EmbeddedPage.ADMIN)) }) else null,
                    onWithdrawal = { settingsOpen = false; confirmingWithdrawal = true },
                    onDismiss = { settingsOpen = false },
                    onLogout = {
                        settingsOpen = false
                        scope.launch {
                            if (devicePushToken != null) withTimeoutOrNull(2_000) {
                                runCatching { api.unregisterPush(pushInstallation) }
                            }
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
