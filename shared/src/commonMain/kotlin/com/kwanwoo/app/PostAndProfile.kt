package com.kwanwoo.app

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import com.kwanwoo.app.core.network.MobileFeature
import com.kwanwoo.app.feature.studio.StudioTab
import com.kwanwoo.app.core.navigation.FeatureRoute
import com.kwanwoo.app.feature.account.PaymentPage
import com.kwanwoo.app.core.navigation.MemberProfileState
import com.kwanwoo.app.core.navigation.PostPageState
import com.kwanwoo.app.core.network.absoluteServerUrl
import com.kwanwoo.app.feature.board.PostDetailScreen
import com.kwanwoo.app.feature.board.managementFor
import com.kwanwoo.app.feature.member.FollowListType
import com.kwanwoo.app.feature.member.FollowProfileActions
import com.kwanwoo.app.feature.member.MemberDetailScreen
import com.kwanwoo.app.feature.member.ProfileScreen
import com.kwanwoo.app.feature.studio.ProfileHighlights
import com.kwanwoo.app.feature.member.ReportTarget
import com.kwanwoo.app.feature.member.ReportTargetType
import com.kwanwoo.app.ui.model.Screen
import com.kwanwoo.app.ui.model.toAuthor
import kotlinx.coroutines.launch

@Composable
internal fun AppState.PostDetail(page: PostPageState) {
    val detail = page.detail
    val post = detail?.post
    PostDetailScreen(
        post = post,
        actions = boardActions(),
        listState = page.listState,
        isLoading = page.loading,
        errorMessage = page.error,
        management = post?.managementFor(currentMember),
        onBack = navigation::backFromPost,
        onRetry = { page.retry++ },
        onAuthorClick = {
            if (post != null) {
                val originEmail = when (page.backScreen) {
                    Screen.MemberDetail -> navigation.memberProfile?.member?.email
                    Screen.Profile -> currentMember?.email?.takeIf { page.returnFeatures.isEmpty() }
                    else -> null
                }
                if (post.memberEmail == originEmail) navigation.backFromPost()
                else navigation.openMember(post.toAuthor())
            }
        },
        onPrevious = detail?.previous?.takeIf { it > 0 }?.let { id -> { navigation.openPost(id) } },
        onNext = detail?.next?.takeIf { it > 0 }?.let { id -> { navigation.openPost(id) } },
        onAddPhotos = { boards.addPhotos(page, it) },
        onEdit = boards::edit,
        onDelete = { boards.delete(it, page) },
    )
}

@Composable
internal fun AppState.Profile(padding: PaddingValues) {
    val member = currentMember
    val supported = api.serverFeatures.collectAsState().value
    ProfileScreen(
        contentPadding = padding,
        api = api, gallery = boards.myGallery, onOpenPost = navigation::openPost, onUnauthorized = ::sessionExpired,
        name = member?.name ?: "회원",
        email = member?.email.orEmpty(),
        profileUrl = member?.profile?.absoluteServerUrl().orEmpty(),
        onOpenPosts = member?.let { { navigation.openMember(it) } },
        onOpenFollowers = member?.let { { features.add(FeatureRoute.Follow(it, FollowListType.FOLLOWERS)) } },
        onOpenFollowing = member?.let { { features.add(FeatureRoute.Follow(it, FollowListType.FOLLOWING)) } },
        onEditPhoto = member?.let { { dialogs.photoEditorOpen = true } },
        highlights = {
            if (member != null) ProfileHighlights(api, null, ::openTodoSource, ::sessionExpired)
        },
        menuActions = buildList {
            if (member != null) add("내 일기" to { features.add(FeatureRoute.Diary()) })
            add("할 일" to { navigation.openScreen(Screen.Todos) })
            add("내 메모" to { navigation.openScreen(Screen.Memos) })
            if (MobileFeature.STUDIO.key in supported || MobileFeature.ORGANIZER.key in supported) {
                add("내 작업실" to { features.add(FeatureRoute.Studio()) })
            }
            add("내 기기 보관함" to { features.add(FeatureRoute.Library) })
            add("앱·서버 호환성" to { features.add(FeatureRoute.Compatibility) })
            if (!LocalDesktop.current) add("앱 잠금" to { features.add(FeatureRoute.DeviceLock) })
            add("계좌 조회" to { navigation.screen = Screen.Account })
            if (member != null) add("후원 · 더치페이" to { features.add(FeatureRoute.Payments(PaymentPage.Received)) })
            if (MobileFeature.ORGANIZER.key in supported) {
                add("보관함" to { features.add(FeatureRoute.Studio(StudioTab.FOLDERS)) })
            } else {
                add("저장한 게시글" to { features.add(FeatureRoute.SavedBoards) })
                add("소장본" to { features.add(FeatureRoute.Collection) })
            }
            if (member?.role == "ADMIN") {
                add("신고 접수 내역" to { features.add(FeatureRoute.Admin("/admin/report")) })
            }
            add("고객센터" to { features.add(FeatureRoute.Studio(StudioTab.REPORTS)) })
            add("구매한 글" to { features.add(FeatureRoute.Purchases()) })
            add("주간 회고" to ::openWeekReview)
            if (member != null) {
                add("프로필 사진 변경" to { dialogs.photoEditorOpen = true })
                add("전화번호·생년월일" to { features.add(FeatureRoute.Contact) })
            }
        },
    )
}

@Composable
internal fun AppState.Member(profile: MemberProfileState) {
    val member = profile.member
    MemberDetailScreen(
        api = api, gallery = profile.gallery, own = member.email == currentMember?.email,
        onUnauthorized = ::sessionExpired,
        memberName = member.name,
        profileUrl = member.profile.absoluteServerUrl(),
        onBack = navigation::backFromMember,
        onOpenPost = navigation::openPost,
        onChat = if (profile.backScreen != Screen.ChatRoom && member.email.isNotBlank() && member.email != currentMember?.email) {
            {
                scope.launch {
                    try {
                        chats.openDirect(profile)
                    } catch (exception: Exception) {
                        showError(exception, "채팅방을 열지 못했습니다")
                    }
                }
            }
        } else null,
        isOpeningChat = chats.openingDirect,
        additionalActions = { info ->
            val profileId = info?.id?.takeIf { it > 0 } ?: member.id
            if (profileId > 0) ProfileHighlights(api, profileId, ::openTodoSource, ::sessionExpired)
            val viewer = currentMember
            if (viewer != null && member.email.isNotBlank()) {
                FollowProfileActions(
                    api, viewer.email, member, { features.add(FeatureRoute.Follow(member, it)) },
                    info = info, onFollowChanged = boards::refreshProfile,
                    onReport = if (member.email != viewer.email) ({
                        dialogs.reportTarget = ReportTarget(ReportTargetType.MEMBER, member.email, member.name)
                    }) else null,
                    onUnauthorized = ::sessionExpired,
                )
                info?.supportRecipient(member, viewer)?.let { recipient ->
                    OutlinedButton(onClick = { features.add(FeatureRoute.Payments(PaymentPage.Send(recipient))) }) { Text("후원하기") }
                }
                if (info?.canTransfer == true) {
                    OutlinedButton(onClick = { features.add(FeatureRoute.Transfer(member.email, member.name)) }) { Text("계좌이체") }
                }
            }
        },
    )
}

internal fun AppState.openChatSettings(roomId: String = "") {
    features.add(FeatureRoute.Studio(StudioTab.CHAT, room = roomId))
}
