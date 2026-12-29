package com.kwanwoo.app

import androidx.compose.foundation.background
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.kwanwoo.app.core.navigation.FeatureRoute
import com.kwanwoo.app.data.studio
import com.kwanwoo.app.feature.account.PaymentPage
import com.kwanwoo.app.core.navigation.PostSheet
import com.kwanwoo.app.core.navigation.guestAccessible
import com.kwanwoo.app.core.network.MobileFeature
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.oauthCallbacks
import com.kwanwoo.app.data.rememberMobileHost
import com.kwanwoo.app.data.rememberPushInstallId
import com.kwanwoo.app.data.rememberPushPermission
import com.kwanwoo.app.data.rememberThemeStore
import com.kwanwoo.app.data.rememberUrlOpener
import com.kwanwoo.app.design.BottomNavigation
import com.kwanwoo.app.design.MobileDestination
import com.kwanwoo.app.design.KwanwooTheme
import com.kwanwoo.app.feature.auth.LoginScreen
import com.kwanwoo.app.feature.board.BoardActions
import com.kwanwoo.app.feature.chat.rememberCallAlerts
import com.kwanwoo.app.feature.member.ReportTarget
import com.kwanwoo.app.feature.member.ReportTargetType
import com.kwanwoo.app.feature.chat.CompactCall
import com.kwanwoo.app.feature.chat.CallChatBar
import com.kwanwoo.app.feature.notification.AppNotifications
import com.kwanwoo.app.feature.notification.rememberNotifications
import com.kwanwoo.app.feature.studio.MaintenanceNotice
import com.kwanwoo.app.feature.studio.StudioTab
import com.kwanwoo.app.ui.SystemBackHandler
import com.kwanwoo.app.ui.model.Screen
import com.kwanwoo.app.ui.model.toAuthor
import kotlinx.coroutines.launch

internal val LocalDesktop = staticCompositionLocalOf { false }

@Composable
internal fun wideDesktop(): Boolean = LocalDesktop.current &&
    LocalWindowInfo.current.containerSize.width >= with(LocalDensity.current) { 980.dp.roundToPx() }

@Composable
fun App(onThemeChanged: (Boolean) -> Unit = {}) {
    val host = rememberMobileHost()
    val scope = rememberCoroutineScope()
    val opener = rememberUrlOpener()
    val theme = rememberThemeStore()
    val installId = rememberPushInstallId()
    val rooftop = rememberSaveable { mutableStateOf(false) }
    fun newState(location: String? = null) = AppState(host, scope, opener, installId, theme, rooftop, location)
    val app = rememberSaveable(
        host, scope, opener, theme, installId,
        saver = Saver<AppState, String>(save = { it.saveLocation() }, restore = { newState(it) }),
    ) { newState() }
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    val foreground = lifecycle.isAtLeast(Lifecycle.State.STARTED)
    LaunchedEffect(app) {
        oauthCallbacks.collect { if (!app.loggedIn && !app.loginLoading) app.finishOAuth(it.code) }
    }
    val dark = app.themeMode.isDark(isSystemInDarkTheme())
    LaunchedEffect(dark) { onThemeChanged(dark) }
    key(app.views) {
        app.Session(foreground, dark)
    }
}

@Composable
private fun AppState.Session(foreground: Boolean, dark: Boolean) {
    LaunchedEffect(calls.expired) { if (calls.expired) sessionExpired() }
    val activeCall = calls.session
    // Observe the lock while the platform has paused drawing and recomposition.
    LaunchedEffect(calls) {
        snapshotFlow { calls.session to requiresUnlock() }.collect { (session, locked) ->
            session?.privacyChanged(locked)
        }
    }
    val callAlerts = rememberCallAlerts()
    val requestPush = rememberPushPermission()
    val notifications = rememberNotifications(
        api, loggedIn, foreground, calls.request != null, callAlerts, ::sessionExpired,
    )
    SessionEffects(notifications)
    ShareEffects(foreground)
    PushEffects(foreground, notifications)

    KwanwooTheme(darkTheme = dark) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            if (calls.pictureInPicture) {
                CompactCall(activeCall, visible = loggedIn && !requiresUnlock())
            } else PrivacyGate(foreground) {
                val chatCall = calls.chatSession
                Column(Modifier.fillMaxSize().then(if (chatCall != null) Modifier.statusBarsPadding() else Modifier)) {
                    if (chatCall != null) CallChatBar(chatCall, calls::showCall, calls::end)
                    if (loggedIn) MaintenanceNotice(api, foreground, currentMember?.id, ::sessionExpired)
                    Box(Modifier.weight(1f)) { Content(foreground, notifications) }
                }
                if (loggedIn) {
                    MemberDialogs()
                    CallOverlay(foreground, notifications)
                    Banner(foreground, notifications, Modifier.align(Alignment.TopCenter))
                    if (dialogs.settingsOpen) Settings(callAlerts, requestPush)
                    PaymentApprovalDialog()
                }
            }
        }
    }
}

