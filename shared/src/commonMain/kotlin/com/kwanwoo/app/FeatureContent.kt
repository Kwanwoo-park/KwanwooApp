package com.kwanwoo.app

import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import com.kwanwoo.app.data.EmbeddedPage
import com.kwanwoo.app.data.checkSharedItems
import com.kwanwoo.app.ui.AppealHistoryScreen
import com.kwanwoo.app.ui.BoardSearchScreen
import com.kwanwoo.app.ui.BookReviewsScreen
import com.kwanwoo.app.ui.BugReportScreen
import com.kwanwoo.app.ui.CollectionScreen
import com.kwanwoo.app.ui.ContactScreen
import com.kwanwoo.app.ui.DiaryScreen
import com.kwanwoo.app.ui.EmbeddedStudyScreen
import com.kwanwoo.app.ui.FollowScreen
import com.kwanwoo.app.ui.ForbiddenWordsScreen
import com.kwanwoo.app.ui.GuestAppealScreen
import com.kwanwoo.app.ui.ManageAccountsScreen
import com.kwanwoo.app.ui.MemoEditor
import com.kwanwoo.app.ui.PasswordScreen
import com.kwanwoo.app.ui.PublicDemoScreen
import com.kwanwoo.app.ui.ReportsScreen
import com.kwanwoo.app.ui.SavedBoardsScreen
import com.kwanwoo.app.ui.TodoScreen
import com.kwanwoo.app.ui.TransactionScreen
import com.kwanwoo.app.ui.TransferScreen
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
        FeatureRoute.BugReport -> BugReportScreen(api, navigation::closeFeature, ::sessionExpired)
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
        FeatureRoute.Demo -> PublicDemoScreen(navigation::closeFeature)
        is FeatureRoute.Web -> {
            // Release the rooftop microphone before joining a private call.
            if (feature.page != EmbeddedPage.ROOFTOP || dialogs.voiceCall == null) EmbeddedStudyScreen(
                api, feature, navigation::closeFeature, openExternalUrl, ::sessionExpired,
                onVideo = { features.add(it) },
                onRooftop = ::openRooftop,
                onBoardHome = { navigation.openScreen(Screen.Feed) },
                signedIn = loggedIn,
            )
        }
        is FeatureRoute.WidgetTodos -> {
            TodoScreen(api, navigation::closeFeature, ::openWeekReview, ::sessionExpired, ::openTodoSource, feature.due)
        }
        is FeatureRoute.SharedMemo -> key(feature.share.id) {
            MemoEditor(api, null, ::sessionExpired, feature.share) {
                feature.share.finish()
                navigation.closeFeature()
                checkSharedItems()
            }
        }
        FeatureRoute.TodoReminder -> TodoScreen(api, navigation::closeFeature, ::openWeekReview, ::sessionExpired, ::openTodoSource)
        is FeatureRoute.Transfer -> TransferScreen(
            api, feature.email, feature.name, navigation::closeFeature, { scope.launch { accounts.load() } }, ::sessionExpired,
        )
        FeatureRoute.AccountManagement -> ManageAccountsScreen(
            api, navigation::closeFeature,
            onHistory = { account -> features.add(FeatureRoute.Transaction(account.account, account.name)) },
            onChanged = { scope.launch { accounts.load() } }, onUnauthorized = ::sessionExpired,
        )
        is FeatureRoute.Transaction -> TransactionScreen(feature.account, feature.name, api, {
            navigation.closeFeature()
            scope.launch { accounts.load() }
        }, ::sessionExpired)
    }
}
