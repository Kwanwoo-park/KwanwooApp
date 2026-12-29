package com.kwanwoo.app.core.navigation

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.kwanwoo.app.Profile
import com.kwanwoo.app.core.storage.IncomingShare
import com.kwanwoo.app.data.RemoteMember
import com.kwanwoo.app.feature.account.PaymentPage
import com.kwanwoo.app.feature.board.BoardSearchState
import com.kwanwoo.app.feature.board.CommentSheetState
import com.kwanwoo.app.feature.member.FollowListType
import com.kwanwoo.app.feature.member.ProfilePosts
import com.kwanwoo.app.feature.notification.destination
import com.kwanwoo.app.feature.studio.StudioTab
import com.kwanwoo.app.feature.todo.TodoDueFilter
import com.kwanwoo.app.ui.model.PostDetail
import com.kwanwoo.app.ui.model.Screen

internal class AppNavigation {
    var screen by mutableStateOf(Screen.Feed)
    val features = mutableStateListOf<FeatureRoute>()
    var postPage by mutableStateOf<PostPageState?>(null)
        private set
    var memberProfile by mutableStateOf<MemberProfileState?>(null)
        private set
    var postSheet by mutableStateOf<PostSheet?>(null)
        private set
    var accountHistory by mutableStateOf<AccountHistory?>(null)
        private set
    private var personalBackScreen = Screen.Feed
    private var chatBackScreen by mutableStateOf(Screen.Chats)
    private var postBeforeChat: PostPageState? = null
    private var chatReturn = emptyList<FeatureRoute>()

    val search = BoardSearchState()
    val boardSearch: BoardSearchState?
        get() = search.takeIf { screen == Screen.Search || backScreen == Screen.Search }

    val backScreen: Screen?
        get() = when (screen) {
            Screen.PostDetail -> postPage?.backScreen
            Screen.MemberDetail -> memberProfile?.backScreen
            Screen.ChatRoom -> chatBackScreen
            Screen.Account -> Screen.Profile
            Screen.AccountTransactions -> accountHistory?.backScreen
            else -> null
        }

    fun closeFeature() {
        features.removeLastOrNull()
    }

    fun openScreen(destination: Screen) {
        if ((destination == Screen.Memos || destination == Screen.Todos) &&
            screen != Screen.Memos && screen != Screen.Todos) {
            personalBackScreen = screen
        }
        features.clear()
        screen = destination
    }

    fun afterLogin(enterRooftop: Boolean) {
        openScreen(Screen.Feed)
        if (enterRooftop) features.add(FeatureRoute.Roof())
    }

    fun openPost(id: Long) {
        val existing = postPage.takeIf { screen == Screen.PostDetail }
        postSheet = null
        postPage = PostPageState(id, existing?.backScreen ?: screen, existing?.returnFeatures.orEmpty() + features)
        features.clear()
        screen = Screen.PostDetail
    }

    fun backFromPost() {
        val page = postPage ?: return
        if (screen != Screen.PostDetail) return
        postSheet = null
        postPage = null
        screen = page.backScreen
        features.addAll(page.returnFeatures)
    }

    fun openPostSheet(sheet: PostSheet) {
        postSheet = sheet
    }

    fun dismissPostSheet(sheet: PostSheet) {
        if (postSheet === sheet) postSheet = null
    }

    fun openMember(member: RemoteMember, fromSheet: PostSheet? = null): MemberProfileState? {
        if (fromSheet != null && (postSheet !== fromSheet || member.email.isBlank())) return null
        val currentPost = postPage.takeIf { screen == Screen.PostDetail }
        val postOrigin = currentPost.takeIf { fromSheet == null }
        val backScreen = postOrigin?.backScreen ?: screen
        val previousMember = memberProfile.takeIf {
            backScreen == Screen.MemberDetail || currentPost?.backScreen == Screen.MemberDetail
        }
        val profile = MemberProfileState(
            member = member,
            backScreen = backScreen,
            returnFeatures = postOrigin?.returnFeatures.orEmpty() + features,
            previousMember = previousMember,
            sheetReturn = fromSheet?.let { PostSheetReturn(it, currentPost) },
        )
        features.clear()
        postSheet = null
        postPage = null
        memberProfile = profile
        screen = Screen.MemberDetail
        return profile
    }

