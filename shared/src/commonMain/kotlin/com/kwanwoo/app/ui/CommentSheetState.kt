package com.kwanwoo.app.ui

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.kwanwoo.app.ui.model.PostDiscussionState

internal class CommentSheetState(val discussion: PostDiscussionState, val commentId: Long? = null, val replyId: Long? = null) {
    private var focused = false
    var notice by mutableStateOf<String?>(null)
        private set

    suspend fun reload() {
        discussion.reload()
        if (focused || discussion.error != null || commentId == null) return
        notice = null
        if (replyId != null) discussion.showReplies(commentId)
        val comments = discussion.comments
        val index = comments.indexOfFirst { it.id == commentId }
        if (index < 0) {
            notice = "원래 댓글이 삭제되었거나 더 이상 볼 수 없습니다."
            return
        }
        // Each comment has a header, its expanded replies and a divider.
        var row = comments.take(index).sumOf { 2 + if (it.repliesExpanded) it.replies.size else 0 }
        if (replyId != null) {
            val parent = comments[index]
            if (parent.repliesError != null) {
                listState.requestScrollToItem(row)
                return
            }
            val reply = parent.replies.indexOfFirst { it.id == replyId }
            if (reply >= 0) row += reply + 1 else notice = "원래 답글이 삭제되었거나 더 이상 볼 수 없습니다."
        }
        listState.requestScrollToItem(row)
        focused = true
    }

    val listState = LazyListState()
    var input by mutableStateOf("")
    var replyTargetId by mutableStateOf<Long?>(null)
    var submitting by mutableStateOf(false)
        private set
    var action by mutableStateOf<CommentAction?>(null)
        private set
    var actionError by mutableStateOf<String?>(null)
        private set

    fun select(next: CommentAction?) {
        if (submitting) return
        actionError = null
        action = next
    }

    suspend fun submit(targetId: Long?) {
        if (submitting) return
        submitting = true
        try {
            val added = if (targetId == null) discussion.addComment(input) else discussion.addReply(targetId, input)
            if (added) {
                input = ""
                replyTargetId = null
            }
        } finally {
            submitting = false
        }
    }

    suspend fun applyAction(target: CommentAction, content: String) {
        if (submitting || action !== target) return
        submitting = true
        try {
            actionError = if (target.deleting) {
                discussion.deleteItem(target.commentId, target.replyId)
            } else {
                discussion.editItem(target.commentId, target.replyId, content)
            }
            if (actionError == null) {
                if (target.deleting && target.replyId == null && replyTargetId == target.commentId) replyTargetId = null
                action = null
            }
        } finally {
            submitting = false
        }
    }
}

internal data class CommentAction(val commentId: Long, val replyId: Long?, val body: String, val deleting: Boolean)
