package com.kwanwoo.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.kwanwoo.app.core.navigation.FeatureRoute
import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.storage.checkSharedItems
import com.kwanwoo.app.core.storage.inboxChanges
import com.kwanwoo.app.core.storage.nextShare
import com.kwanwoo.app.data.loadNotification
import com.kwanwoo.app.data.openedPush
import com.kwanwoo.app.data.pushToken
import com.kwanwoo.app.data.registerPush
import com.kwanwoo.app.data.todoChanges
import com.kwanwoo.app.data.widgetLink
import com.kwanwoo.app.feature.notification.AppNotifications
import com.kwanwoo.app.ui.model.Screen
import com.kwanwoo.app.ui.requestError
import kotlinx.coroutines.CancellationException

@Composable
internal fun AppState.SessionEffects(notifications: AppNotifications) {
    LaunchedEffect(loggedIn) {
        if (loggedIn) loadFeed()
    }

    LaunchedEffect(loggedIn, currentMember?.id) {
        if (loggedIn && openedPush.value == null && widgetLink.value == null && quickLink.value == null) restoreLocation()
    }

    LaunchedEffect(loggedIn, navigation.screen) {
        if (loggedIn && navigation.screen == Screen.Account && accounts.items.isEmpty()) accounts.load()
    }

    val roomListVisible = navigation.screen == Screen.Chats || (navigation.screen == Screen.ChatRoom && wideDesktop())
    LaunchedEffect(loggedIn, roomListVisible, currentMember?.id, currentMember?.role, chats.revision) {
        if (loggedIn && roomListVisible) chats.load(currentMember, ::ensureMember)
    }

    LaunchedEffect(loggedIn, navigation.screen) {
        // A profile or post can return to a room that was left on another device.
        if (loggedIn && navigation.screen == Screen.ChatRoom && chats.current == null) navigation.leaveChatRoom()
        if (loggedIn) notifications.refreshUnread(::sessionExpired)
    }

    LaunchedEffect(loggedIn, dialogs.settingsOpen) {
        if (!loggedIn || !dialogs.settingsOpen) return@LaunchedEffect
        dialogs.loadingVisibility = true
        dialogs.visibilityError = null
        try {
            setMember(api.me())
        } catch (exception: Exception) {
            dialogs.visibilityError = exception.requestError("프로필 공개 설정을 불러오지 못했습니다", ::sessionExpired)
        } finally {
            dialogs.loadingVisibility = false
        }
    }

    val activePost = navigation.postPage.takeIf { navigation.screen == Screen.PostDetail }
    LaunchedEffect(loggedIn, activePost, activePost?.retry) {
        if (loggedIn && activePost != null) boards.loadDetail(activePost)
    }
}

@Composable
internal fun AppState.ShareEffects(appInForeground: Boolean) {
    val shortcut by quickLink.collectAsState()
    LaunchedEffect(loggedIn, currentMember?.id, appInForeground, shortcut) {
        val action = shortcut ?: return@LaunchedEffect
        if (!loggedIn || currentMember == null || !appInForeground) return@LaunchedEffect
        dialogs.settingsOpen = false
        navigation.postSheet?.let(navigation::dismissPostSheet)
        when (action) {
            Shortcut.MEMO -> features.add(FeatureRoute.LocalMemo())
            Shortcut.TODO -> features.add(FeatureRoute.QuickTodo())
            Shortcut.WRITE -> navigation.openScreen(Screen.Write)
            Shortcut.CHATS -> navigation.openScreen(Screen.Chats)
        }
        quickLink.compareAndSet(action, null)
    }
    val incomingRevision by inboxChanges.collectAsState()
    val widgetFilter by widgetLink.collectAsState()
    val todoRevision by todoChanges.collectAsState()
    val owner = currentMember?.id

    LaunchedEffect(loggedIn, owner, appInForeground, todoRevision) {
        if (!loggedIn) host.clearWidget()
        else if (owner != null && appInForeground) {
            host.selectMember(owner)
            host.refreshWidget(owner)
        }
    }
    LaunchedEffect(loggedIn, owner, appInForeground, incomingRevision) {
        if (!loggedIn || owner == null || !appInForeground || boardShare != null || features.lastOrNull() is FeatureRoute.SharedMemo) return@LaunchedEffect
        val share = nextShare(host.inbox, owner) ?: return@LaunchedEffect
        dialogs.settingsOpen = false
        navigation.postSheet?.let(navigation::dismissPostSheet)
        when {
            share.payload.files.isNotEmpty() -> {
                boardShare = share
                navigation.openScreen(Screen.Write)
            }
            share.payload.error == null && share.payload.text.isNotBlank() && share.payload.text.length <= 20_000 ->
                features.add(FeatureRoute.SharedMemo(share))
            else -> {
                share.finish()
                snackbar.showSnackbar(share.payload.error ?: "공유할 텍스트는 1자부터 20,000자까지 입력할 수 있습니다.")
                checkSharedItems()
            }
        }
    }
    LaunchedEffect(loggedIn, widgetFilter) {
        val due = widgetFilter ?: return@LaunchedEffect
        if (!loggedIn) return@LaunchedEffect
        dialogs.settingsOpen = false
        navigation.postSheet?.let(navigation::dismissPostSheet)
        if (features.lastOrNull() is FeatureRoute.WidgetTodos) navigation.closeFeature()
        features.add(FeatureRoute.WidgetTodos(due))
        widgetLink.compareAndSet(due, null)
    }
}

@Composable
internal fun AppState.PushEffects(appInForeground: Boolean, notifications: AppNotifications) {
    val devicePushToken by pushToken.collectAsState()
    val openedPushId by openedPush.collectAsState()
    val clientOwner = currentMember?.id
    com.kwanwoo.app.feature.chat.ApplyChatBadge(if (loggedIn) api.chatClient.unread else 0)
    LaunchedEffect(loggedIn, clientOwner, appInForeground) {
        if (loggedIn && clientOwner != null && appInForeground) {
            api.chatClient.listen(clientOwner, notifications::dismissCall, chats::refresh) { roomId ->
                chats.leave(roomId)
                if (calls.request?.roomId == roomId) calls.end()
            }
        }
    }

    LaunchedEffect(loggedIn, currentMember?.id, appInForeground, devicePushToken) {
        val token = devicePushToken ?: return@LaunchedEffect
        if (loggedIn && currentMember != null && appInForeground) {
            try {
                api.registerPush(pushInstallId, token)
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: Exception) {
                // Retry registration when the app next enters the foreground.
            }
        }
    }

    val locked = requiresUnlock()
    LaunchedEffect(loggedIn, appInForeground, openedPushId, locked) {
        if (!loggedIn || !appInForeground || locked) return@LaunchedEffect
        val id = openedPushId ?: return@LaunchedEffect
        try {
            val notification = api.loadNotification(id)
            if (notification.notiGroup == "CALL") {
                when {
                    calls.request != null -> message("이미 통화 중입니다.")
                    !notifications.openCall(notification) -> message("이미 종료되었거나 다른 기기에서 받은 통화입니다.")
                }
            } else openNotification(notification, notifications)
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            if (exception is ApiException && exception.statusCode == 404) openedPush.compareAndSet(id, null)
            showError(exception, "푸시 알림을 열지 못했습니다")
            return@LaunchedEffect
        }
        openedPush.compareAndSet(id, null)
    }
}
