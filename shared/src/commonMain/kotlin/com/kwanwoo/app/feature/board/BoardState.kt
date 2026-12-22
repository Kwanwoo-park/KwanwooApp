package com.kwanwoo.app.feature.board

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.kwanwoo.app.core.navigation.AppNavigation
import com.kwanwoo.app.core.navigation.PostPageState
import com.kwanwoo.app.core.navigation.PostSheet
import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.MobileFeature
import com.kwanwoo.app.core.storage.PhotoAttachment
import com.kwanwoo.app.core.storage.uploadPhotos
import com.kwanwoo.app.data.BoardVisibility
import com.kwanwoo.app.data.RemoteMember
import com.kwanwoo.app.data.ResultResponse
import io.ktor.client.call.body
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.feature.member.ProfilePosts
import com.kwanwoo.app.ui.model.Post
import com.kwanwoo.app.ui.model.toUiDetail
import com.kwanwoo.app.ui.model.toUiPosts
import com.kwanwoo.app.ui.requestError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal enum class PostManagement { OWNER, ADMIN }

internal fun Post.managementFor(viewer: RemoteMember?): PostManagement? {
    if (viewer == null || locked) return null
    val owner = if (authorId > 0 && viewer.id > 0) authorId == viewer.id
        else memberEmail.isNotBlank() && memberEmail == viewer.email
    return when {
        owner -> PostManagement.OWNER
        viewer.role == "ADMIN" -> PostManagement.ADMIN
        else -> null
    }
}