@Composable
private fun AppState.PaymentApprovalDialog() {
    val pending by api.paymentPrompt.collectAsState()
    val prompt = pending ?: return
    val code = remember(prompt) { mutableStateOf("") }
    fun finish(answer: String?) {
        code.value = ""
        prompt.answer.complete(answer)
    }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { finish(null) },
        title = { androidx.compose.material3.Text("거래 승인") },
        text = {
            Column {
                androidx.compose.material3.Text(prompt.message)
                androidx.compose.material3.OutlinedTextField(
                    value = code.value,
                    onValueChange = { text -> code.value = text.filter { it in '0'..'9' }.take(6) },
                    label = { androidx.compose.material3.Text("이메일 승인번호 6자리") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                )
            }
        },
        confirmButton = {
            androidx.compose.material3.TextButton(enabled = code.value.length == 6, onClick = { finish(code.value) }) {
                androidx.compose.material3.Text("승인")
            }
        },
        dismissButton = {
            androidx.compose.material3.TextButton(onClick = { finish(null) }) { androidx.compose.material3.Text("취소") }
        },
    )
}

@Composable
private fun AppState.Content(appInForeground: Boolean, notifications: AppNotifications) {
    val feature = features.lastOrNull()
    val wide = loggedIn && feature == null && wideDesktop()
    val bottomBar: @Composable () -> Unit = { if (!wide) NavigationBar(notifications.unreadCount) }
    if (loggedIn && feature == null && navigation.backScreen != null && !dialogs.settingsOpen && navigation.postSheet == null) {
        SystemBackHandler(onBack = ::backFromContent)
    }
    val chat = navigation.screen == Screen.Chats || navigation.screen == Screen.ChatRoom
    val bounded = LocalDesktop.current && (loggedIn || feature != null) && !(wide && chat)
    Row(Modifier.fillMaxSize()) {
        if (wide) NavigationBar(notifications.unreadCount, sidebar = true)
        Box(Modifier.weight(1f), contentAlignment = Alignment.TopCenter) {
            Box(if (bounded) Modifier.widthIn(max = 760.dp).fillMaxSize() else Modifier.fillMaxSize()) {
                when {
                    feature != null && (loggedIn || feature.guestAccessible()) -> key(feature) {
                        FeatureContent(feature, appInForeground)
                    }
                    !loggedIn -> Login()
                    else -> MainScreen(appInForeground, notifications, bottomBar)
                }
            }
        }
    }
}

internal fun AppState.backFromContent() {
    val roomId = calls.chatSession?.start?.roomId
    if (roomId != null && navigation.screen == Screen.ChatRoom && chats.current?.roomId == roomId) {
        calls.showCall()
    } else navigation.back()
}

@Composable
private fun AppState.NavigationBar(unread: Int, sidebar: Boolean = false) {
    val supported by api.serverFeatures.collectAsState()
    val shortcuts = MobileDestination.shortcuts(
        videos = MobileFeature.RECOMMENDED_VIDEO.key in supported,
        studio = MobileFeature.STUDIO.key in supported || MobileFeature.ORGANIZER.key in supported,
    )
    val records = MobileDestination.records(currentMember != null, MobileFeature.STUDIO.key in supported)
    BottomNavigation(navigation.screen, unread, shortcuts, records, currentMember?.name.orEmpty(), currentMember?.profile, sidebar) { item ->
        when (item) {
            MobileDestination.SETTINGS -> { dialogs.visibilityError = null; dialogs.settingsOpen = true }
            MobileDestination.VIDEOS -> features.add(FeatureRoute.Videos())
            MobileDestination.ALLEY -> openExternalUrl(KwanwooApi.BASE_URL + "/alley")
            MobileDestination.STUDIO -> features.add(FeatureRoute.Studio())
            MobileDestination.DIARY -> features.add(FeatureRoute.Diary())
            MobileDestination.WEEKLY -> openWeekReview()
            MobileDestination.MONTHLY -> features.add(FeatureRoute.Studio(StudioTab.MONTH, review = true))
            else -> item.screen?.let(navigation::openScreen)
        }
    }
}

