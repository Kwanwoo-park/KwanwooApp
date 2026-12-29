package com.kwanwoo.app

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.kwanwoo.app.core.navigation.FeatureRoute
import com.kwanwoo.app.feature.account.PaymentPage
import com.kwanwoo.app.feature.studio.StudioTab
import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.MobileFeature
import com.kwanwoo.app.core.storage.checkSharedItems
import com.kwanwoo.app.data.RemoteMember
import com.kwanwoo.app.data.MemberSearchHit
import com.kwanwoo.app.data.loadRooftopCount
import com.kwanwoo.app.design.FeatureError
import com.kwanwoo.app.design.FeaturePage
import com.kwanwoo.app.feature.account.AccountScreen
import com.kwanwoo.app.feature.account.TransactionScreen
import com.kwanwoo.app.feature.board.FeedScreen
import com.kwanwoo.app.feature.board.SearchScreen
import com.kwanwoo.app.feature.board.WriteScreen
import com.kwanwoo.app.feature.chat.ChatListScreen
import com.kwanwoo.app.feature.chat.ChatMessageLinks
import com.kwanwoo.app.feature.chat.ChatRoomScreen
import com.kwanwoo.app.feature.chat.VoiceCall
import com.kwanwoo.app.feature.chat.rememberShareLink
import com.kwanwoo.app.feature.hub.HubCard
import com.kwanwoo.app.feature.hub.HubItem
import com.kwanwoo.app.feature.memo.MemoScreen
import com.kwanwoo.app.feature.memo.loadMemo
import com.kwanwoo.app.feature.member.resolveMember
import com.kwanwoo.app.feature.notification.AppNotifications
import com.kwanwoo.app.feature.notification.NotificationScreen
import com.kwanwoo.app.feature.todo.TodoScreen
import com.kwanwoo.app.ui.model.ChatRoom
import com.kwanwoo.app.ui.model.Screen
import com.kwanwoo.app.ui.requestError
import kotlinx.coroutines.launch
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private val fullScreenRoutes = setOf(
    Screen.ChatRoom, Screen.MemberDetail, Screen.PostDetail, Screen.Todos, Screen.Memos, Screen.AccountTransactions,
)

@Composable
internal fun AppState.MainScreen(
    appInForeground: Boolean,
    notifications: AppNotifications,
    bottomBar: @Composable () -> Unit,
) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = { if (navigation.screen !in fullScreenRoutes) bottomBar() },
    ) { padding ->
        when (navigation.screen) {
            Screen.Feed -> Feed(padding)
            Screen.PostDetail -> navigation.postPage?.let { PostDetail(it) }
            Screen.Search -> {
                val viewer = currentMember
                SearchScreen(
                    padding, navigation.search, api, { navigation.openScreen(Screen.Feed) }, boardActions(), ::sessionExpired,
                    onMember = { if (viewer != null) openSearchMember(viewer, it) },
                    openItem = { if (viewer != null) openHubItem(viewer.id, it) },
                )
            }
            Screen.Write -> WriteScreen(
                contentPadding = padding,
                api = api,
                memberId = currentMember?.id ?: 0,
                share = boardShare,
                excerpt = views.memoExcerpt,
                consumeExcerpt = { views.memoExcerpt = null },
                payout = boards.payout,
                selectPayout = { features.add(FeatureRoute.BoardPayment()) },
                clearPayout = { boards.payout = null },
                onShareImported = {
                    boardShare?.finish()
                    boardShare = null
                    checkSharedItems()
                },
                onShelved = if (MobileFeature.STUDIO.key in api.serverFeatures.collectAsState().value) ({
                    navigation.screen = Screen.Feed
                    features.add(FeatureRoute.Studio(StudioTab.POSTS))
                }) else null,
                onPublished = { id ->
                    currentMember?.email?.let(boards::refreshProfile)
                    navigation.screen = Screen.Feed
                    navigation.openPost(id)
                    scope.launch { loadFeed() }
                },
                onUnauthorized = ::sessionExpired,
            )
            Screen.Chats, Screen.ChatRoom -> Row(Modifier.fillMaxSize()) {
                val wide = wideDesktop()
                val inRoom = navigation.screen == Screen.ChatRoom
                if (wide || !inRoom) {
                    Box(if (wide) Modifier.width(326.dp) else Modifier.fillMaxSize()) { RoomList(padding) }
                    if (wide) VerticalDivider()
                }
                if (inRoom) {
                    chats.current?.let { room ->
                        currentMember?.let { owner ->
                            key(room.roomId) { Chat(room, owner, appInForeground) }
                        }
                    }
                } else if (wide) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("대화할 채팅방을 선택하세요", style = MaterialTheme.typography.titleMedium)
                            Button(onClick = { navigation.openScreen(Screen.Search) }) { Text("회원 검색으로 새 대화 시작") }
                        }
                    }
                }
            }
            Screen.Notifications -> NotificationScreen(
                contentPadding = padding,
                api = api,
                liveRevision = notifications.listRevision,
                onUnreadChanged = { scope.launch { notifications.refreshUnread(::sessionExpired) } },
                onOpen = { openNotification(it, notifications) },
                onUnauthorized = ::sessionExpired,
            )
            Screen.Profile -> Profile(padding)
            Screen.MemberDetail -> navigation.memberProfile?.let { Member(it) }
            Screen.Account -> AccountScreen(
                contentPadding = padding,
                accounts = accounts.items,
                isLoading = accounts.loading,
                errorMessage = accounts.error,
                onRetry = { scope.launch { accounts.load() } },
                onBack = navigation::back,
                onOpenHistory = { account -> navigation.openAccountHistory(account.number, account.name) },
                onOpenManagement = { features.add(FeatureRoute.AccountManagement) },
                onPayments = { features.add(FeatureRoute.Payments(PaymentPage.Received)) },
            )
            Screen.AccountTransactions -> navigation.accountHistory?.let { history ->
                TransactionScreen(history.number, history.name, api, onBack = navigation::back, onUnauthorized = ::sessionExpired)
            }
            Screen.Todos -> if (MobileFeature.STUDIO.key in api.serverFeatures.collectAsState().value) {
                Workspace(remember { FeatureRoute.Studio(StudioTab.TASKS) }, navigation::back)
            } else {
                TodoScreen(api, navigation::back, ::openWeekReview, ::sessionExpired, ::openTodoSource)
            }
            Screen.Memos -> {
                val back = navigation::back
                MemberAccess(back) { owner -> MemoScreen(api, owner, back, ::sessionExpired, ::writeFromMemo) }
            }
        }
    }
}

