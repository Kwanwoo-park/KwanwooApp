package com.kwanwoo.app

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.kwanwoo.app.core.navigation.FeatureRoute
import com.kwanwoo.app.core.navigation.PostSheet
import com.kwanwoo.app.core.navigation.guestAccessible
import com.kwanwoo.app.core.network.MobileFeature
import com.kwanwoo.app.data.oauthCallbacks
import com.kwanwoo.app.data.rememberMobileHost
import com.kwanwoo.app.data.rememberPushInstallId
import com.kwanwoo.app.data.rememberPushPermission
import com.kwanwoo.app.data.rememberThemeStore
import com.kwanwoo.app.data.rememberUrlOpener
import com.kwanwoo.app.design.BottomNavigation
import com.kwanwoo.app.design.KwanwooTheme
import com.kwanwoo.app.feature.auth.LoginScreen
import com.kwanwoo.app.feature.board.BoardActions
import com.kwanwoo.app.feature.chat.rememberCallAlerts
import com.kwanwoo.app.feature.member.ReportTarget
import com.kwanwoo.app.feature.member.ReportTargetType
import com.kwanwoo.app.feature.chat.CompactCall
import com.kwanwoo.app.feature.notification.AppNotifications
import com.kwanwoo.app.feature.notification.rememberNotifications
import com.kwanwoo.app.feature.studio.MaintenanceNotice
import com.kwanwoo.app.feature.studio.StudioTab
import com.kwanwoo.app.ui.SystemBackHandler
import com.kwanwoo.app.ui.model.Screen
import com.kwanwoo.app.ui.model.toAuthor
import com.kwanwoo.app.ui.rememberDailyQuote
import kotlinx.coroutines.launch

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
        oauthCallbacks.collect { app.finishOAuth(it.code) }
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
                Column(Modifier.fillMaxSize()) {
                    if (loggedIn) MaintenanceNotice(api, foreground, currentMember?.id, ::sessionExpired)
                    Box(Modifier.weight(1f)) { Content(foreground, notifications) }
                }
                if (loggedIn) {
                    MemberDialogs()
                    CallOverlay(foreground, notifications)
                    Banner(foreground, notifications, Modifier.align(Alignment.TopCenter))
                    if (dialogs.settingsOpen) Settings(callAlerts, requestPush)
                }
            }
        }
    }
}

@Composable
private fun AppState.Content(appInForeground: Boolean, notifications: AppNotifications) {
    val feature = features.lastOrNull()
    val feedVisible = loggedIn && feature == null && navigation.screen == Screen.Feed && boards.revision > 0
    val quote = rememberDailyQuote(api, feedVisible && appInForeground, boards.revision)
    val bottomBar: @Composable () -> Unit = { NavigationBar(notifications.unreadCount) }
    if (loggedIn && feature == null && navigation.backScreen != null && !dialogs.settingsOpen && navigation.postSheet == null) {
        SystemBackHandler(onBack = navigation::back)
    }
    when {
        feature != null && (loggedIn || feature.guestAccessible()) -> key(feature) {
            FeatureContent(feature, appInForeground, bottomBar)
        }
        !loggedIn -> Login()
        else -> MainScreen(appInForeground, notifications, quote, bottomBar)
    }
}

@Composable
private fun AppState.NavigationBar(unread: Int) {
    BottomNavigation(
        current = navigation.screen,
        unreadNotifications = unread,
        onNavigate = navigation::openScreen,
        onSettings = { dialogs.visibilityError = null; dialogs.settingsOpen = true },
        onRecommendation = if (MobileFeature.RECOMMENDED_VIDEO.key in api.serverFeatures.collectAsState().value) ({
            features.add(FeatureRoute.Videos())
        }) else null,
        profileName = currentMember?.name.orEmpty(),
        profileUrl = currentMember?.profile,
    )
}

internal fun AppState.boardActions() = BoardActions(
    viewerEmail = currentMember?.email,
    onLikeChange = boards::setLiked,
    onBookmark = boards::toggleBookmark,
    onReact = if (MobileFeature.STUDIO.key in api.serverFeatures.value && currentMember != null) ({ post ->
        features.add(FeatureRoute.Studio(StudioTab.REACTIONS, target = "board/${post.id}",
            author = if (post.memberEmail == currentMember?.email) 0 else post.authorId))
    }) else null,
    onSaveTask = { dialogs.taskBoardId = it },
    onShare = { dialogs.shareBoardId = it },
    onComments = { boards.openComments(it) },
    onLikes = { navigation.openPostSheet(PostSheet.Favorites(it)) },
    onOpen = navigation::openPost,
    onAuthorClick = { post -> navigation.openMember(post.toAuthor()) },
    onReport = { post -> dialogs.reportTarget = ReportTarget(ReportTargetType.BOARD, post.id.toString(), post.content) },
)

@Composable
private fun AppState.Login() {
    LoginScreen(
        isLoading = loginLoading,
        errorMessage = loginError,
        rooftopLogin = rooftopLogin,
        onRooftopLogin = { rooftopLogin = it },
        onLogin = { email, password ->
            scope.launch {
                signIn("로그인에 실패했습니다") { api.login(email, password) }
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
        onPortfolio = { features.add(FeatureRoute.Portfolio) },
        onGames = { features.add(FeatureRoute.Games) },
    )
}
