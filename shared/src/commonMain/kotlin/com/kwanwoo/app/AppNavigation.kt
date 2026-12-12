package com.kwanwoo.app

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.kwanwoo.app.data.IncomingShare
import com.kwanwoo.app.data.TodoDueFilter
import com.kwanwoo.app.data.EmbeddedPage
import com.kwanwoo.app.data.FollowListType
import com.kwanwoo.app.data.RemoteMember
import com.kwanwoo.app.ui.BoardSearchState
import com.kwanwoo.app.ui.CommentSheetState
import com.kwanwoo.app.ui.model.Post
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
    private var chatBackScreen by mutableStateOf(Screen.Chats)
    private var postBeforeChat: PostPageState? = null
    private var chatReturn = emptyList<FeatureRoute>()

    val boardSearch: BoardSearchState?
        get() {
            val routes = features + postPage?.returnFeatures.orEmpty() + memberProfile?.returnFeatures.orEmpty() + chatReturn
            return routes.filterIsInstance<FeatureRoute.BoardSearch>().firstOrNull()?.state
        }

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
        features.clear()
        screen = destination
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
        features.removeAll { !it.guestAccessible() }
        postSheet = null
        postPage = null
        memberProfile = null
        chatReturn = emptyList()
        chatBackScreen = Screen.Chats
        postBeforeChat = null
        accountHistory = null
        screen = Screen.Feed
    }
}

internal sealed interface FeatureRoute {
    data class Diary(val id: Long? = null) : FeatureRoute
    data object Collection : FeatureRoute
    data object BookReviews : FeatureRoute
    data object Week : FeatureRoute
    data object SavedBoards : FeatureRoute
    class BoardSearch(val state: BoardSearchState = BoardSearchState()) : FeatureRoute
    data class Follow(val member: RemoteMember, val type: FollowListType) : FeatureRoute
    data object Reports : FeatureRoute
    data object Appeal : FeatureRoute
    data object AppealHistory : FeatureRoute
    data object AccountManagement : FeatureRoute
    data class Transaction(val account: String, val name: String) : FeatureRoute
    data object Forbidden : FeatureRoute
    data object Contact : FeatureRoute
    data object Password : FeatureRoute
    data object Recover : FeatureRoute
    data object Demo : FeatureRoute
    class WidgetTodos(val due: TodoDueFilter) : FeatureRoute
    data class SharedMemo(val share: IncomingShare) : FeatureRoute
    data object TodoReminder : FeatureRoute
    data class Web(val page: EmbeddedPage, val path: String = page.path) : FeatureRoute
    data class Transfer(val email: String, val name: String) : FeatureRoute
}

internal fun FeatureRoute.guestAccessible(): Boolean =
    this == FeatureRoute.Appeal || this == FeatureRoute.Recover || this == FeatureRoute.Demo ||
        (this is FeatureRoute.Web && !page.authenticated)

internal fun FeatureRoute?.allowsCallPrompt(): Boolean =
    this !is FeatureRoute.Web || page.isGame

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
    val posts = mutableStateListOf<Post>()
    val listState = LazyListState()
    var postCount by mutableStateOf<Long?>(null)
    var nextPage by mutableStateOf<Int?>(0)
    var loading by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
}
