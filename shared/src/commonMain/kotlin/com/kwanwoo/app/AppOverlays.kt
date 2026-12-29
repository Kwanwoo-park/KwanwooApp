package com.kwanwoo.app

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.core.navigation.FeatureRoute
import com.kwanwoo.app.feature.studio.StudioTab
import com.kwanwoo.app.core.navigation.PostSheet
import com.kwanwoo.app.core.navigation.allowsCallPrompt
import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.MobileFeature
import com.kwanwoo.app.core.storage.clearMemberShares
import com.kwanwoo.app.core.storage.rememberDraftStore
import com.kwanwoo.app.data.RemoteMember
import com.kwanwoo.app.design.ConfirmAction
import com.kwanwoo.app.design.SettingsDialog
import com.kwanwoo.app.feature.board.CommentBottomSheet
import com.kwanwoo.app.feature.board.FavoriteBottomSheet
import com.kwanwoo.app.feature.board.ShareBoardDialog
import com.kwanwoo.app.feature.chat.AudioCallSetting
import com.kwanwoo.app.feature.chat.CallAlerts
import com.kwanwoo.app.feature.chat.IncomingCallDialog
import com.kwanwoo.app.feature.chat.RoomMembershipDialog
import com.kwanwoo.app.feature.chat.VoiceCall
import com.kwanwoo.app.feature.chat.VoiceCallWindow
import com.kwanwoo.app.feature.member.ProfilePhotoDialog
import com.kwanwoo.app.feature.member.ReportDialog
import com.kwanwoo.app.feature.member.ReportTarget
import com.kwanwoo.app.feature.member.ReportTargetType
import com.kwanwoo.app.feature.member.withdrawMembership
import com.kwanwoo.app.feature.notification.AppNotifications
import com.kwanwoo.app.feature.notification.NotificationBanner
import com.kwanwoo.app.feature.todo.TodoSource
import com.kwanwoo.app.ui.DeviceSessionsDialog
import com.kwanwoo.app.ui.LinkedTaskDialog
import com.kwanwoo.app.ui.model.Screen
import com.kwanwoo.app.ui.model.toUiChatRoom
import com.kwanwoo.app.ui.requestError
import kotlinx.coroutines.launch

@Composable
internal fun AppState.MemberDialogs() {
    PostSheets()
    AccountDialogs()
    dialogs.roomAction?.let { action ->
        RoomMembershipDialog(
            action = action,
            onDismiss = { dialogs.roomAction = null },
            onSubmit = { value ->
                val room = chats.createOrJoin(action, value)
                dialogs.roomAction = null
                if (room != null) chats.open(room)
                else message("채팅방을 만들었습니다. 목록에서 선택하세요.")
            },
            onUnauthorized = ::sessionExpired,
        )
    }
    dialogs.reportTarget?.let { target ->
        ReportDialog(api, target, onDismiss = { dialogs.reportTarget = null }, onSent = {
            dialogs.reportTarget = null
            message("신고를 접수했습니다")
        }, onUnauthorized = ::sessionExpired)
    }
    if (dialogs.deviceListOpen) {
        DeviceSessionsDialog(api, ::sessionExpired) { dialogs.deviceListOpen = false }
    }
    dialogs.taskBoardId?.let { id ->
        LinkedTaskDialog(api, TodoSource(boardId = id), ::sessionExpired) { dialogs.taskBoardId = null }
    }
    dialogs.shareBoardId?.let { id ->
        ShareBoardDialog(api, id, ::sessionExpired, onClose = { dialogs.shareBoardId = null }) { room ->
            dialogs.shareBoardId = null
            chats.open(room.toUiChatRoom())
        }
    }
}

@Composable
private fun AppState.PostSheets() {
    navigation.postSheet?.let { sheet ->
        val id = sheet.postId
        key(sheet) {
            val dismiss = { navigation.dismissPostSheet(sheet) }
            val openProfile: (RemoteMember) -> Unit = { member ->
                navigation.openMember(member, fromSheet = sheet)
            }
            when (sheet) {
                is PostSheet.Comments -> CommentBottomSheet(
                    state = sheet.state,
                    memberEmail = currentMember?.email,
                    isAdmin = currentMember?.role == "ADMIN",
                    onDismiss = dismiss,
                    onMemberClick = openProfile,
                    onReport = { comment -> dialogs.reportTarget = ReportTarget(ReportTargetType.COMMENT, comment.id.toString(), comment.body) },
                )
                is PostSheet.Favorites -> FavoriteBottomSheet(
                    postId = id,
                    listState = sheet.listState,
                    viewerEmail = currentMember?.email,
                    api = api,
                    onDismiss = dismiss,
                    onMemberClick = openProfile,
                    onFollowChanged = boards::refreshProfile,
                    onUnauthorized = ::sessionExpired,
                )
            }
        }
    }
}