    fun backFromMember() {
        val profile = memberProfile ?: return
        if (screen != Screen.MemberDetail) return
        memberProfile = profile.previousMember
        postPage = profile.sheetReturn?.postPage
        postSheet = profile.sheetReturn?.sheet
        screen = profile.backScreen
        features.addAll(profile.returnFeatures)
    }

    fun openChatRoom() {
        val returningToChat = screen == Screen.PostDetail && postPage?.backScreen == Screen.ChatRoom
        if (screen != Screen.ChatRoom && !returningToChat) {
            chatBackScreen = if (screen == Screen.MemberDetail && memberProfile?.backScreen == Screen.ChatRoom) {
                Screen.Chats
            } else screen
            postBeforeChat = postPage.takeIf { chatBackScreen == Screen.PostDetail }
        }
        if (features.isNotEmpty()) {
            chatReturn = features.toList()
            features.clear()
        }
        screen = Screen.ChatRoom
    }

    fun leaveChatRoom() {
        postBeforeChat = null
        chatReturn = emptyList()
        screen = Screen.Chats
    }

    fun openAccountHistory(number: String, name: String?) {
        if (features.isNotEmpty()) {
            features.add(FeatureRoute.Transaction(number, name.orEmpty()))
        } else {
            val origin = if (screen == Screen.AccountTransactions) accountHistory?.backScreen ?: Screen.Account else screen
            accountHistory = AccountHistory(number, name, origin)
            screen = Screen.AccountTransactions
        }
    }

    fun back() {
        postSheet?.let {
            dismissPostSheet(it)
            return
        }
        if (features.isNotEmpty()) {
            closeFeature()
            return
        }
        when (screen) {
            Screen.Memos, Screen.Todos -> screen = personalBackScreen
            Screen.PostDetail -> backFromPost()
            Screen.MemberDetail -> backFromMember()
            Screen.ChatRoom -> {
                screen = chatBackScreen
                if (screen == Screen.PostDetail) postPage = postBeforeChat
                postBeforeChat = null
                features.addAll(chatReturn)
                chatReturn = emptyList()
            }
            else -> backScreen?.let { screen = it }
        }
    }

    fun clearSession() {
        search.reset()
        features.removeAll { !it.guestAccessible() }
        postSheet = null
        postPage = null
        memberProfile = null
        chatReturn = emptyList()
        personalBackScreen = Screen.Feed
        chatBackScreen = Screen.Chats
        postBeforeChat = null
        accountHistory = null
        screen = Screen.Feed
    }
}

internal sealed interface FeatureRoute {
    data class Diary(val id: Long? = null) : FeatureRoute
    data object Collection : FeatureRoute
    class Week : FeatureRoute {
        var offset by mutableIntStateOf(0)
    }
    data object SavedBoards : FeatureRoute
    class Purchases(initial: Int = 0) : FeatureRoute {
        var page by mutableStateOf(initial)
    }
    class BoardPayment(val postId: Long? = null) : FeatureRoute
    data class Follow(val member: RemoteMember, val type: FollowListType) : FeatureRoute
    data object Reports : FeatureRoute
    data class SavedMemo(val memo: com.kwanwoo.app.feature.memo.RemoteMemo) : FeatureRoute
    class Studio(
        initial: StudioTab = StudioTab.TODAY,
        val room: String = "",
        val target: String = "",
        val author: Long = 0,
        val review: Boolean = false,
    ) : FeatureRoute {
        var tab by mutableStateOf(initial.forTarget(target))
        var project by mutableStateOf(if (initial == StudioTab.PROJECTS) target.toLongOrNull() else null)
        var challengeKey by mutableStateOf(if (initial == StudioTab.CHALLENGES) target else "")
        var templateKey by mutableStateOf(if (initial == StudioTab.TEMPLATES) target else "")
        var selectedRoom by mutableStateOf(room.ifBlank { null })
        var calendarDay: String? = null
    }

