package com.kwanwoo.app

import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.runtime.Composable
import com.kwanwoo.app.core.navigation.FeatureRoute
import com.kwanwoo.app.core.storage.checkSharedItems
import com.kwanwoo.app.core.storage.rememberDraftStore
import com.kwanwoo.app.feature.account.ManageAccountsScreen
import com.kwanwoo.app.feature.account.TransactionScreen
import com.kwanwoo.app.feature.account.TransferScreen
import com.kwanwoo.app.feature.board.BoardDraft
import com.kwanwoo.app.feature.board.BoardPaymentScreen
import com.kwanwoo.app.feature.board.PurchasesScreen
import com.kwanwoo.app.feature.board.PayoutSelection
import com.kwanwoo.app.feature.board.BoardSearchScreen
import com.kwanwoo.app.feature.journal.BookReviewsScreen
import com.kwanwoo.app.feature.journal.CollectionScreen
import com.kwanwoo.app.feature.journal.DiaryScreen
import com.kwanwoo.app.feature.member.AppealHistoryScreen
import com.kwanwoo.app.feature.member.BugReportScreen
import com.kwanwoo.app.feature.member.ContactScreen
import com.kwanwoo.app.feature.member.FollowScreen
import com.kwanwoo.app.feature.member.GuestAppealScreen
import com.kwanwoo.app.feature.member.PasswordScreen
import com.kwanwoo.app.feature.member.ReportsScreen
import com.kwanwoo.app.feature.memo.MemoEditor
import com.kwanwoo.app.feature.studio.StudioScreen
import com.kwanwoo.app.feature.todo.TodoScreen
import com.kwanwoo.app.feature.studio.StudioTab
import com.kwanwoo.app.feature.admin.AdminScreen
import com.kwanwoo.app.feature.roof.RoofScreen
import com.kwanwoo.app.ui.PublicDemoScreen
import com.kwanwoo.app.ui.SavedBoardsScreen
import com.kwanwoo.app.ui.WeekReviewScreen
import com.kwanwoo.app.ui.model.Screen
import kotlinx.coroutines.launch