internal fun AppState.boardActions() = BoardActions(
    onBlockLink = ::openTodoSource,
    api = api,
    onPurchase = { features.add(FeatureRoute.BoardPayment(it)) },
    onSupport = { features.add(FeatureRoute.Payments(PaymentPage.Send(it.authorId, it.id))) },
    viewerEmail = currentMember?.email,
    onLikeChange = boards::setLiked,
    onBookmark = boards::toggleBookmark,
    onReact = if (MobileFeature.STUDIO.key in api.serverFeatures.value && currentMember != null) {
        { id, emoji -> boards.setReaction(id, emoji) }
    } else null,
    onMute = { author ->
        scope.launch {
            try {
                api.studio("/mute/$author?mute=true", "PUT")
                loadFeed()
            } catch (error: Exception) {
                showError(error, "작성자를 숨기지 못했습니다")
            }
        }
    },
    onUnauthorized = ::sessionExpired,
    onSaveTask = { dialogs.taskBoardId = it },
    onShare = { dialogs.shareBoardId = it },
    onComments = { boards.openComments(it) },
    onLikes = { navigation.openPostSheet(PostSheet.Favorites(it)) },
    onOpen = navigation::openPost,
    onAuthorClick = { post -> navigation.openMember(post.toAuthor()) },
    onReport = { post -> dialogs.reportTarget = ReportTarget(ReportTargetType.BOARD, post.id.toString(), if (post.price > 0) post.preview else post.content) },
)

@Composable
private fun AppState.Login() {
    adminTicket?.let { ticket ->
        val input = remember(ticket) { mutableStateOf("") }
        val primary = ticket.emailSent || ticket.authenticator
        val recover = remember(ticket) { mutableStateOf(!primary) }
        val cancel = { if (!loginLoading) { adminTicket = null; loginError = null } }
        val code = input.value.replace("-", "").replace(" ", "")
        val valid = if (recover.value) code.matches(Regex("[a-fA-F0-9]{32}")) else code.matches(Regex("[0-9]{6}"))
        androidx.compose.material3.AlertDialog(
            onDismissRequest = cancel,
            title = { androidx.compose.material3.Text(if (recover.value) "관리자 계정 복구" else if (ticket.authenticator) "관리자 인증 앱 확인" else "관리자 이메일 인증") },
            text = {
                Column {
                    if (!primary) androidx.compose.material3.Text("인증 메일을 보낼 수 없습니다.")
                    androidx.compose.material3.OutlinedTextField(
                        value = input.value,
                        onValueChange = { value ->
                            input.value = if (recover.value) value.take(64) else value.filter { it in '0'..'9' }.take(6)
                            loginError = null
                        },
                        label = { androidx.compose.material3.Text(if (recover.value) "일회용 복구 코드 32자" else "인증번호 6자리") },
                        keyboardOptions = KeyboardOptions(keyboardType = if (recover.value) KeyboardType.Password else KeyboardType.Number),
                        visualTransformation = if (recover.value) PasswordVisualTransformation() else VisualTransformation.None,
                        supportingText = {
                            androidx.compose.material3.Text(loginError ?: if (recover.value)
                                "5분 안에 코드 하나를 입력하세요. 성공하면 기존 로그인이 모두 종료됩니다."
                            else if (ticket.authenticator) "인증 앱에서 Kwanwoo Study의 현재 번호를 입력해 주세요."
                            else "가입 이메일로 보낸 코드를 5분 안에 입력해 주세요.")
                        },
                        isError = loginError != null, enabled = !loginLoading, singleLine = true,
                    )
                    if (primary && ticket.recoveryAvailable) {
                        androidx.compose.material3.TextButton(enabled = !loginLoading, onClick = {
                            input.value = ""
                            loginError = null
                            recover.value = !recover.value
                        }) { androidx.compose.material3.Text(if (!recover.value) "복구 코드 사용" else if (ticket.authenticator) "인증 앱 사용" else "이메일 인증번호 사용") }
                    }
                }
            },
            confirmButton = {
                androidx.compose.material3.Button(
                    enabled = valid && !loginLoading,
                    onClick = {
                        input.value = ""
                        scope.launch { signIn("코드를 확인해 주세요.") { api.verifyAdmin(ticket.challenge, code) } }
                    },
                ) { androidx.compose.material3.Text(if (recover.value) "복구하고 로그인" else "인증하기") }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = cancel, enabled = !loginLoading) {
                    androidx.compose.material3.Text("다시 로그인")
                }
            },
        )
        return
    }
    LoginScreen(
        isLoading = loginLoading,
        errorMessage = loginError,
        waitFor = ::loginWait,
        onWaitExpired = ::clearExpiredLoginWaits,
        onEmailChange = { loginError = null },
        rooftopLogin = rooftopLogin,
        onRooftopLogin = { rooftopLogin = it },
        onLogin = { email, password ->
            scope.launch {
                signIn("로그인에 실패했습니다", email) { api.login(email, password) }
            }
        },
        onOAuthLogin = { provider ->
            loginError = null
            openExternalUrl(api.oauthStartUrl(provider))
        },
        onRegister = { features.add(FeatureRoute.Register) },
        onRecoverAccount = { features.add(FeatureRoute.Recover) },
        onAppeal = { features.add(FeatureRoute.Appeal) },
        onDemo = { features.add(FeatureRoute.Demo) },
    )
}
