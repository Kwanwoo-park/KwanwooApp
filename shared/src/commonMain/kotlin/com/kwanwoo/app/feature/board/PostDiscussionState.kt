package com.kwanwoo.app.feature.board

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.ui.model.PostComment
import com.kwanwoo.app.ui.model.toUiPostComment
import com.kwanwoo.app.ui.model.toUiPostReply
import com.kwanwoo.app.ui.requestError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class PostDiscussionState(
    private val api: KwanwooApi,
    private val postId: Long,
    private val updateCommentCount: ((Int) -> Int) -> Unit,
    private val onUnauthorized: () -> Unit,
) {
    private val entries = mutableStateListOf<PostComment>()
    private val replyRequests = mutableMapOf<Long, Mutex>()
    val comments: List<PostComment> get() = entries
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    suspend fun reload() {
        if (loading) return
        loading = true
        error = null
        try {
            refreshComments()
        } catch (exception: Exception) {
            error = exception.requestError("댓글을 불러오지 못했습니다", onUnauthorized)
        } finally {
            loading = false
        }
    }

    suspend fun addComment(text: String): Boolean {
        if (text.isBlank()) return false
        error = null
        try {
            api.addComment(postId, text)
        } catch (exception: Exception) {
            error = exception.requestError("댓글을 등록하지 못했습니다", onUnauthorized)
            return false
        }
        try {
            refreshComments()
        } catch (exception: Exception) {
            exception.requestError("댓글을 불러오지 못했습니다", onUnauthorized)
            error = "댓글을 등록했습니다. 새로고침 후 목록에서 확인해 주세요."
        }
        return true
    }

    suspend fun toggleReplies(commentId: Long) {
        val current = entries.firstOrNull { it.id == commentId } ?: return
        if (current.repliesExpanded) {
            updateComment(commentId) { it.copy(repliesExpanded = false, repliesError = null) }
        } else showReplies(commentId)
    }

    suspend fun showReplies(commentId: Long) {
        val current = entries.firstOrNull { it.id == commentId } ?: return
        if (current.repliesExpanded && current.repliesError == null) return
        if (current.repliesLoading || current.replies.isNotEmpty()) {
            updateComment(commentId) { it.copy(repliesExpanded = true, repliesError = null) }
            return
        }

        updateComment(commentId) { it.copy(repliesExpanded = true, repliesLoading = true, repliesError = null) }
        try {
            refreshReplies(commentId)
        } catch (cancelled: CancellationException) {
            updateComment(commentId) { it.copy(repliesExpanded = false, repliesLoading = false) }
            throw cancelled
        } catch (exception: Exception) {
            val message = exception.requestError("답글을 불러오지 못했습니다", onUnauthorized)
            updateComment(commentId) { it.copy(repliesLoading = false, repliesError = message) }
        }
    }

    suspend fun addReply(commentId: Long, text: String): Boolean {
        if (text.isBlank()) return false
        error = null
        try {
            api.addReply(commentId, text)
        } catch (exception: Exception) {
            error = exception.requestError("답글을 등록하지 못했습니다", onUnauthorized)
            return false
        }
        try {
            refreshReplies(commentId, expand = true)
        } catch (exception: Exception) {
            exception.requestError("답글을 불러오지 못했습니다", onUnauthorized)
            updateComment(commentId) {
                it.copy(replyCount = it.replyCount + 1, replies = emptyList(), repliesExpanded = false, repliesLoading = false)
            }
            error = "답글을 등록했습니다. 답글 목록을 다시 열어 주세요."
        }
        return true
    }

    suspend fun deleteItem(commentId: Long, replyId: Long?): String? {
        return try {
            if (replyId == null) {
                api.deleteComment(postId, commentId)
                entries.removeAll { it.id == commentId }
                updateCommentCount { (it - 1).coerceAtLeast(0) }
            } else {
                replyRequest(commentId).withLock {
                    api.deleteReply(replyId)
                    updateComment(commentId) { comment ->
                        comment.copy(
                            replies = comment.replies.filterNot { it.id == replyId },
                            replyCount = (comment.replyCount - 1).coerceAtLeast(0),
                        )
                    }
                }
            }
            null
        } catch (exception: Exception) {
            exception.requestError("댓글을 변경하지 못했습니다", onUnauthorized)
        }
    }

    suspend fun editItem(commentId: Long, replyId: Long?, newContent: String): String? {
        val content = newContent.trim()
        return try {
            if (replyId == null) {
                api.updateComment(commentId, content)
                updateComment(commentId) { it.copy(body = content) }
            } else {
                replyRequest(commentId).withLock {
                    api.updateReply(replyId, content)
                    updateComment(commentId) { comment ->
                        val replies = comment.replies.map { reply ->
                            if (reply.id == replyId) reply.copy(body = content) else reply
                        }
                        comment.copy(replies = replies)
                    }
                }
            }
            null
        } catch (exception: Exception) {
            exception.requestError("댓글을 변경하지 못했습니다", onUnauthorized)
        }
    }

    private suspend fun refreshComments() {
        val response = api.loadComments(postId)
        val previous = entries.associateBy { it.id }
        val refreshed = response.list.map { item ->
            val comment = item.toUiPostComment()
            val loaded = previous[comment.id]
            if (loaded != null && loaded.replyCount == comment.replyCount) {
                comment.copy(
                    replies = loaded.replies,
                    repliesExpanded = loaded.repliesExpanded,
                    repliesLoading = loaded.repliesLoading,
                    repliesError = loaded.repliesError,
                )
            } else comment
        }
        entries.clear()
        entries.addAll(refreshed)
        updateCommentCount { response.totalCount.toInt() }
    }

    private suspend fun refreshReplies(commentId: Long, expand: Boolean = false) = replyRequest(commentId).withLock {
        val response = api.loadReplies(commentId)
        updateComment(commentId) {
            it.copy(
                replies = response.list.map { reply -> reply.toUiPostReply() },
                replyCount = response.totalCount.toInt(),
                repliesExpanded = expand || it.repliesExpanded,
                repliesLoading = false,
                repliesError = null,
            )
        }
    }

    private fun replyRequest(commentId: Long): Mutex = replyRequests.getOrPut(commentId) { Mutex() }

    private fun updateComment(id: Long, change: (PostComment) -> PostComment) {
        val index = entries.indexOfFirst { it.id == id }
        if (index >= 0) entries[index] = change(entries[index])
    }
}
