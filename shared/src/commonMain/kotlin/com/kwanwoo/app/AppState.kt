package com.kwanwoo.app

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.kwanwoo.app.data.EmbeddedPage
import com.kwanwoo.app.data.FollowListType
import com.kwanwoo.app.data.IncomingShare
import com.kwanwoo.app.data.MobileHost
import com.kwanwoo.app.data.RemoteMember
import com.kwanwoo.app.data.RemoteNotification
import com.kwanwoo.app.data.ReportTarget
import com.kwanwoo.app.data.ThemeMode
import com.kwanwoo.app.data.ThemePreference
import com.kwanwoo.app.data.markNotificationRead
import com.kwanwoo.app.data.pushToken
import com.kwanwoo.app.data.secureStudyUrl
import com.kwanwoo.app.data.unregisterPush
import com.kwanwoo.app.ui.VoiceCall
import com.kwanwoo.app.ui.requestError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal class AppState(
    val host: MobileHost,
    val scope: CoroutineScope,
    val openExternalUrl: (String) -> Unit,
    val pushInstallId: String,
    private val themeStore: ThemePreference,
    pendingRooftop: MutableState<Boolean>,
) {
    val api = host.api
    val navigation = AppNavigation()
    val features get() = navigation.features
    val snackbar = SnackbarHostState()
    var themeMode by mutableStateOf(themeStore.load())
        private set
    var loggedIn by mutableStateOf(host.tokens.hasSession())
        private set
    var currentMember by mutableStateOf<RemoteMember?>(null)
        private set
    var loginLoading by mutableStateOf(false)
        private set
    var loginError by mutableStateOf<String?>(null)
    var rooftopLogin by pendingRooftop

    var boardShare by mutableStateOf<IncomingShare?>(null)
    var views by mutableStateOf(MemberViews())
        private set
    val boards get() = views.boards
    val accounts get() = views.accounts
    val chats get() = views.chats
    val dialogs get() = views.dialogs

    inner class MemberViews {
        val boards = BoardState(api, navigation, scope, ::sessionExpired, ::showError)
        val accounts = AccountListState(api, ::sessionExpired)
        val chats = ChatListState(api, navigation, ::sessionExpired)
        val dialogs = AppDialogs()
    }

    fun changeTheme(mode: ThemeMode) {
        themeStore.save(mode)
        themeMode = mode
    }

    fun sessionExpired() {
        if (!loggedIn) return
        loggedIn = false
        clearMember()
    }

    private fun clearMember() {
        // Cancel member actions before replacing their caches and pending dialogs.
        scope.coroutineContext.cancelChildren()
        navigation.clearSession()
        currentMember = null
        boardShare = null
        views = MemberViews()
    }

    fun logout() {
        dialogs.settingsOpen = false
        scope.launch {
            if (pushToken.value != null) withTimeoutOrNull(2_000) {
                runCatching { api.unregisterPush(pushInstallId) }
            }
            runCatching { api.logout() }
            sessionExpired()
        }
    }

    fun setMember(member: RemoteMember) {
        val previous = currentMember
        if (previous != null && previous.id != member.id) clearMember()
        if (previous?.role == "ADMIN" && member.role != "ADMIN") chats.clearAdminRooms()
        currentMember = member
        boards.selectProfile(member.email)
    }

    suspend fun loadFeed(append: Boolean = false) {
        boards.loadFeed(append) {
            if (currentMember == null) setMember(api.me())
        }
    }

    fun message(text: String) {
        scope.launch { snackbar.showSnackbar(text) }
    }

    fun openWeekReview() {
        features.add(FeatureRoute.Week())
    }

    fun showError(exception: Exception, fallback: String) {
        message(exception.requestError(fallback, ::sessionExpired))
    }

    suspend fun finishOAuth(code: String?) {
        if (code == null) {
            loginError = "소셜 로그인을 완료하지 못했습니다. 다시 시도해주세요."
            loginLoading = false
            return
        }
        signIn("소셜 로그인에 실패했습니다") { api.exchangeOAuthCode(code) }
    }

    suspend fun signIn(errorFallback: String, authenticate: suspend () -> RemoteMember) {
        loginLoading = true
        loginError = null
        try {
            val member = authenticate()
            host.selectMember(member.id)
            setMember(member)
            navigation.afterLogin(rooftopLogin)
            rooftopLogin = false
            loggedIn = true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (exception: Exception) {
            loginError = exception.message ?: errorFallback
        } finally {
            loginLoading = false
        }
    }

    fun openRooftop() {
        if (loggedIn) features.add(FeatureRoute.Web(EmbeddedPage.ROOFTOP))
        else {
            navigation.closeFeature()
            rooftopLogin = true
        }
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
                    val room = chats.findJoinedRoom(roomId)
                    if (room == null) snackbar.showSnackbar("원문 채팅방을 열 수 없습니다")
                    else {
                        navigation.closeFeature()
                        chats.open(room, url.parameters["messageId"])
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
                if (destination.showComments) boards.openComments(destination.id, destination.commentId, destination.replyId)
            }
            is NotificationDestination.Chat -> scope.launch {
                try {
                    val room = chats.findJoinedRoom(destination.roomId)
                    if (!loggedIn) return@launch
                    if (room != null) chats.open(room)
                    else snackbar.showSnackbar("참여 중인 채팅방을 찾을 수 없습니다")
                } catch (exception: Exception) {
                    showError(exception, "알림의 채팅방을 열지 못했습니다")
                }
            }
            is NotificationDestination.Account -> {
                val accountName = accounts.items.firstOrNull { it.number == destination.number }?.name
                navigation.openAccountHistory(destination.number, accountName)
            }
            is NotificationDestination.Admin -> {
                if (currentMember?.role == "ADMIN") features.add(FeatureRoute.Web(EmbeddedPage.ADMIN, destination.path))
            }
            null -> Unit
        }
    }

    fun markRead(notification: RemoteNotification, notifications: AppNotifications) {
        scope.launch {
            try {
                if (notification.readStatus == "UNREAD") api.markNotificationRead(notification.id)
                notifications.refreshUnread(::sessionExpired)
            } catch (exception: Exception) {
                showError(exception, "알림을 읽음 처리하지 못했습니다")
            }
        }
    }
}

internal class AppDialogs {
    var joinRoomMode by mutableStateOf<Boolean?>(null)
    var reportTarget by mutableStateOf<ReportTarget?>(null)
    var voiceCall by mutableStateOf<VoiceCall?>(null)
    var photoEditorOpen by mutableStateOf(false)
    var withdrawDialogOpen by mutableStateOf(false)
    var settingsOpen by mutableStateOf(false)
    var deviceListOpen by mutableStateOf(false)
    var taskBoardId by mutableStateOf<Long?>(null)
    var shareBoardId by mutableStateOf<Long?>(null)
    var loadingVisibility by mutableStateOf(false)
    var savingVisibility by mutableStateOf(false)
    var visibilityError by mutableStateOf<String?>(null)
}
