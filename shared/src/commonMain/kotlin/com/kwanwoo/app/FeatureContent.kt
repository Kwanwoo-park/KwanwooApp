package com.kwanwoo.app

import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.runtime.Composable
import com.kwanwoo.app.core.navigation.FeatureRoute
import com.kwanwoo.app.core.storage.checkSharedItems
import com.kwanwoo.app.feature.studio.StudioScreen
import com.kwanwoo.app.data.EmbeddedPage
import com.kwanwoo.app.feature.account.ManageAccountsScreen
import com.kwanwoo.app.feature.account.TransactionScreen
import com.kwanwoo.app.feature.account.TransferScreen
import com.kwanwoo.app.feature.board.BoardSearchScreen
import com.kwanwoo.app.feature.journal.BookReviewsScreen
import com.kwanwoo.app.feature.journal.CollectionScreen
import com.kwanwoo.app.feature.journal.DiaryScreen
import com.kwanwoo.app.feature.member.AppealHistoryScreen
import com.kwanwoo.app.feature.member.BugReportScreen
import com.kwanwoo.app.feature.member.ContactScreen
import com.kwanwoo.app.feature.member.FollowScreen
import com.kwanwoo.app.feature.member.ForbiddenWordsScreen
import com.kwanwoo.app.feature.member.GuestAppealScreen
import com.kwanwoo.app.feature.member.PasswordScreen
import com.kwanwoo.app.feature.member.ReportsScreen
import com.kwanwoo.app.feature.memo.MemoEditor
import com.kwanwoo.app.feature.todo.TodoScreen
import com.kwanwoo.app.ui.EmbeddedStudyScreen
import com.kwanwoo.app.ui.PublicDemoScreen
import com.kwanwoo.app.ui.SavedBoardsScreen
import com.kwanwoo.app.ui.WeekReviewScreen
import com.kwanwoo.app.ui.model.Screen
import kotlinx.coroutines.launch

@Composable
internal fun AppState.FeatureContent(feature: FeatureRoute, bottomNavigation: @Composable () -> Unit) {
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
        FeatureRoute.Forbidden -> ForbiddenWordsScreen(api, navigation::closeFeature, ::sessionExpired)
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
            admin = currentMember?.role == "ADMIN",
            back = navigation::closeFeature,
            unauthorized = ::sessionExpired,
            post = navigation::openPost,
            film = ::openVideo,
            roof = ::openRooftop,
            watch = { features.add(FeatureRoute.Web(EmbeddedPage.ROOFTOP, "/playground?club=watch")) },
        )
        FeatureRoute.Library -> LocalLibrary()
        FeatureRoute.Compatibility -> CompatibilityScreen(api, navigation::closeFeature, ::sessionExpired)
        FeatureRoute.DeviceLock -> DeviceLockSettings(navigation::closeFeature)
        FeatureRoute.QuickTodo -> TodoScreen(api, navigation::closeFeature, ::openWeekReview, ::sessionExpired,
            ::openTodoSource, startAdding = true)
        is FeatureRoute.LocalMemo -> MemoAccess(navigation::closeFeature) { owner ->
            MemoEditor(api, feature.original, owner, ::sessionExpired, local = feature.draft, onBack = navigation::closeFeature)
        }
        FeatureRoute.Demo -> PublicDemoScreen(navigation::closeFeature)
        is FeatureRoute.Web -> {
            // Release the rooftop microphone before joining a private call.
            if (feature.page != EmbeddedPage.ROOFTOP || dialogs.voiceCall == null) EmbeddedStudyScreen(
                api, feature, {
                    navigation.closeFeature()
                    if (feature.page == EmbeddedPage.ORGANIZER) chats.refresh()
                }, openExternalUrl, ::sessionExpired,
                onOrganizerLink = ::openTodoSource,
                onVideo = { features.add(it) },
                onRooftop = ::openRooftop,
                onBoardHome = { navigation.openScreen(Screen.Feed) },
                signedIn = loggedIn,
            )
        }
        is FeatureRoute.WidgetTodos -> {
            TodoScreen(api, navigation::closeFeature, ::openWeekReview, ::sessionExpired, ::openTodoSource, feature.due)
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
            selectedId = feature.selectedId, showList = feature::showList,
        )
        FeatureRoute.TodoReminder -> TodoScreen(api, navigation::closeFeature, ::openWeekReview, ::sessionExpired, ::openTodoSource)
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