    data object Library : FeatureRoute
    class QuickTodo(val date: String? = null, val due: TodoDueFilter? = null) : FeatureRoute
    data object Compatibility : FeatureRoute
    data object DeviceLock : FeatureRoute
    data class LocalMemo(
        val draft: com.kwanwoo.app.feature.memo.MemoDraft? = null,
        val original: com.kwanwoo.app.feature.memo.RemoteMemo? = null,
    ) : FeatureRoute
    data object BugReport : FeatureRoute
    data object Appeal : FeatureRoute
    data object AppealHistory : FeatureRoute
    class Payments(initial: PaymentPage) : FeatureRoute {
        var page by mutableStateOf(initial)
    }
    data object AccountManagement : FeatureRoute
    data class Transaction(val account: String, val name: String) : FeatureRoute
    data object WordRequest : FeatureRoute
    data object Contact : FeatureRoute
    data object Password : FeatureRoute
    data object Recover : FeatureRoute
    class Admin(val path: String = "/admin/administrator") : FeatureRoute {
        var query by mutableStateOf(com.kwanwoo.app.feature.admin.AdminQuery.initial(path))
    }
    class Roof(val watch: Boolean = false) : FeatureRoute
    class Videos(id: Int? = null, seconds: Int? = null, val admin: Boolean = false) : FeatureRoute {
        var id by mutableStateOf(id)
        var startAt by mutableStateOf(seconds)
        val seconds: Int get() = startAt ?: 0
        var page by mutableIntStateOf(0)
        var saved by mutableStateOf(false)

        fun backToList(): Boolean {
            when {
                id != null -> { id = null; startAt = null }
                page > 0 -> page--
                saved -> saved = false
                else -> return false
            }
            return true
        }
    }
    data object Register : FeatureRoute
    data object Demo : FeatureRoute
    class WidgetTodos(val due: TodoDueFilter) : FeatureRoute
    data class SharedMemo(val share: IncomingShare) : FeatureRoute
    class SelectedTodo(id: Long) : FeatureRoute {
        var selectedId by mutableStateOf<Long?>(id)
            private set

        fun showList() { selectedId = null }
    }
    data object TodoReminder : FeatureRoute
    data class Transfer(val email: String, val name: String) : FeatureRoute
}

internal fun FeatureRoute.guestAccessible(): Boolean =
    this == FeatureRoute.Register ||
        this == FeatureRoute.Appeal || this == FeatureRoute.Recover || this == FeatureRoute.Demo

internal fun FeatureRoute?.allowsCallPrompt(): Boolean =
    this !is FeatureRoute.Admin && this !is FeatureRoute.Videos && !(this is FeatureRoute.Studio && tab.organizer)

internal data class AccountHistory(val number: String, val name: String?, val backScreen: Screen)

internal sealed class PostSheet(val postId: Long) {
    class Comments(postId: Long, val state: CommentSheetState) : PostSheet(postId)
    class Favorites(postId: Long) : PostSheet(postId) {
        val listState = LazyListState()
    }
}

internal class PostPageState(
    val id: Long,
    val backScreen: Screen,
    val returnFeatures: List<FeatureRoute>,
) {
    val listState = LazyListState()
    var detail by mutableStateOf<PostDetail?>(null)
    var prefetched = false
    var loading by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var retry by mutableIntStateOf(0)
}

internal data class PostSheetReturn(val sheet: PostSheet, val postPage: PostPageState?)

internal class MemberProfileState(
    member: RemoteMember,
    val backScreen: Screen,
    val returnFeatures: List<FeatureRoute>,
    val previousMember: MemberProfileState?,
    val sheetReturn: PostSheetReturn?,
) {
    var member by mutableStateOf(member)
    val gallery = ProfilePosts(member.email)
}
