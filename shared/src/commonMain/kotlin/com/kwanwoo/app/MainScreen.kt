package com.kwanwoo.app

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import com.kwanwoo.app.data.EmbeddedPage
import com.kwanwoo.app.data.RemoteMember
import com.kwanwoo.app.data.checkSharedItems
import com.kwanwoo.app.data.loadRooftopCount
import com.kwanwoo.app.ui.AccountScreen
import com.kwanwoo.app.ui.ChatListScreen
import com.kwanwoo.app.ui.ChatRoomScreen
import com.kwanwoo.app.ui.FeedScreen
import com.kwanwoo.app.ui.MemberSearchScreen
import com.kwanwoo.app.ui.MemoScreen
import com.kwanwoo.app.ui.NotificationScreen
import com.kwanwoo.app.ui.TodoScreen
import com.kwanwoo.app.ui.TransactionScreen
import com.kwanwoo.app.ui.VoiceCall
import com.kwanwoo.app.ui.WriteScreen
import com.kwanwoo.app.ui.model.ChatRoom
import com.kwanwoo.app.ui.model.Screen
import com.kwanwoo.app.data.DailyQuote
import com.kwanwoo.app.ui.rememberShareLink
import com.kwanwoo.app.ui.requestError
import kotlinx.coroutines.launch

private val fullScreenRoutes = setOf(
    Screen.ChatRoom, Screen.MemberDetail, Screen.PostDetail, Screen.Todos, Screen.Memos, Screen.AccountTransactions,
)

@Composable
internal fun AppState.MainScreen(
    appInForeground: Boolean,
    notifications: AppNotifications,
    quote: DailyQuote?,
    bottomBar: @Composable () -> Unit,
) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = { if (navigation.screen !in fullScreenRoutes) bottomBar() },
    ) { padding ->
        when (navigation.screen) {
            Screen.Feed -> Feed(padding, quote)
            Screen.PostDetail -> navigation.postPage?.let { PostDetail(it) }
            Screen.Search -> MemberSearchScreen(
                contentPadding = padding,
                onSearch = api::searchMembers,
                onMemberClick = { member -> navigation.openMember(member) },
            )
            Screen.Write -> WriteScreen(
                contentPadding = padding,
                api = api,
                memberId = currentMember?.id ?: 0,
                share = boardShare,
                onShareImported = {
                    boardShare?.finish()
                    boardShare = null
                    checkSharedItems()
                },
                onPublished = { id ->
                    currentMember?.email?.let(boards::refreshProfile)
                    navigation.screen = Screen.Feed
                    navigation.openPost(id)
                    scope.launch { loadFeed() }
                },
                onUnauthorized = ::sessionExpired,
            )
            Screen.Chats -> RoomList(padding)
            Screen.ChatRoom -> chats.current?.let { room ->
                currentMember?.let { owner ->
                    key(room.roomId) { Chat(room, owner, appInForeground) }
                }
            }
            Screen.Notifications -> NotificationScreen(
                contentPadding = padding,
                api = api,
                liveRevision = notifications.listRevision,
                onUnreadChanged = { scope.launch { notifications.refreshUnread(::sessionExpired) } },
                onOpen = ::openNotification,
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
            )
            Screen.AccountTransactions -> navigation.accountHistory?.let { history ->
                TransactionScreen(history.number, history.name, api, onBack = navigation::back, onUnauthorized = ::sessionExpired)
            }
            Screen.Todos -> TodoScreen(api, onBack = { navigation.screen = Screen.Profile }, onWeekReview = ::openWeekReview, onUnauthorized = ::sessionExpired, onOpenSource = ::openTodoSource)
            Screen.Memos -> MemoScreen(api, onBack = { navigation.screen = Screen.Profile }, onUnauthorized = ::sessionExpired)
        }
    }
}

@Composable
private fun AppState.Feed(padding: PaddingValues, dailyQuote: DailyQuote?) {
    LaunchedEffect(api, boards.revision) {
        if (boards.revision > 0) {
            try {
                boards.rooftopCount = api.loadRooftopCount()
            } catch (exception: Exception) {
                exception.requestError("옥상 접속 인원을 확인하지 못했습니다", ::sessionExpired)
            }
        }
    }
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
        onBookReviews = { features.add(FeatureRoute.BookReviews) },
        onSavedBoards = { features.add(FeatureRoute.SavedBoards) },
        onSearch = { features.add(FeatureRoute.BoardSearch()) },
        onGames = { features.add(FeatureRoute.Web(EmbeddedPage.GAMES)) },
        rooftopCount = boards.rooftopCount,
        dailyQuote = dailyQuote,
        openSource = openExternalUrl,
        onRooftop = ::openRooftop,
    )
}

@Composable
private fun AppState.RoomList(padding: PaddingValues) {
    ChatListScreen(
        contentPadding = padding,
        rooms = chats.rooms,
        adminRooms = chats.adminRooms.takeIf { currentMember?.role == "ADMIN" },
        isLoading = chats.loading || (currentMember == null && chats.error == null),
        errorMessage = chats.error,
        onRefresh = { chats.revision++ },
        onOpenRoom = chats::open,
        onOpenAdminRoom = { roomId ->
            try {
                chats.openAdmin(roomId)
            } catch (exception: Exception) {
                showError(exception, "채팅방을 열지 못했습니다")
            }
        },
        onCreateRoom = { dialogs.joinRoomMode = false },
        onJoinRoom = { dialogs.joinRoomMode = true },
    )
}

@Composable
private fun AppState.Chat(room: ChatRoom, owner: RemoteMember, appInForeground: Boolean) {
    ChatRoomScreen(
        room = room,
        api = api,
        email = owner.email,
        memberId = owner.id,
        isAdmin = owner.role == "ADMIN",
        appInForeground = appInForeground && dialogs.voiceCall == null,
        startMessageId = chats.sourceMessageId,
        onBack = navigation::back,
        onLeave = { chats.leave(room) },
        onShare = rememberShareLink(),
        onVoiceCall = { dialogs.voiceCall = VoiceCall(room.roomId) },
        onOpenBoard = navigation::openPost,
        onReport = { dialogs.reportTarget = it },
        onMember = { member -> navigation.openMember(member) },
        onUnauthorized = ::sessionExpired,
        onSuspended = { message ->
            loginError = message
            sessionExpired()
        },
    )
}