@Composable
internal fun AppState.FeatureContent(feature: FeatureRoute, appInForeground: Boolean, bottomNavigation: @Composable () -> Unit) {
    when (feature) {
        is FeatureRoute.Diary -> DiaryScreen(api, currentMember?.id ?: 0, feature.id, navigation::closeFeature, ::sessionExpired)
        FeatureRoute.Collection -> CollectionScreen(api, openExternalUrl, navigation::closeFeature, ::sessionExpired)
        FeatureRoute.BookReviews -> BookReviewsScreen(api, currentMember?.role == "ADMIN", navigation::closeFeature, ::sessionExpired)
        is FeatureRoute.Week -> WeekReviewScreen(
            api, feature.offset, { feature.offset = it }, navigation::closeFeature,
            { features.add(FeatureRoute.Diary(it)) }, ::sessionExpired,
        )
        is FeatureRoute.BoardSearch -> Scaffold(bottomBar = bottomNavigation, snackbarHost = { SnackbarHost(snackbar) }) { padding ->
            BoardSearchScreen(
                padding, feature.state, api, navigation::back, { navigation.openScreen(Screen.Feed) }, boardActions(), ::sessionExpired,
            )
        }
        is FeatureRoute.Purchases -> PurchasesScreen(api, feature.page, { feature.page = it },
            navigation::openPost, navigation::closeFeature, ::sessionExpired)
        is FeatureRoute.BoardPayment -> BoardPaymentScreen(
            api, feature.postId, navigation.postPage?.detail?.post, navigation::closeFeature, ::sessionExpired,
            select = { account ->
                if (boards.payout?.account != account) boards.payout = PayoutSelection(account)
                navigation.closeFeature()
            },
            manage = { features.add(FeatureRoute.AccountManagement) },
            refreshPost = { receipt ->
                navigation.closeFeature()
                navigation.postPage?.takeIf { it.id == feature.postId }?.let { page ->
                    if (receipt != null) {
                        page.detail = null
                        message(if (receipt.alreadyPurchased) "이미 구매한 글입니다. 추가 결제 없이 엽니다." else "구매가 완료됐습니다.")
                    }
                    page.retry++
                }
                scope.launch { accounts.load() }
            },
        )
        FeatureRoute.SavedBoards -> SavedBoardsScreen(
            api, navigation::closeFeature, navigation::openPost, { id -> boards.updatePost(id) { it.copy(bookmarked = false) } }, ::sessionExpired,
        )
        is FeatureRoute.Follow -> FollowScreen(
            api, feature.member, currentMember?.email.orEmpty(), feature.type, navigation::closeFeature,
            onMember = { member -> navigation.openMember(member) },
            onFollowChanged = boards::refreshProfile,
            onUnauthorized = ::sessionExpired,
        )
        FeatureRoute.Reports -> ReportsScreen(api, navigation::closeFeature, ::sessionExpired)
        is FeatureRoute.SavedMemo -> MemoAccess(navigation::closeFeature) { owner ->
            MemoEditor(api, feature.memo, owner, ::sessionExpired, onBack = navigation::closeFeature)
        }
        FeatureRoute.BugReport -> BugReportScreen(api, navigation::closeFeature, ::sessionExpired, navigation.screen.name)
        FeatureRoute.AppealHistory -> AppealHistoryScreen(api, navigation::closeFeature, ::sessionExpired)
        FeatureRoute.Appeal -> GuestAppealScreen(api, navigation::closeFeature)
        FeatureRoute.WordRequest -> ReportsScreen(api, navigation::closeFeature, ::sessionExpired, requestWord = true)
        FeatureRoute.Contact -> ContactScreen(api, navigation::closeFeature, {
            navigation.closeFeature()
            message("회원 정보를 저장했습니다")
        }, ::sessionExpired)
        FeatureRoute.Password, FeatureRoute.Recover -> PasswordScreen(
            api, currentMember.takeIf { feature == FeatureRoute.Password }, navigation::closeFeature, {
                navigation.closeFeature()
                if (loggedIn) sessionExpired()
                navigation.screen = Screen.Feed
                loginError = null
            }, ::sessionExpired,
        )
        is FeatureRoute.Studio -> StudioScreen(
            route = feature,
            api = api,
            roomsChanged = chats::refresh,
            bookmarkRemoved = { id -> boards.updatePost(id) { it.copy(bookmarked = false) } },
            admin = currentMember?.role == "ADMIN",
            back = navigation::closeFeature,
            unauthorized = ::sessionExpired,
            source = ::openTodoSource,
            external = openExternalUrl,
            navigate = { features.add(it) },
            film = ::openVideo,
            roof = ::openRooftop,
            watch = { features.add(FeatureRoute.Roof(watch = true)) },
        )
        FeatureRoute.Library -> LocalLibrary()
        FeatureRoute.Compatibility -> CompatibilityScreen(api, navigation::closeFeature, ::sessionExpired)
        FeatureRoute.DeviceLock -> DeviceLockSettings(navigation::closeFeature)
        is FeatureRoute.QuickTodo -> TodoScreen(api, navigation::closeFeature, ::openWeekReview, ::sessionExpired,
            ::openTodoSource, startAdding = true, initialDate = feature.date, onFocus = ::openFocus)
        is FeatureRoute.LocalMemo -> MemoAccess(navigation::closeFeature) { owner ->
            MemoEditor(api, feature.original, owner, ::sessionExpired, local = feature.draft, onBack = navigation::closeFeature)
        }
        is FeatureRoute.Videos -> if (!feature.admin || currentMember?.role == "ADMIN") {
            com.kwanwoo.app.feature.video.RecommendationScreen(api, feature, navigation::closeFeature,
                ::sessionExpired, openExternalUrl) { features.add(FeatureRoute.Videos(it)) }
        }
        FeatureRoute.Register -> com.kwanwoo.app.feature.auth.RegisterScreen(api, navigation::closeFeature)
        FeatureRoute.Portfolio -> com.kwanwoo.app.ui.PortfolioScreen(api, navigation::closeFeature, openExternalUrl)
        FeatureRoute.Demo -> PublicDemoScreen(navigation::closeFeature)
        is FeatureRoute.Admin -> if (currentMember?.role == "ADMIN") {
            AdminScreen(api, feature, navigation::closeFeature, ::sessionExpired,
                videos = { features.add(FeatureRoute.Videos(admin = true)) },
                operations = { features.add(FeatureRoute.Studio(StudioTab.OPS)) },
                source = ::openTodoSource, profile = { navigation.openMember(it) })
        }
        is FeatureRoute.Roof -> {
            val owner = currentMember?.id?.takeIf { it > 0 } ?: return
            val drafts = rememberDraftStore()
            RoofScreen(api, feature.watch, appInForeground && calls.request == null, navigation::closeFeature, ::sessionExpired,
                club = { features.add(FeatureRoute.Studio(StudioTab.ROOF)) }, external = openExternalUrl) { encoded ->
                fun stillHere() = loggedIn && currentMember?.id == owner && features.lastOrNull() === feature
                if (stillHere()) {
                    val failure = BoardDraft(drafts, owner).importRoofPhoto(encoded)
                    if (failure == null && stillHere()) navigation.openScreen(Screen.Write)
                    failure
                } else null
            }
        }
        is FeatureRoute.WidgetTodos -> {
            TodoScreen(api, navigation::closeFeature, ::openWeekReview, ::sessionExpired, ::openTodoSource, feature.due, onFocus = ::openFocus)
        }
        is FeatureRoute.SharedMemo -> MemoAccess(navigation::closeFeature) { owner ->
            MemoEditor(api, null, owner, ::sessionExpired, feature.share) {
                feature.share.finish()
                navigation.closeFeature()
                checkSharedItems()
            }
        }
        is FeatureRoute.SelectedTodo -> TodoScreen(
            api, navigation::closeFeature, ::openWeekReview, ::sessionExpired, ::openTodoSource,
            selectedId = feature.selectedId, showList = feature::showList, onFocus = ::openFocus,
        )
        FeatureRoute.TodoReminder -> TodoScreen(api, navigation::closeFeature, ::openWeekReview, ::sessionExpired, ::openTodoSource, onFocus = ::openFocus)
        is FeatureRoute.Transfer -> TransferScreen(
            api, currentMember?.id ?: return, feature.email, feature.name, navigation::closeFeature, { scope.launch { accounts.load() } }, ::sessionExpired,
        )
        FeatureRoute.AccountManagement -> ManageAccountsScreen(
            api, currentMember?.id ?: return, navigation::closeFeature,
            onHistory = { account -> features.add(FeatureRoute.Transaction(account.account, account.name)) },
            onChanged = { scope.launch { accounts.load() } }, onUnauthorized = ::sessionExpired,
        )
        is FeatureRoute.Transaction -> TransactionScreen(feature.account, feature.name, api, {
            navigation.closeFeature()
            scope.launch { accounts.load() }
        }, ::sessionExpired)
    }
}
