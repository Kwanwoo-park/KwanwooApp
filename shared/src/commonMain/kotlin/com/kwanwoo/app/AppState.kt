package com.kwanwoo.app

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.kwanwoo.app.core.navigation.AppNavigation
import com.kwanwoo.app.core.navigation.FeatureRoute
import com.kwanwoo.app.core.navigation.SavedLocation
import com.kwanwoo.app.core.navigation.saveLocation
import com.kwanwoo.app.core.navigation.studyFeature
import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.secureStudyUrl
import com.kwanwoo.app.core.storage.IncomingShare
import com.kwanwoo.app.data.MobileHost
import com.kwanwoo.app.data.RemoteMember
import com.kwanwoo.app.data.RemoteNotification
import com.kwanwoo.app.data.ThemeMode
import com.kwanwoo.app.data.ThemePreference
import com.kwanwoo.app.data.pushToken
import com.kwanwoo.app.data.unregisterPush
import com.kwanwoo.app.feature.account.AccountListState
import com.kwanwoo.app.feature.account.PaymentPage
import com.kwanwoo.app.feature.auth.VerificationWindow
import com.kwanwoo.app.feature.board.BoardState
import com.kwanwoo.app.feature.chat.ChatListState
import com.kwanwoo.app.feature.chat.RoomAction
import com.kwanwoo.app.feature.member.FollowListType
import com.kwanwoo.app.feature.member.ReportTarget
import com.kwanwoo.app.feature.notification.AppNotifications
import com.kwanwoo.app.feature.notification.NotificationDestination
import com.kwanwoo.app.feature.notification.destination
import com.kwanwoo.app.feature.notification.requiresTarget
import com.kwanwoo.app.feature.studio.StudioTab
import com.kwanwoo.app.ui.model.Screen
import com.kwanwoo.app.ui.requestError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