internal class BoardState(
    private val api: KwanwooApi,
    private val navigation: AppNavigation,
    private val scope: CoroutineScope,
    private val onUnauthorized: () -> Unit,
    private val showError: (Exception, String) -> Unit,
) {
    // Bank details stay in this member's session, never in the saved draft.
    var payout by mutableStateOf<PayoutSelection?>(null)
    val listState = LazyListState()
    private val feed = mutableStateListOf<Post>()
    val posts: List<Post> get() = feed
    private val pendingReactions = mutableSetOf<Long>()
    private val pendingBookmarks = mutableSetOf<Long>()
    var myGallery by mutableStateOf<ProfilePosts?>(null)
        private set
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var appendError by mutableStateOf<String?>(null)
        private set
    private var nextCursor by mutableStateOf<BoardCursor?>(null)
    val nextPage get() = nextCursor?.page
    var revision by mutableIntStateOf(0)
        private set
    var rooftopCount by mutableStateOf<Int?>(null)

    fun selectProfile(email: String?) {
        if (email != myGallery?.email) {
            myGallery = email?.takeIf { it.isNotBlank() }?.let(::ProfilePosts)
        }
    }

    suspend fun loadFeed(append: Boolean, ensureMember: suspend () -> Unit) {
        if (loading) return
        val cursor = if (append) nextCursor ?: return else BoardCursor()
        loading = true
        error = null
        appendError = null
        try {
            ensureMember()
            val response = api.loadPosts(cursor.page, limit = 10, before = cursor.before)
            val posts = response.toUiPosts()
            if (!append) feed.clear()
            val existing = feed.mapTo(mutableSetOf()) { it.id }
            feed.addAll(posts.filter { existing.add(it.id) })
            nextCursor = cursor.next(response)
        } catch (exception: Exception) {
            val message = exception.requestError("게시글을 불러오지 못했습니다", onUnauthorized)
            if (append) appendError = message else error = message
        } finally {
            loading = false
            if (!append) revision++
        }
    }

    private fun galleries(): List<ProfilePosts> = buildList {
        myGallery?.let(::add)
        for (profile in generateSequence(navigation.memberProfile) { it.previousMember }) add(profile.gallery)
    }

    fun refreshProfile(email: String) {
        galleries().filter { it.email == email }.forEach { it.refresh() }
    }

    fun findPost(id: Long): Post? = navigation.postPage?.detail?.post?.takeIf { it.id == id }
        ?: navigation.boardSearch?.findPost(id)
        ?: feed.firstOrNull { it.id == id }
        ?: galleries().firstNotNullOfOrNull { gallery -> gallery.pager.entries.firstOrNull { it.id == id } }

    fun updatePost(id: Long, change: (Post) -> Post) {
        navigation.boardSearch?.updatePost(id, findPost(id), change)
        val index = feed.indexOfFirst { it.id == id }
        if (index >= 0) feed[index] = change(feed[index])
        galleries().forEach { it.pager.updateFirst({ post -> post.id == id }, change) }
        navigation.postPage?.let { page ->
            page.detail?.takeIf { it.post.id == id }?.let { page.detail = it.copy(post = change(it.post)) }
        }
    }

    fun openComments(id: Long, commentId: Long? = null, replyId: Long? = null) {
        if (findPost(id)?.locked == true) return
        val discussion = PostDiscussionState(
            api, id,
            updateCommentCount = { change -> updatePost(id) { it.copy(commentCount = change(it.commentCount)) } },
            onUnauthorized = onUnauthorized,
        )
        navigation.openPostSheet(PostSheet.Comments(id, CommentSheetState(discussion, commentId, replyId)))
    }

    fun setLiked(id: Long, liked: Boolean): Job? {
        // Double-tapping an image must keep an existing emoji.
        if (findPost(id)?.liked == liked) return null
        return setReaction(id, if (liked) "❤️" else "")
    }

    fun setReaction(id: Long, emoji: String): Job? {
        val post = findPost(id) ?: return null
        if (post.locked || post.reaction == emoji || !pendingReactions.add(id)) return null

        fun apply(value: String, serverCount: Long? = null) {
            val total = serverCount ?: when {
                value.isNotEmpty() == post.liked -> post.likeCount.toLong()
                value.isEmpty() -> post.likeCount - 1L
                else -> post.likeCount + 1L
            }
            updatePost(id) { it.copy(reaction = value, likeCount = total.coerceIn(0, Int.MAX_VALUE.toLong()).toInt()) }
        }
        apply(emoji)
        return scope.launch {
            try {
                if (MobileFeature.STUDIO.key !in api.serverFeatures.value) {
                    val result = if (emoji.isEmpty()) api.unlikePost(id) else api.likePost(id)
                    val mine = when (result.liked) {
                        false -> ""
                        true -> emoji.ifEmpty { post.reaction }
                        null -> emoji
                    }
                    apply(mine, result.count)
                } else {
                    val result = api.boardReactions(id, emoji)
                    apply(result.mine.orEmpty(), result.counts.values.sum())
                }
            } catch (exception: Exception) {
                apply(post.reaction)
                showError(exception, "반응을 변경하지 못했습니다")
            } finally {
                pendingReactions.remove(id)
            }
        }
    }

    fun toggleBookmark(id: Long) {
        val post = findPost(id) ?: return
        if (!pendingBookmarks.add(id)) return
        scope.launch {
            try {
                val bookmarked = api.setBookmark(id, !post.bookmarked)
                updatePost(id) { it.copy(bookmarked = bookmarked) }
            } catch (exception: Exception) {
                showError(exception, "북마크를 변경하지 못했습니다")
            } finally {
                pendingBookmarks.remove(id)
            }
        }
    }

    // Keep the current screen until the server confirms that the linked post is visible.
    suspend fun openLinkedPost(id: Long, stillHere: () -> Boolean): Boolean {
        val detail = api.loadPost(id).toUiDetail()
        if (!stillHere()) return false
        if (detail.post.id != id) throw ApiException("요청한 게시글을 확인할 수 없습니다")
        navigation.openPost(id)
        updatePost(id) { detail.post }
        checkNotNull(navigation.postPage).apply {
            this.detail = detail
            prefetched = true
        }
        return true
    }

    suspend fun loadDetail(page: PostPageState) {
        if (page.prefetched && page.retry == 0) {
            page.prefetched = false
            return
        }
        page.loading = true
        page.error = null
        try {
            val detail = api.loadPost(page.id).toUiDetail()
            if (detail.post.id != page.id) throw ApiException("요청한 게시글을 확인할 수 없습니다")
            if (navigation.postPage === page) {
                updatePost(page.id) { detail.post }
                page.detail = detail
            }
        } catch (exception: Exception) {
            page.error = exception.requestError("게시글을 불러오지 못했습니다", onUnauthorized)
            if (exception is ApiException && exception.statusCode in setOf(403, 404)) page.detail = null
        } finally {
            page.loading = false
        }
    }

    suspend fun addPhotos(page: PostPageState, photos: List<PhotoAttachment>): String? {
        if (page !== navigation.postPage || page.detail?.post?.takeUnless { it.locked }?.id != page.id) return "게시글을 다시 열어 주세요."
        return try {
            val result = api.uploadPhotos("/api/boardImg/save", photos, "id" to page.id.toString()).body<ResultResponse>()
            if (result.result != photos.size.toLong()) throw ApiException(result.message ?: "추가된 사진 수를 확인해 주세요.")
            // The upload only returns a count. Retry the detail read, never re-send the photos on refresh.
            page.retry++
            null
        } catch (exception: Exception) {
            exception.requestError("사진 추가를 확인하지 못했습니다. 다시 시도하기 전에 글을 확인해 주세요.", onUnauthorized)
        }
    }

    suspend fun edit(post: Post, content: String, visibility: BoardVisibility): String? = try {
        api.updatePost(post.id, content, visibility)
        updatePost(post.id) { it.copy(content = content.trim(), visibility = visibility) }
        null
    } catch (exception: Exception) {
        exception.requestError("게시글을 수정하지 못했습니다", onUnauthorized)
    }

    suspend fun delete(post: Post, page: PostPageState): String? = try {
        api.deletePost(post.id)
        feed.removeAll { it.id == post.id }
        navigation.boardSearch?.invalidatePost(post.id)
        galleries().filter { it.email == post.memberEmail }.forEach { it.remove(post.id) }
        if (navigation.postPage === page) navigation.backFromPost()
        null
    } catch (exception: Exception) {
        exception.requestError("게시글을 삭제하지 못했습니다", onUnauthorized)
    }
}