internal fun AppState.writeFromMemo(excerpt: String) {
    views.memoExcerpt = excerpt
    navigation.openScreen(Screen.Write)
}

// Opening an editor with a temporary owner would reset its text as soon as /me returns.
@Composable
internal fun AppState.MemberAccess(onBack: () -> Unit, title: String = "개인 메모", content: @Composable (Long) -> Unit) {
    val owner = currentMember?.id?.takeIf { it > 0 }
    if (owner != null) {
        key(owner) { content(owner) }
        return
    }
    var attempt by remember { mutableIntStateOf(0) }
    var error by remember(attempt) { mutableStateOf<String?>(null) }
    LaunchedEffect(views, attempt) {
        try {
            ensureMember()
        } catch (exception: Exception) {
            error = exception.requestError("회원 정보를 불러오지 못했습니다", ::sessionExpired)
        }
    }
    FeaturePage(title, onBack) {
        if (error == null) LinearProgressIndicator()
        else FeatureError(error) { attempt++ }
    }
}

@Composable
private fun AppState.Feed(padding: PaddingValues) {
    LaunchedEffect(api, boards.revision) {
        if (boards.revision > 0) {
            try {
                boards.rooftopCount = api.loadRooftopCount()
            } catch (exception: Exception) {
                exception.requestError("옥상 접속 인원을 확인하지 못했습니다", ::sessionExpired)
            }
        }
    }
    val owner = currentMember?.id
    val supported = api.serverFeatures.collectAsState().value
    FeedScreen(
        contentPadding = padding,
        listState = boards.listState,
        posts = boards.posts,
        isLoading = boards.loading,
        errorMessage = boards.error,
        appendError = boards.appendError,
        nextPage = boards.nextPage,
        onRefresh = { scope.launch { loadFeed() } },
        onLoadMore = { scope.launch { loadFeed(append = true) } },
        actions = boardActions(),
        onSavedBoards = {
            features.add(if (MobileFeature.ORGANIZER.key in supported) FeatureRoute.Studio(StudioTab.FOLDERS)
                else FeatureRoute.SavedBoards)
        },
        onPurchases = { features.add(FeatureRoute.Purchases()) },
        onSearch = { navigation.openScreen(Screen.Search) },
        rooftopCount = boards.rooftopCount,
        hub = if (owner != null && MobileFeature.HUB.key in supported) ({
            HubCard(api, owner, boards.revision, ::sessionExpired) { item -> openHubItem(owner, item) }
        }) else null,
        onRooftop = ::openRooftop,
    )
}

private suspend fun AppState.openSearchMember(viewer: RemoteMember, hit: MemberSearchHit) {
    val origin = navigation.screen
    val member = api.resolveMember(hit, viewer)
    currentCoroutineContext().ensureActive()
    if (currentMember?.id == viewer.id && features.isEmpty() && navigation.screen == origin) navigation.openMember(member)
}

