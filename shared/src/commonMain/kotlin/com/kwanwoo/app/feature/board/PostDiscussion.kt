package com.kwanwoo.app.feature.board

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.data.RemoteMember
import com.kwanwoo.app.design.Avatar
import com.kwanwoo.app.ui.model.PostComment
import com.kwanwoo.app.ui.model.PostReply
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CommentBottomSheet(
    state: CommentSheetState,
    memberEmail: String?,
    isAdmin: Boolean,
    onDismiss: () -> Unit,
    onMemberClick: (RemoteMember) -> Unit,
    onReport: (PostComment) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val discussion = state.discussion
    val comments = discussion.comments
    val isLoading = discussion.loading
    val errorMessage = discussion.error
    LaunchedEffect(state) { state.reload() }
    val isSubmitting = state.submitting
    val action = state.action

    ModalBottomSheet(onDismissRequest = { if (!isSubmitting && action == null) onDismiss() }) {
        Column(modifier = Modifier.fillMaxWidth().fillMaxHeight(0.82f).imePadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("댓글", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(enabled = !isLoading && !isSubmitting, onClick = { scope.launch { state.reload() } }) { Text("새로고침") }
                IconButton(enabled = !isSubmitting && action == null, onClick = onDismiss) {
                    Icon(Icons.Outlined.Close, "댓글 닫기")
                }
            }
            HorizontalDivider()
            state.notice?.let { Text(it, Modifier.padding(horizontal = 20.dp, vertical = 6.dp)) }
            Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                when {
                    isLoading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                    comments.isEmpty() -> Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                        Text(
                            errorMessage ?: "아직 댓글이 없습니다. 첫 댓글을 남겨보세요.",
                            color = if (errorMessage == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                            textAlign = TextAlign.Center,
                        )
                    }
                    else -> LazyColumn(state = state.listState, contentPadding = PaddingValues(vertical = 8.dp)) {
                        if (errorMessage != null) {
                            item {
                                Text(
                                    errorMessage,
                                    color = MaterialTheme.colorScheme.error,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp),
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                        comments.forEach { comment ->
                            item(key = "comment-${comment.id}") {
                                CommentRow(state, comment, memberEmail, isAdmin, onMemberClick, onReport)
                            }
                            if (comment.repliesExpanded) {
                                items(comment.replies, key = { "reply-${it.id}" }) { reply ->
                                    ReplyRow(state, comment.id, reply, memberEmail, isAdmin, onMemberClick)
                                }
                            }
                            item(key = "divider-${comment.id}") { HorizontalDivider(modifier = Modifier.padding(start = 71.dp)) }
                        }
                    }
                }
            }
            CommentComposer(state)
        }
    }
    action?.let { CommentDialog(state, it) }
}

@Composable
private fun CommentRow(
    state: CommentSheetState,
    comment: PostComment,
    memberEmail: String?,
    isAdmin: Boolean,
    onMemberClick: (RemoteMember) -> Unit,
    onReport: (PostComment) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val isSubmitting = state.submitting
    Row(
        modifier = Modifier.fillMaxWidth()
            .background(if (comment.id == state.commentId && state.replyId == null)
                MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
            .padding(horizontal = 18.dp, vertical = 11.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Avatar(comment.author, Modifier.size(42.dp), imageUrl = comment.profileUrl)
        Column(modifier = Modifier.padding(start = 11.dp).weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                DiscussionAuthor(
                    name = comment.author,
                    email = comment.authorEmail,
                    profileUrl = comment.profileUrl,
                    enabled = !isSubmitting && state.action == null,
                    modifier = Modifier.weight(1f),
                    onMemberClick = onMemberClick,
                )
                if (isAdmin || (comment.authorEmail.isNotBlank() && comment.authorEmail == memberEmail)) {
                    CommentActions(enabled = !isSubmitting, onSelect = { deleting ->
                        state.select(CommentAction(comment.id, null, comment.body, deleting))
                    })
                }
                if (comment.authorEmail != memberEmail) {
                    TextButton(enabled = !isSubmitting, onClick = { onReport(comment) }) { Text("신고") }
                }
            }
            Text(comment.body, modifier = Modifier.padding(top = 3.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(
                    onClick = { state.replyTargetId = comment.id },
                    contentPadding = PaddingValues(horizontal = 0.dp, vertical = 2.dp),
                ) { Text("답글 달기", style = MaterialTheme.typography.labelMedium) }
                if (comment.replyCount > 0) {
                    TextButton(
                        onClick = { scope.launch { state.discussion.toggleReplies(comment.id) } },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                    ) {
                        Text(
                            if (comment.repliesExpanded) "답글 숨기기" else "답글 ${comment.replyCount}개 모두 보기",
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
                if (comment.repliesLoading) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                }
            }
            if (comment.repliesError != null) {
                Text(comment.repliesError, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun ReplyRow(
    state: CommentSheetState,
    commentId: Long,
    reply: PostReply,
    memberEmail: String?,
    isAdmin: Boolean,
    onMemberClick: (RemoteMember) -> Unit,
) {
    val isSubmitting = state.submitting
    Row(
        modifier = Modifier.fillMaxWidth()
            .background(if (reply.id == state.replyId && commentId == state.commentId)
                MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
            .padding(start = 71.dp, end = 18.dp, top = 10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Avatar(reply.author, Modifier.size(32.dp), imageUrl = reply.profileUrl)
        Column(modifier = Modifier.padding(start = 8.dp).weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                DiscussionAuthor(
                    name = reply.author,
                    email = reply.authorEmail,
                    profileUrl = reply.profileUrl,
                    enabled = !isSubmitting && state.action == null,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall,
                    onMemberClick = onMemberClick,
                )
                if (isAdmin || reply.authorEmail == memberEmail) {
                    CommentActions(enabled = !isSubmitting, onSelect = { deleting ->
                        state.select(CommentAction(commentId, reply.id, reply.body, deleting))
                    })
                }
            }
            Text(
                "@${reply.targetAuthor} ${reply.body}",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

@Composable
private fun CommentComposer(state: CommentSheetState) {
    val scope = rememberCoroutineScope()
    val isSubmitting = state.submitting
    val replyTarget = state.discussion.comments.firstOrNull { it.id == state.replyTargetId }
    if (replyTarget != null) {
        Surface(color = MaterialTheme.colorScheme.secondaryContainer) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "${replyTarget.author}님에게 답글 작성 중",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { state.replyTargetId = null }) { Text("취소") }
            }
        }
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        OutlinedTextField(
            value = state.input,
            onValueChange = { state.input = it },
            placeholder = { Text(if (replyTarget == null) "댓글을 입력하세요" else "답글을 입력하세요") },
            enabled = !isSubmitting,
            minLines = 1,
            maxLines = 4,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(6.dp))
        IconButton(
            enabled = state.input.isNotBlank() && !isSubmitting && !state.discussion.loading,
            onClick = { scope.launch { state.submit(replyTarget?.id) } },
        ) {
            if (isSubmitting) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
            else Icon(Icons.AutoMirrored.Outlined.Send, "등록")
        }
    }
}

@Composable
private fun CommentDialog(state: CommentSheetState, target: CommentAction) {
    val scope = rememberCoroutineScope()
    val isSubmitting = state.submitting
    var content by remember(target) { mutableStateOf(target.body) }
    val itemName = if (target.replyId == null) "댓글" else "답글"
    AlertDialog(
        onDismissRequest = { if (!isSubmitting) state.select(null) },
        title = { Text(if (target.deleting) "${itemName}을 삭제할까요?" else "$itemName 수정") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (!target.deleting) OutlinedTextField(content, { content = it }, enabled = !isSubmitting, label = { Text("내용") })
                if (target.deleting && target.replyId == null) Text("이 댓글의 답글도 함께 삭제됩니다.")
                state.actionError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        dismissButton = { TextButton(enabled = !isSubmitting, onClick = { state.select(null) }) { Text("취소") } },
        confirmButton = {
            TextButton(
                enabled = !isSubmitting && (target.deleting || content.isNotBlank()),
                onClick = { scope.launch { state.applyAction(target, content) } },
            ) { Text(if (target.deleting) "삭제" else "저장") }
        },
    )
}

@Composable
private fun DiscussionAuthor(
    name: String,
    email: String,
    profileUrl: String,
    enabled: Boolean,
    modifier: Modifier,
    style: TextStyle = MaterialTheme.typography.bodyMedium,
    onMemberClick: (RemoteMember) -> Unit,
) {
    val hasProfile = email.isNotBlank()
    Text(
        name,
        modifier = if (hasProfile) modifier.clickable(
            enabled = enabled,
            onClickLabel = "프로필 열기",
            role = Role.Button,
            onClick = { onMemberClick(RemoteMember(email = email, name = name, profile = profileUrl)) },
        ) else modifier,
        fontWeight = FontWeight.SemiBold,
        color = if (hasProfile) MaterialTheme.colorScheme.primary else LocalContentColor.current,
        textDecoration = if (hasProfile) TextDecoration.Underline else null,
        style = style,
    )
}

@Composable
private fun CommentActions(enabled: Boolean, onSelect: (Boolean) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(enabled = enabled, onClick = { expanded = true }, modifier = Modifier.size(32.dp)) {
            Icon(Icons.Outlined.MoreVert, "댓글 또는 답글 메뉴", modifier = Modifier.size(18.dp))
        }
        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(text = { Text("수정") }, onClick = { expanded = false; onSelect(false) })
            DropdownMenuItem(text = { Text("삭제") }, onClick = { expanded = false; onSelect(true) })
        }
    }
}