@Composable
private fun AppState.AccountDialogs() {
    val editorDrafts = rememberDraftStore()
    if (dialogs.photoEditorOpen) currentMember?.let { member ->
        ProfilePhotoDialog(api, member, { dialogs.photoEditorOpen = false }, {
            dialogs.photoEditorOpen = false
            scope.launch {
                try {
                    val updated = api.me()
                    setMember(updated)
                    navigation.memberProfile?.takeIf { it.member.id == updated.id }?.member = updated
                    loadFeed()
                    snackbar.showSnackbar("프로필 사진을 변경했습니다")
                } catch (exception: Exception) {
                    showError(exception, "사진은 변경했지만 프로필을 다시 불러오지 못했습니다")
                }
            }
        }, ::sessionExpired)
    }
    if (dialogs.withdrawDialogOpen) currentMember?.let { member ->
        ConfirmAction(
            "회원에서 탈퇴할까요?", "회원 정보와 작성한 콘텐츠가 삭제됩니다.", "탈퇴",
            onDismiss = { dialogs.withdrawDialogOpen = false }, onUnauthorized = ::sessionExpired,
            action = { api.withdrawMembership() }, onSuccess = {
                editorDrafts.clearMember(member.id)
                clearMemberShares(host.inbox, member.id)
                dialogs.withdrawDialogOpen = false
                navigation.screen = Screen.Feed
                sessionExpired()
            },
        )
    }
}

@Composable
internal fun AppState.Banner(appInForeground: Boolean, notifications: AppNotifications, modifier: Modifier) {
    val current = notifications.banner ?: return
    if (!appInForeground || features.lastOrNull() is FeatureRoute.Admin || features.lastOrNull() is FeatureRoute.Roof || calls.request != null ||
        dialogs.settingsOpen || navigation.postSheet != null || notifications.incomingCall != null
    ) return

    NotificationBanner(
        current, modifier.safeDrawingPadding().padding(12.dp),
        onOpen = {
            notifications.dismissBanner(current)
            openNotification(current, notifications)
        },
        onDismiss = { notifications.dismissBanner(current) },
    )
}

@Composable
internal fun AppState.CallOverlay(appInForeground: Boolean, notifications: AppNotifications) {
    if (calls.chatSession != null) return
    val canPrompt = features.lastOrNull().allowsCallPrompt() && dialogs.reportTarget == null &&
        dialogs.roomAction == null && !dialogs.settingsOpen && navigation.postSheet == null &&
        !dialogs.photoEditorOpen && !dialogs.withdrawDialogOpen
    if (calls.request != null) {
        VoiceCallWindow(calls, ::sessionExpired) { active ->
            val id = active.start.roomId
            ensureMember()
            val room = chats.current?.takeIf { it.roomId == id } ?: chats.findJoinedRoom(id)
                ?: throw ApiException("참여 중인 채팅방을 찾을 수 없습니다.")
            if (calls.session === active && active.ready && active.ended == null) {
                if (navigation.screen != Screen.ChatRoom || features.isNotEmpty() || chats.current?.roomId != id) {
                    chats.open(room)
                }
                calls.showChat(active)
            }
        }
    } else if (appInForeground && (notifications.openedFromPush || canPrompt)) {
        notifications.incomingCall?.let { call ->
            IncomingCallDialog(
                api, call,
                onAccept = { listenOnly ->
                    notifications.dismissCall(call.callId)
                    calls.open(VoiceCall(call.roomId, call.callId, call.video, listenOnly = listenOnly))
                },
                onDismiss = { notifications.dismissCall(call.callId) },
                onUnauthorized = ::sessionExpired,
            )
        }
    }
}

@Composable
internal fun AppState.Settings(callAlerts: CallAlerts, requestPush: (() -> Unit)?) {
    val supported = api.serverFeatures.collectAsState().value
    SettingsDialog(
        themeMode = themeMode,
        onThemeChange = ::changeTheme,
        profilePublic = currentMember?.let { it.visibility == "PUBLIC" },
        savingVisibility = dialogs.savingVisibility || dialogs.loadingVisibility,
        errorMessage = dialogs.visibilityError,
        onVisibilityChange = { isPublic ->
            if (!dialogs.savingVisibility && !dialogs.loadingVisibility) scope.launch {
                dialogs.savingVisibility = true
                dialogs.visibilityError = null
                try {
                    val visibility = api.setProfileVisibility(isPublic)
                    currentMember?.let { setMember(it.copy(visibility = visibility)) }
                } catch (exception: Exception) {
                    dialogs.visibilityError = exception.requestError("프로필 공개 범위를 바꾸지 못했습니다", ::sessionExpired)
                } finally {
                    dialogs.savingVisibility = false
                }
            }
        },
        audioSettings = {
            AudioCallSetting(api, ::sessionExpired, requestPush ?: callAlerts::requestPermission)
        },
        deviceSettings = {
            if (MobileFeature.DEVICES.key in supported) {
                TextButton(onClick = { dialogs.settingsOpen = false; dialogs.deviceListOpen = true }) { Text("내 로그인 기기") }
            }
            if (requestPush != null && MobileFeature.PUSH.key in supported) {
                TextButton(onClick = requestPush) { Text("통화·채팅·할 일 푸시 알림 허용") }
            }
        },
        onSupport = {
            dialogs.settingsOpen = false
            features.add(FeatureRoute.Studio(StudioTab.REPORTS))
        },
        onPassword = { dialogs.settingsOpen = false; features.add(FeatureRoute.Password) },
        onAdmin = if (currentMember?.role == "ADMIN") ({ dialogs.settingsOpen = false; features.add(FeatureRoute.Admin()) }) else null,
        onWithdrawal = { dialogs.settingsOpen = false; dialogs.withdrawDialogOpen = true },
        onDismiss = { dialogs.settingsOpen = false },
        onLogout = ::logout,
    )
}