internal class AppState(
    val host: MobileHost,
    val scope: CoroutineScope,
    val openExternalUrl: (String) -> Unit,
    val pushInstallId: String,
    private val themeStore: ThemePreference,
    pendingRooftop: MutableState<Boolean>,
    private var pendingLocation: String? = null,
) {
    val api = host.api.also { it.loginInstallId = pushInstallId }
    var adminTicket by mutableStateOf<com.kwanwoo.app.data.AdminChallenge?>(null)
    val calls get() = host.calls
    val navigation = AppNavigation()
    val features get() = navigation.features
    val snackbar = SnackbarHostState()
    var themeMode by mutableStateOf(themeStore.load())
        private set
    var loggedIn by mutableStateOf(host.tokens.hasSession())
        private set
    var currentMember by mutableStateOf<RemoteMember?>(null)
        private set
    private val loginWaits = mutableStateMapOf<String, VerificationWindow>()
    fun loginWait(email: String) = loginWaits[email.trim().lowercase()]
    fun clearExpiredLoginWaits() {
        loginWaits.filterValues { it.remaining() == 0L }.keys.forEach { loginWaits.remove(it) }
    }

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
        var memoExcerpt by mutableStateOf<String?>(null)
        val memberLock = Mutex()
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
        api.paymentPrompt.value?.answer?.complete(null)
        calls.end()
        backgroundLock()
        // Cancel member actions before replacing their caches and pending dialogs.
        scope.coroutineContext.cancelChildren()
        openingNotifications.clear()
        pendingLocation = null
        navigation.clearSession()
        currentMember = null
        boardShare = null
        views = MemberViews()
    }

    fun logout() {
        calls.end()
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
        api.offline?.select(member.id)
        boards.selectProfile(member.email)
    }

    fun saveLocation(): String? {
        if (!loggedIn) return null
        val owner = currentMember?.id ?: return pendingLocation
        return navigation.saveLocation(owner, chats.current?.roomId)
    }

    suspend fun restoreLocation() {
        val owner = currentMember?.id ?: return
        val raw = pendingLocation ?: return
        pendingLocation = null
        val point = SavedLocation.decode(raw, owner) ?: return
        fun canRestore() = loggedIn && currentMember?.id == owner && navigation.screen == Screen.Feed &&
            features.isEmpty() && navigation.postSheet == null && !dialogs.settingsOpen && notificationSequence == 0L
        if (!canRestore()) return

        if (point.room != null && point.tab == Screen.Chats) {
            val room = try {
                chats.findJoinedRoom(point.room)
            } catch (exception: Exception) {
                if (!canRestore()) return
                navigation.openScreen(Screen.Chats)
                showError(exception, "이전 채팅방을 불러오지 못했습니다")
                return
            }
            if (!canRestore()) return
            navigation.openScreen(Screen.Chats)
            if (room != null) chats.open(room) else message("이전 채팅방에 참여하고 있지 않습니다")
        } else {
            navigation.openScreen(point.tab)
            val id = point.post
            if (id != null && id > 0) {
                navigation.openPost(id)
                if (point.comments) boards.openComments(id, point.comment, point.reply)
            }
        }
        point.feature()?.let(features::add)
    }

    suspend fun ensureMember() {
        val session = views
        session.memberLock.withLock {
            fun checkSession() {
                if (!loggedIn || views !== session) throw CancellationException("Session changed")
            }
            checkSession()
            if ((currentMember?.id ?: 0) > 0) return
            val member = api.me()
            checkSession()
            if ((currentMember?.id ?: 0) > 0) return
            if (member.id <= 0) throw ApiException("로그인한 회원을 확인하지 못했습니다")
            setMember(member)
        }
    }

    suspend fun loadFeed(append: Boolean = false) {
        boards.loadFeed(append, ::ensureMember)
    }

    fun message(text: String) {
        scope.launch { snackbar.showSnackbar(text) }
    }

    fun openFocus() {
        features.add(FeatureRoute.Studio(StudioTab.FOCUS))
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

    suspend fun signIn(errorFallback: String, email: String? = null, authenticate: suspend () -> RemoteMember) {
        if (loginLoading) return
        clearExpiredLoginWaits()
        if (email != null && loginWait(email) != null) return
        loginLoading = true
        loginError = null
        try {
            val member = authenticate()
            loginWaits.clear()
            adminTicket = null
            host.selectMember(member.id)
            setMember(member)
            navigation.afterLogin(rooftopLogin)
            rooftopLogin = false
            loggedIn = true
        } catch (pending: com.kwanwoo.app.data.AdminCodeRequired) {
            adminTicket = pending.ticket
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (exception: Exception) {
            val retry = (exception as? ApiException)?.takeIf { it.statusCode == 429 }?.retryAfterSeconds ?: 0
            if (email != null && retry > 0) {
                loginWaits[email.trim().lowercase()] = VerificationWindow(retry.toLong(), Int.MAX_VALUE.toLong())
            } else {
                loginError = exception.message ?: errorFallback
            }
        } finally {
            loginLoading = false
        }
    }

    fun openVideo(id: Long, seconds: Int) {
        features.add(FeatureRoute.Videos(id.toInt(), seconds))
    }

    fun openRooftop() {
        if (loggedIn) features.add(FeatureRoute.Roof())
        else {
            navigation.closeFeature()
            rooftopLogin = true
        }
    }

    fun openTodoSource(source: String) {
        studyFeature(source, currentMember?.role == "ADMIN")?.let { features.add(it); return }
        val url = secureStudyUrl(source) ?: return
        val origin = features.lastOrNull()
        val owner = views
        val screen = navigation.screen
        fun stillHere() = loggedIn && views === owner && navigation.screen == screen && features.lastOrNull() === origin
        when (url.encodedPath) {
            "/board/view" -> url.parameters["id"]?.toLongOrNull()?.takeIf { it > 0 }?.let { id ->
                if (origin !is FeatureRoute.Studio && origin !is FeatureRoute.Admin) navigation.closeFeature()
                navigation.openPost(id)
            }
            "/chat/chatRoom" -> scope.launch {
                val roomId = url.parameters["roomId"] ?: return@launch
                try {
                    if (!stillHere()) return@launch
                    val room = chats.findJoinedRoom(roomId)
                    if (!stillHere()) return@launch
                    if (room == null) snackbar.showSnackbar("원문 채팅방을 열 수 없습니다")
                    else {
                        if (origin !is FeatureRoute.Studio) navigation.closeFeature()
                        chats.open(room, url.parameters["messageId"])
                    }
                } catch (exception: Exception) {
                    if (stillHere()) showError(exception, "원문 채팅방을 열 수 없습니다")
                }
            }
        }
    }

    // Notification taps may outlive the list composable while the destination opens.
    private val openingNotifications = mutableSetOf<Long>()
    private var notificationSequence = 0L

    fun openNotification(notification: RemoteNotification, notifications: AppNotifications): Job? {
        if (!loggedIn || !openingNotifications.add(notification.id)) return null
        val sequence = ++notificationSequence
        val owner = views
        val screen = navigation.screen
        val feature = features.lastOrNull()
        val page = navigation.postPage
        val room = chats.current
        fun stillHere() = loggedIn && views === owner && sequence == notificationSequence &&
            navigation.screen == screen && features.lastOrNull() === feature &&
            navigation.postPage === page && chats.current === room
        return scope.launch {
            try {
                if (!stillHere() || !navigateToNotification(notification, ::stillHere)) return@launch
                if (notification.readStatus == "UNREAD") notifications.markOpened(notification.id, ::sessionExpired)
            } catch (exception: Exception) {
                showError(exception, "알림을 처리하지 못했습니다")
            } finally {
                openingNotifications.remove(notification.id)
            }
        }
    }

    private suspend fun navigateToNotification(
        notification: RemoteNotification, stillHere: () -> Boolean,
    ): Boolean {
        val destination = notification.destination()
        if (destination == null) {
            if (!notification.requiresTarget) return true
            message("알림에 연결된 항목을 확인할 수 없습니다")
            return false
        }
        ensureMember()
        if (!stillHere()) return false
        when (destination) {
            NotificationDestination.Followers -> {
                val member = currentMember ?: return false
                features.add(FeatureRoute.Follow(member, FollowListType.FOLLOWERS))
            }
            is NotificationDestination.Todo -> features.add(FeatureRoute.SelectedTodo(destination.id))
            is NotificationDestination.TemplateOrders -> features.add(FeatureRoute.Studio(StudioTab.STORE,
                target = if (destination.sales) "sales" else "purchases"))
            is NotificationDestination.Challenge -> features.add(FeatureRoute.Studio(StudioTab.CHALLENGES,target=destination.key))
            NotificationDestination.TodoReminder -> features.add(FeatureRoute.TodoReminder)
            is NotificationDestination.Post -> {
                if (!boards.openLinkedPost(destination.id, stillHere)) return false
                if (destination.showComments) boards.openComments(destination.id, destination.commentId, destination.replyId)
            }
            is NotificationDestination.Collaboration -> features.add(
                FeatureRoute.Studio(StudioTab.ROOMS, room = destination.room, target = destination.target)
            )
            is NotificationDestination.Chat -> {
                val room = chats.findJoinedRoom(destination.roomId)
                if (!stillHere()) return false
                if (room == null) {
                    message("참여 중인 채팅방을 찾을 수 없습니다")
                    return false
                }
                chats.open(room, destination.messageId)
            }
            is NotificationDestination.Support -> features.add(
                FeatureRoute.Payments(if (destination.received) PaymentPage.Received else PaymentPage.Sent)
            )
            is NotificationDestination.SplitBill -> features.add(FeatureRoute.Payments(PaymentPage.Bill(destination.id)))
            is NotificationDestination.Account -> {
                val account = api.loadAccounts().list.firstOrNull { it.account == destination.number }
                if (!stillHere()) return false
                if (account == null) {
                    message("알림에 연결된 계좌를 찾을 수 없습니다")
                    return false
                }
                navigation.openAccountHistory(account.account, account.name)
            }
            is NotificationDestination.Admin -> {
                if (currentMember?.role != "ADMIN") return false
                features.add(FeatureRoute.Admin(destination.path))
            }
        }
        return true
    }
}

internal class AppDialogs {
    var roomAction by mutableStateOf<RoomAction?>(null)
    var reportTarget by mutableStateOf<ReportTarget?>(null)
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
