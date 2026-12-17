package com.kwanwoo.app.core.navigation

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.kwanwoo.app.Profile
import com.kwanwoo.app.core.storage.IncomingShare
import com.kwanwoo.app.data.EmbeddedPage
import com.kwanwoo.app.data.RemoteMember
import com.kwanwoo.app.feature.board.BoardSearchState
import com.kwanwoo.app.feature.board.CommentSheetState
import com.kwanwoo.app.feature.member.FollowListType
import com.kwanwoo.app.feature.member.ProfilePosts
import com.kwanwoo.app.feature.notification.destination
import com.kwanwoo.app.feature.studio.StudioTab
import com.kwanwoo.app.feature.todo.TodoDueFilter
import com.kwanwoo.app.ui.model.PostDetail
import com.kwanwoo.app.ui.model.Screen
import io.ktor.http.Url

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

    fun afterLogin(enterRooftop: Boolean) {
        openScreen(Screen.Feed)
        if (enterRooftop) features.add(FeatureRoute.Web(EmbeddedPage.ROOFTOP))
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
    class Week : FeatureRoute {
        var offset by mutableIntStateOf(0)
    }
    data object SavedBoards : FeatureRoute
    class BoardSearch(val state: BoardSearchState = BoardSearchState()) : FeatureRoute
    data class Follow(val member: RemoteMember, val type: FollowListType) : FeatureRoute
    data object Reports : FeatureRoute
    data class SavedMemo(val memo: com.kwanwoo.app.feature.memo.RemoteMemo) : FeatureRoute
    class Studio(
        initial: StudioTab = StudioTab.MONTH,
        val room: String = "",
        val target: String = "",
        val author: Long = 0,
    ) : FeatureRoute {
        var tab by mutableStateOf(initial)
    }

    data object Library : FeatureRoute
    data object QuickTodo : FeatureRoute
    data object Compatibility : FeatureRoute
    data object DeviceLock : FeatureRoute
    data class LocalMemo(
        val draft: com.kwanwoo.app.feature.memo.MemoDraft? = null,
        val original: com.kwanwoo.app.feature.memo.RemoteMemo? = null,
    ) : FeatureRoute
    data object BugReport : FeatureRoute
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
    class SelectedTodo(id: Long) : FeatureRoute {
        var selectedId by mutableStateOf<Long?>(id)
            private set

        fun showList() { selectedId = null }
    }
    data object TodoReminder : FeatureRoute
    data class Transfer(val email: String, val name: String) : FeatureRoute

    class Web(val page: EmbeddedPage, private val startPath: String = page.path,
              videoId: Int? = null, seconds: Int = 0) : FeatureRoute {
        private var video = if (page == EmbeddedPage.RECOMMENDATION) VideoPage(id = videoId, seconds = seconds) else null
        private var adminPath: String? = null

        // The WebView handles ordinary links. Only use this path when opening or reconnecting.
        val path: String get() = video?.path ?: adminPath ?: startPath

        fun follow(url: Url, openVideo: (Web) -> Unit): Boolean {
            if (url.encodedPath != EmbeddedPage.RECOMMENDATION.path) {
                if (page == EmbeddedPage.ADMIN) adminPath = adminResumePath(url)
                return true
            }
            val destination = VideoPage.from(url) ?: return false
            if (page == EmbeddedPage.ADMIN) {
                val player = Web(EmbeddedPage.RECOMMENDATION)
                player.video = destination
                openVideo(player)
                return false
            }
            video = destination
            return true
        }

        fun backToList(): Boolean {
            video = video?.back() ?: return false
            return true
        }
    }
}

private fun adminResumePath(url: Url): String? {
    if (url.encodedPath == "/admin/redis") return "/admin/redis"
    if (url.encodedPath == "/admin/event-logs") {
        return if (url.parameters["broker"] == "REDIS") "/admin/event-logs?broker=REDIS" else "/admin/event-logs"
    }
    if (url.encodedPath != "/admin/recommendation") return null
    val number = url.parameters["page"]?.toIntOrNull()?.takeIf { it >= 0 } ?: 0
    val edit = url.parameters["edit"]?.toIntOrNull()?.takeIf { it > 0 }
    return "/admin/recommendation?page=$number" + (edit?.let { "&edit=$it" } ?: "")
}

private data class VideoPage(val number: Int = 0, val id: Int? = null, val saved: Boolean = false, val seconds: Int = 0) {
    val path: String get() = buildString {
        append("/recommendation?embedded=true")
        if (saved) append("&saved=true")
        if (number > 0) append("&page=$number")
        if (id != null) append("&id=$id")
        if (id != null && seconds > 0) append("&t=$seconds")
    }

    fun back(): VideoPage? = when {
        id != null -> VideoPage(number, saved = saved)
        number > 0 -> VideoPage(number - 1, saved = saved)
        saved -> VideoPage()
        else -> null
    }

    companion object {
        fun from(url: Url): VideoPage? {
            val params = url.parameters
            val pages = params.getAll("page").orEmpty()
            val ids = params.getAll("id").orEmpty()
            if (pages.size > 1 || ids.size > 1) return null
            val number = (pages.firstOrNull() ?: "0").toIntOrNull() ?: return null
            val id = ids.firstOrNull()?.toIntOrNull()
            if (number < 0 || (ids.isNotEmpty() && (id == null || id <= 0))) return null
            return VideoPage(number, id, params["saved"] == "true", params["t"]?.toIntOrNull()?.coerceIn(0,3599999) ?: 0)
        }
    }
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
