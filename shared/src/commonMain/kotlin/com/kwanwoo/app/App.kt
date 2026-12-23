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
import com.kwanwoo.app.design.MobileDestination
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
import com.kwanwoo.app.feature.studio.studio
import com.kwanwoo.app.ui.SystemBackHandler
import com.kwanwoo.app.ui.model.toAuthor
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
    val bottomBar: @Composable () -> Unit = { NavigationBar(notifications.unreadCount) }
    if (loggedIn && feature == null && navigation.backScreen != null && !dialogs.settingsOpen && navigation.postSheet == null) {
        SystemBackHandler(onBack = navigation::back)
    }
    when {
        feature != null && (loggedIn || feature.guestAccessible()) -> key(feature) {
            FeatureContent(feature, appInForeground)
        }
        !loggedIn -> Login()
        else -> MainScreen(appInForeground, notifications, bottomBar)
    }
}

@Composable
private fun AppState.NavigationBar(unread: Int) {
    val supported by api.serverFeatures.collectAsState()
    val shortcuts = MobileDestination.shortcuts(
        videos = MobileFeature.RECOMMENDED_VIDEO.key in supported,
        studio = MobileFeature.STUDIO.key in supported || MobileFeature.ORGANIZER.key in supported,
    )
    val records = MobileDestination.records(currentMember != null, MobileFeature.STUDIO.key in supported)
    BottomNavigation(navigation.screen, unread, shortcuts, records, currentMember?.name.orEmpty(), currentMember?.profile) { item ->
        when (item) {
            MobileDestination.SETTINGS -> { dialogs.visibilityError = null; dialogs.settingsOpen = true }
            MobileDestination.VIDEOS -> features.add(FeatureRoute.Videos())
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
    )
}