private suspend fun AppState.openHubItem(owner: Long, item: HubItem) {
    val origin = navigation.screen
    fun stillHere() = currentMember?.id == owner && features.isEmpty() && navigation.screen == origin

    when (item.type) {
        "MEETING", "TASK" -> features.add(FeatureRoute.Studio(StudioTab.ROOMS,
            room = item.id, target = item.type + "/" + item.messageId))
        "VIDEO" -> features.add(FeatureRoute.Videos(item.id.toInt()))
        "BOARD" -> boards.openLinkedPost(item.id.toLong(), ::stillHere)
        "DIARY" -> features.add(FeatureRoute.Diary(item.id.toLong()))
        "MEMBER" -> {
            val id = item.id.toLongOrNull() ?: throw ApiException("현재 볼 수 없는 프로필입니다")
            currentMember?.takeIf { it.id == owner }?.let { openSearchMember(it, MemberSearchHit(id, item.label)) }
        }
        "MEMO" -> {
            val memo = api.loadMemo(item.id.toLong())
            if (stillHere()) features.add(FeatureRoute.SavedMemo(memo))
        }
        "CHAT" -> {
            val room = chats.findJoinedRoom(item.id) ?: throw ApiException("참여 중인 채팅방을 찾을 수 없습니다")
            if (stillHere()) chats.open(room, item.messageId)
        }
        "TODAY", "OVERDUE", "TODO" -> features.add(FeatureRoute.SelectedTodo(item.id.toLong()))
        else -> throw ApiException("앱에서 열 수 없는 기록입니다")
    }
}

@Composable
private fun AppState.RoomList(padding: PaddingValues) {
    ChatListScreen(
        api = api,
        contentPadding = padding,
        rooms = chats.rooms,
        selectedRoomId = chats.current?.roomId.takeIf { navigation.screen == Screen.ChatRoom },
        adminRooms = chats.adminRooms.takeIf { currentMember?.role == "ADMIN" },
        query = chats.adminQuery,
        page = chats.adminPage,
        hasNext = chats.hasMoreRooms,
        onPage = chats::showAdminRooms,
        isLoading = chats.loading || (currentMember == null && chats.error == null),
        errorMessage = chats.error,
        onRefresh = chats::refresh,
        onOpenRoom = chats::open,
        onOpenAdminRoom = { roomId ->
            try {
                chats.openAdmin(roomId)
            } catch (exception: Exception) {
                showError(exception, "채팅방을 열지 못했습니다")
            }
        },
        onRoomAction = { dialogs.roomAction = it },
        preferences = chats.preferences,
        onManage = if (MobileFeature.ORGANIZER.key in api.serverFeatures.collectAsState().value) ({
            openChatSettings()
        }) else null,
    )
}

@Composable
private fun AppState.Chat(room: ChatRoom, owner: RemoteMember, appInForeground: Boolean) {
    val supported = api.serverFeatures.collectAsState().value
    val studio = MobileFeature.STUDIO.key in supported
    ChatRoomScreen(
        room = room,
        onSplit = { features.add(FeatureRoute.Payments(PaymentPage.Bills(room.roomId))) },
        onTeam = if (studio) ({
            features.add(FeatureRoute.Studio(StudioTab.ROOMS, room = room.roomId))
        }) else null,
        onResources = if (studio) ({
            features.add(FeatureRoute.Studio(StudioTab.ROOMS, room = room.roomId, target = "RESOURCES"))
        }) else null,
        links = ChatMessageLinks(
            onWeb = openExternalUrl,
            onOpenBoard = navigation::openPost,
            onRooftop = ::openRooftop,
            onMember = { member -> navigation.openMember(member) },
            onReport = { dialogs.reportTarget = it },
            onFilm = if (studio) ::openVideo else null,
            onReact = if (studio) ({ id ->
                features.add(FeatureRoute.Studio(StudioTab.REACTIONS, room = room.roomId, target = "chat/$id"))
            }) else null,
        ),
        api = api,
        owner = owner,
        appInForeground = appInForeground && (calls.request == null || calls.chatSession != null),
        inCall = calls.chatSession?.start?.roomId == room.roomId,
        startMessageId = chats.sourceMessageId,
        onManage = if (MobileFeature.ORGANIZER.key in supported) ({
            openChatSettings(room.roomId)
        }) else null,
        onBack = ::backFromContent,
        onLeave = { chats.leave(room.roomId) },
        onShare = rememberShareLink(),
        onVoiceCall = { calls.open(VoiceCall(room.roomId)) },
        onJoin = { calls.open(it) },
        onUnauthorized = ::sessionExpired,
        onSuspended = { message ->
            loginError = message
            sessionExpired()
        },
    )
}
