package com.kwanwoo.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.AccountBalance
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kwanwoo.app.data.BoardVisibility
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.MAX_ATTACHMENTS
import com.kwanwoo.app.data.PhotoAttachment
import com.kwanwoo.app.data.rememberPhotoPicker
import com.kwanwoo.app.data.uploadBoardPhotos
import com.kwanwoo.app.generated.resources.Res
import com.kwanwoo.app.generated.resources.login_background
import com.kwanwoo.app.ui.model.Account
import com.kwanwoo.app.ui.model.AppImage
import com.kwanwoo.app.ui.model.PostComment
import com.kwanwoo.app.ui.model.Member
import com.kwanwoo.app.ui.model.Post
import org.jetbrains.compose.resources.painterResource
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun LoginScreen(
    isLoading: Boolean,
    errorMessage: String?,
    onLogin: (String, String) -> Unit,
    onOAuthLogin: (String) -> Unit,
    onRegister: () -> Unit,
    onRecoverAccount: () -> Unit,
    onAppeal: () -> Unit,
) {
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }

    Box(modifier = Modifier.fillMaxSize()) {
        Image(
            painter = painterResource(Res.drawable.login_background),
            contentDescription = null,
            modifier = Modifier.fillMaxSize().alpha(0.34f),
            contentScale = ContentScale.Crop,
        )
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background.copy(alpha = 0.72f)))
        Column(
            modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(28.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                shadowElevation = 18.dp,
            ) {
                Column(modifier = Modifier.padding(26.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text("Kwanwoo APP", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.ExtraBold)
                    Text("사진과 일상을 나누는 공간", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedTextField(
                        value = email,
                        onValueChange = { email = it },
                        label = { Text("이메일") },
                        placeholder = { Text("name@example.com") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("비밀번호") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { passwordVisible = !passwordVisible }) {
                                Icon(if (passwordVisible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, "비밀번호 표시")
                            }
                        },
                    )
                    if (errorMessage != null) {
                        Text(errorMessage, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                    Button(
                        onClick = { onLogin(email, password) },
                        enabled = !isLoading && email.isNotBlank() && password.isNotBlank(),
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                    ) {
                        if (isLoading) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                        else Text("로그인")
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(onClick = onRecoverAccount, enabled = !isLoading) { Text("아이디/비밀번호 찾기") }
                        TextButton(onClick = onRegister, enabled = !isLoading) { Text("회원가입") }
                    }
                    HorizontalDivider()
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(
                            onClick = { onOAuthLogin("google") },
                            enabled = !isLoading,
                            modifier = Modifier.weight(1f),
                        ) { Text("Google") }
                        FilledTonalButton(
                            onClick = { onOAuthLogin("naver") },
                            enabled = !isLoading,
                            modifier = Modifier.weight(1f),
                        ) { Text("Naver") }
                    }
                    TextButton(onClick = onAppeal, enabled = !isLoading) { Text("계정 제재 이의제기") }
                }
            }
        }
    }
}

@Composable
fun FeedScreen(
    contentPadding: PaddingValues,
    posts: List<Post>,
    isLoading: Boolean,
    errorMessage: String?,
    hasMore: Boolean,
    onRefresh: () -> Unit,
    onLoadMore: () -> Unit,
    onLike: (Long) -> Unit,
    onBookmark: (Long) -> Unit,
    onComments: (Long) -> Unit,
    onLikes: (Long) -> Unit,
    onOpen: (Long) -> Unit,
    onAuthorClick: (Post) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(contentPadding),
        contentPadding = PaddingValues(bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item { AppHeader("게시글", trailing = { TextButton(enabled = !isLoading, onClick = onRefresh) { Text("새로고침") } }) }
        if (isLoading && posts.isEmpty()) {
            item { Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
        }
        if (errorMessage != null) {
            item {
                Column(Modifier.fillMaxWidth().padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(errorMessage, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
                    TextButton(onClick = onRefresh) { Text("다시 시도") }
                }
            }
        }
        if (!isLoading && errorMessage == null && posts.isEmpty()) item {
            Text("표시할 게시글이 없습니다", Modifier.padding(24.dp))
        }
        items(posts, key = { it.id }) { post ->
            PostCard(
                post = post,
                onLike = { onLike(post.id) },
                onBookmark = { onBookmark(post.id) },
                onComments = { onComments(post.id) },
                onLikes = { onLikes(post.id) },
                onAuthorClick = { onAuthorClick(post) },
                onOpen = { onOpen(post.id) },
                modifier = Modifier.padding(horizontal = 14.dp),
            )
        }
        if (hasMore) item {
            TextButton(enabled = !isLoading, onClick = onLoadMore, modifier = Modifier.fillMaxWidth()) {
                Text(if (isLoading) "불러오는 중…" else "더 보기")
            }
        }
    }
}

@Composable
private fun PostCard(
    post: Post,
    onLike: () -> Unit,
    onBookmark: () -> Unit,
    onComments: () -> Unit,
    onLikes: () -> Unit,
    onAuthorClick: () -> Unit,
    modifier: Modifier = Modifier,
    onOpen: (() -> Unit)? = null,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 3.dp),
    ) {
        Column {
            Row(
                modifier = Modifier.fillMaxWidth().padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Avatar(
                    post.author,
                    Modifier.size(44.dp).clickable(onClick = onAuthorClick),
                    imageUrl = post.profileUrl,
                )
                Column(modifier = Modifier.padding(start = 10.dp).weight(1f)) {
                    Text(
                        post.author,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.clickable(onClick = onAuthorClick),
                    )
                }
                if (post.visibility == BoardVisibility.PRIVATE) {
                    Text("팔로워 공개", style = MaterialTheme.typography.labelSmall)
                }
            }
            if (post.images.isNotEmpty()) {
                val pagerState = rememberPagerState(pageCount = { post.images.size })
                Box(modifier = Modifier.fillMaxWidth().aspectRatio(1f).background(Color(0xFF0F172A))) {
                    HorizontalPager(state = pagerState, modifier = Modifier.fillMaxSize()) { page ->
                        AppImageContent(post.images[page], "게시글 이미지 ${page + 1}", Modifier.fillMaxSize())
                    }
                    if (post.images.size > 1) {
                        Surface(
                            modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp),
                            color = Color.Black.copy(alpha = 0.65f),
                            shape = CircleShape,
                        ) {
                            Text("${pagerState.currentPage + 1} / ${post.images.size}", color = Color.White, modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp), fontSize = 12.sp)
                        }
                    }
                }
            }
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onLike, modifier = Modifier.size(38.dp)) {
                        Icon(
                            if (post.liked) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                            "좋아요",
                            tint = if (post.liked) Color(0xFFEF4444) else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    IconButton(onClick = onComments, modifier = Modifier.size(38.dp)) { Icon(Icons.Outlined.ChatBubbleOutline, "댓글") }
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = onBookmark) {
                        Icon(
                            if (post.bookmarked) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
                            if (post.bookmarked) "북마크 해제" else "북마크 추가",
                        )
                    }
                }
                Text(
                    "좋아요 ${post.likeCount}개",
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.clickable(onClick = onLikes),
                )
                if (onOpen == null) {
                    Text(post.content)
                } else {
                    Text(post.content, maxLines = 6, overflow = TextOverflow.Ellipsis, modifier = Modifier.clickable(onClick = onOpen))
                }
                Text("댓글 ${post.commentCount}개 모두 보기", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.clickable(onClick = onComments))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(post.date, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                    if (onOpen != null) TextButton(onClick = onOpen) { Text("상세 보기") }
                }
            }
        }
    }
}

@Composable
internal fun PostDetailScreen(
    post: Post?,
    isLoading: Boolean,
    errorMessage: String?,
    canManage: Boolean,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onLike: () -> Unit,
    onBookmark: () -> Unit,
    onComments: () -> Unit,
    onLikes: () -> Unit,
    onAuthorClick: () -> Unit,
    onPrevious: (() -> Unit)?,
    onNext: (() -> Unit)?,
    onEdit: suspend (String, BoardVisibility) -> String?,
    onDelete: suspend () -> String?,
    onReport: (() -> Unit)?,
) {
    val scope = rememberCoroutineScope()
    var editing by remember(post?.id) { mutableStateOf(false) }
    var deleting by remember(post?.id) { mutableStateOf(false) }
    var saving by remember(post?.id) { mutableStateOf(false) }
    var actionError by remember(post?.id) { mutableStateOf<String?>(null) }

    LazyColumn(Modifier.fillMaxSize().safeDrawingPadding(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            AppHeader(
                title = "게시글 상세",
                leading = { IconButton(enabled = !saving, onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "뒤로") } },
                trailing = {
                    if (canManage) Row {
                        IconButton(onClick = { actionError = null; editing = true }) { Icon(Icons.Outlined.Edit, "게시글 수정") }
                        IconButton(onClick = { actionError = null; deleting = true }) { Icon(Icons.Outlined.DeleteOutline, "게시글 삭제") }
                    }
                    if (onReport != null) TextButton(onClick = onReport) { Text("신고") }
                },
            )
        }
        if (isLoading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (errorMessage != null) item {
            Column(Modifier.padding(20.dp)) {
                Text(errorMessage, color = MaterialTheme.colorScheme.error)
                TextButton(onClick = onRetry) { Text("다시 시도") }
            }
        }
        if (post != null) item {
            PostCard(
                post, onLike, onBookmark, onComments, onLikes, onAuthorClick,
                modifier = Modifier.padding(horizontal = 14.dp),
            )
            if (onPrevious != null || onNext != null) {
                Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = { onPrevious?.invoke() }, enabled = onPrevious != null) { Text("이전 글") }
                    TextButton(onClick = { onNext?.invoke() }, enabled = onNext != null) { Text("다음 글") }
                }
            }
        }
    }

    if (editing && post != null) {
        var content by remember { mutableStateOf(post.content) }
        var visibility by remember { mutableStateOf(post.visibility) }
        AlertDialog(
            onDismissRequest = { if (!saving) editing = false },
            title = { Text("게시글 수정") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    OutlinedTextField(content, { content = it }, label = { Text("내용") }, enabled = !saving)
                    BoardVisibilityPicker(visibility, !saving) { visibility = it }
                    actionError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            dismissButton = { TextButton(enabled = !saving, onClick = { editing = false }) { Text("취소") } },
            confirmButton = { TextButton(enabled = !saving && content.isNotBlank(), onClick = {
                if (!saving) scope.launch {
                    saving = true
                    try {
                        actionError = onEdit(content, visibility)
                        if (actionError == null) editing = false
                    } finally {
                        saving = false
                    }
                }
            }) { Text("저장") } },
        )
    }
    if (deleting) AlertDialog(
        onDismissRequest = { if (!saving) deleting = false },
        title = { Text("게시글을 삭제할까요?") },
        text = actionError?.let { { Text(it, color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(enabled = !saving, onClick = { deleting = false }) { Text("취소") } },
        confirmButton = { TextButton(enabled = !saving, onClick = {
            if (!saving) scope.launch {
                saving = true
                try {
                    actionError = onDelete()
                    if (actionError == null) deleting = false
                } finally {
                    saving = false
                }
            }
        }) { Text("삭제") } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FavoriteBottomSheet(
    members: List<Member>,
    isLoading: Boolean,
    errorMessage: String?,
    onDismiss: () -> Unit,
    onMemberClick: (Member) -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(modifier = Modifier.fillMaxWidth().fillMaxHeight(0.65f)) {
            Text(
                "좋아요",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
            )
            HorizontalDivider()
            when {
                isLoading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                errorMessage != null -> Box(
                    Modifier.fillMaxSize().padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(errorMessage, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
                }
                members.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("아직 좋아요를 누른 회원이 없습니다", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                else -> LazyColumn(contentPadding = PaddingValues(vertical = 8.dp)) {
                    items(members, key = { it.email }) { member ->
                        Row(
                            modifier = Modifier.fillMaxWidth()
                                .clickable { onMemberClick(member) }
                                .padding(horizontal = 18.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Avatar(member.name, Modifier.size(46.dp), Color(member.color), member.profileUrl)
                            Text(
                                member.name,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(start = 12.dp),
                            )
                        }
                        HorizontalDivider(modifier = Modifier.padding(start = 76.dp))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CommentBottomSheet(
    comments: List<PostComment>,
    isLoading: Boolean,
    errorMessage: String?,
    memberEmail: String?,
    isAdmin: Boolean,
    onDismiss: () -> Unit,
    onReload: () -> Unit,
    onAddComment: suspend (String) -> Boolean,
    onAddReply: suspend (Long, String) -> Boolean,
    onToggleReplies: (Long) -> Unit,
    onChangeItem: suspend (commentId: Long, replyId: Long?, newContent: String?) -> String?,
    onReport: (PostComment) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var input by remember { mutableStateOf("") }
    var replyTargetId by remember { mutableStateOf<Long?>(null) }
    var replyTargetName by remember { mutableStateOf<String?>(null) }
    var isSubmitting by remember { mutableStateOf(false) }
    var action by remember { mutableStateOf<CommentAction?>(null) }
    var actionError by remember { mutableStateOf<String?>(null) }

    ModalBottomSheet(onDismissRequest = { if (!isSubmitting && action == null) onDismiss() }) {
        Column(modifier = Modifier.fillMaxWidth().fillMaxHeight(0.82f).imePadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("댓글", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(enabled = !isLoading && !isSubmitting, onClick = onReload) { Text("새로고침") }
            }
            HorizontalDivider()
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
                    else -> LazyColumn(contentPadding = PaddingValues(vertical = 8.dp)) {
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
                        items(comments, key = { it.id }) { comment ->
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.Top,
                            ) {
                                Avatar(comment.author, Modifier.size(42.dp), imageUrl = comment.profileUrl)
                                Column(modifier = Modifier.padding(start = 11.dp).weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(comment.author, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                        if (isAdmin || comment.authorEmail == memberEmail) {
                                            CommentActions(enabled = !isSubmitting, onSelect = { deleting ->
                                                actionError = null
                                                action = CommentAction(comment.id, null, comment.body, deleting)
                                            })
                                        }
                                        if (comment.authorEmail != memberEmail) {
                                            TextButton(enabled = !isSubmitting, onClick = { onReport(comment) }) { Text("신고") }
                                        }
                                    }
                                    Text(comment.body, modifier = Modifier.padding(top = 3.dp))
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        TextButton(
                                            onClick = {
                                                replyTargetId = comment.id
                                                replyTargetName = comment.author
                                            },
                                            contentPadding = PaddingValues(horizontal = 0.dp, vertical = 2.dp),
                                        ) { Text("답글 달기", style = MaterialTheme.typography.labelMedium) }
                                        if (comment.replyCount > 0) {
                                            TextButton(
                                                onClick = { onToggleReplies(comment.id) },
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
                                    if (comment.repliesExpanded) {
                                        comment.replies.forEach { reply ->
                                            Row(
                                                modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                                                verticalAlignment = Alignment.Top,
                                            ) {
                                                Avatar(reply.author, Modifier.size(32.dp), imageUrl = reply.profileUrl)
                                                Column(modifier = Modifier.padding(start = 8.dp).weight(1f)) {
                                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                                        Text(reply.author, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                                                        if (isAdmin || reply.authorEmail == memberEmail) {
                                                            CommentActions(enabled = !isSubmitting, onSelect = { deleting ->
                                                                actionError = null
                                                                action = CommentAction(comment.id, reply.id, reply.body, deleting)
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
                                    }
                                }
                            }
                            HorizontalDivider(modifier = Modifier.padding(start = 71.dp))
                        }
                    }
                }
            }

            if (replyTargetId != null) {
                Surface(color = MaterialTheme.colorScheme.secondaryContainer) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "${replyTargetName.orEmpty()}님에게 답글 작성 중",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = {
                            replyTargetId = null
                            replyTargetName = null
                        }) { Text("취소") }
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    placeholder = { Text(if (replyTargetId == null) "댓글을 입력하세요" else "답글을 입력하세요") },
                    enabled = !isSubmitting,
                    minLines = 1,
                    maxLines = 4,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(6.dp))
                IconButton(
                    enabled = input.isNotBlank() && !isSubmitting && !isLoading,
                    onClick = {
                        val text = input
                        val targetId = replyTargetId
                        if (!isSubmitting) scope.launch {
                            isSubmitting = true
                            try {
                                val success = if (targetId == null) onAddComment(text) else onAddReply(targetId, text)
                                if (success) {
                                    input = ""
                                    replyTargetId = null
                                    replyTargetName = null
                                }
                            } finally {
                                isSubmitting = false
                            }
                        }
                    },
                ) {
                    if (isSubmitting) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                    else Icon(Icons.AutoMirrored.Outlined.Send, "등록")
                }
            }
        }
    }

    action?.let { target ->
        var content by remember(target) { mutableStateOf(target.body) }
        val itemName = if (target.replyId == null) "댓글" else "답글"
        AlertDialog(
            onDismissRequest = { if (!isSubmitting) action = null },
            title = { Text(if (target.deleting) "${itemName}을 삭제할까요?" else "$itemName 수정") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (!target.deleting) OutlinedTextField(content, { content = it }, enabled = !isSubmitting, label = { Text("내용") })
                    if (target.deleting && target.replyId == null) Text("이 댓글의 답글도 함께 삭제됩니다.")
                    actionError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            dismissButton = { TextButton(enabled = !isSubmitting, onClick = { action = null }) { Text("취소") } },
            confirmButton = {
                TextButton(enabled = !isSubmitting && (target.deleting || content.isNotBlank()), onClick = {
                    if (!isSubmitting) scope.launch {
                        isSubmitting = true
                        try {
                            actionError = onChangeItem(target.commentId, target.replyId, content.takeUnless { target.deleting })
                            if (actionError == null) {
                                if (target.deleting && target.replyId == null && replyTargetId == target.commentId) {
                                    replyTargetId = null
                                    replyTargetName = null
                                }
                                action = null
                            }
                        } finally {
                            isSubmitting = false
                        }
                    }
                }) { Text(if (target.deleting) "삭제" else "저장") }
            },
        )
    }
}

private data class CommentAction(val commentId: Long, val replyId: Long?, val body: String, val deleting: Boolean)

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

@Composable
private fun AppImageContent(image: AppImage, description: String, modifier: Modifier = Modifier) {
    if (!image.remoteUrl.isNullOrBlank()) {
        AsyncImage(
            model = image.remoteUrl,
            contentDescription = description,
            modifier = modifier,
            contentScale = ContentScale.Crop,
        )
    } else if (image.resource != null) {
        Image(
            painter = painterResource(image.resource),
            contentDescription = description,
            modifier = modifier,
            contentScale = ContentScale.Crop,
        )
    }
}

@Composable
fun MemberSearchScreen(
    contentPadding: PaddingValues,
    onSearch: suspend (String) -> List<com.kwanwoo.app.ui.model.Member>,
    onMemberClick: (com.kwanwoo.app.ui.model.Member) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var members by remember { mutableStateOf(emptyList<com.kwanwoo.app.ui.model.Member>()) }
    var isLoading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(query) {
        if (query.isBlank()) {
            members = emptyList()
            errorMessage = null
            return@LaunchedEffect
        }
        delay(350)
        isLoading = true
        errorMessage = null
        runCatching { onSearch(query) }
            .onSuccess { members = it }
            .onFailure { errorMessage = it.message ?: "회원 검색에 실패했습니다" }
        isLoading = false
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(contentPadding),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item { AppHeader("Member Search", "닉네임에 검색어가 포함된 회원을 찾습니다.") }
        item {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("닉네임 검색") },
                leadingIcon = { Icon(Icons.Outlined.Search, null) },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
            )
        }
        if (isLoading) item { Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
        if (errorMessage != null) item { Text(errorMessage!!, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(12.dp)) }
        items(members) { member ->
            Surface(
                modifier = Modifier.fillMaxWidth().clickable { onMemberClick(member) },
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(16.dp),
                tonalElevation = 2.dp,
            ) {
                Row(modifier = Modifier.padding(15.dp), verticalAlignment = Alignment.CenterVertically) {
                    Avatar(member.name, Modifier.size(56.dp), Color(member.color), member.profileUrl)
                    Column(modifier = Modifier.padding(start = 13.dp).weight(1f)) {
                        Text(member.name, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
internal fun WriteScreen(
    contentPadding: PaddingValues,
    name: String,
    profileUrl: String,
    api: KwanwooApi,
    onPublished: (Long) -> Unit,
    onUnauthorized: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var content by remember { mutableStateOf("") }
    var visibility by remember { mutableStateOf(BoardVisibility.PUBLIC) }
    var publishing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var postedId by remember { mutableStateOf<Long?>(null) }
    var uploadAttempted by remember { mutableStateOf(false) }
    val photos = remember { mutableStateListOf<PhotoAttachment>() }
    val pickPhotos = rememberPhotoPicker(MAX_ATTACHMENTS - photos.size) { selection ->
        val available = if (publishing || postedId != null) 0 else MAX_ATTACHMENTS - photos.size
        photos.addAll(selection.photos.take(available))
        selection.photos.drop(available).forEach(PhotoAttachment::discard)
        error = selection.error
    }
    DisposableEffect(photos) { onDispose { photos.forEach(PhotoAttachment::discard) } }
    Column(
        modifier = Modifier.fillMaxSize().padding(contentPadding).imePadding().verticalScroll(rememberScrollState()),
    ) {
        AppHeader(
            title = "게시글 작성",
            trailing = {
                Button(enabled = !publishing && content.isNotBlank(), onClick = {
                    if (!publishing) scope.launch {
                        publishing = true
                        error = null
                        try {
                            val id = postedId ?: api.writePost(content, visibility).also { postedId = it }
                            if (photos.isNotEmpty()) {
                                val retrying = uploadAttempted
                                uploadAttempted = true
                                api.uploadBoardPhotos(id, photos.toList(), retrying)
                            }
                            onPublished(id)
                        } catch (exception: Exception) {
                            val fallback = if (postedId == null) "게시글을 작성하지 못했습니다" else "게시글에 사진을 올리지 못했습니다"
                            error = exception.requestError(fallback, onUnauthorized)
                        } finally {
                            publishing = false
                        }
                    }
                }) { Text(if (publishing) "게시 중…" else if (postedId != null) "다시 시도" else "게시") }
            },
        )
        Column(modifier = Modifier.padding(horizontal = 18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Avatar(name, Modifier.size(48.dp), imageUrl = profileUrl)
                Text(name, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 12.dp))
            }
            OutlinedTextField(
                value = content,
                onValueChange = { content = it },
                enabled = !publishing && postedId == null,
                modifier = Modifier.fillMaxWidth().height(170.dp),
                label = { Text("내용") },
                shape = RoundedCornerShape(18.dp),
            )
            BoardVisibilityPicker(visibility, !publishing && postedId == null) { visibility = it }
            AttachmentPreviews(photos, !publishing && postedId == null) { photo ->
                photos.remove(photo)
                photo.discard()
            }
            if (postedId == null) {
                OutlinedButton(onClick = pickPhotos, enabled = !publishing && photos.size < MAX_ATTACHMENTS) {
                    Icon(Icons.Outlined.AddPhotoAlternate, null)
                    Spacer(Modifier.width(8.dp))
                    Text("사진 첨부 ${photos.size}/$MAX_ATTACHMENTS")
                }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            postedId?.takeIf { !publishing }?.let { id ->
                TextButton(onClick = { onPublished(id) }) { Text("등록된 게시글 보기") }
            }
        }
    }
}

@Composable
private fun BoardVisibilityPicker(selected: BoardVisibility, enabled: Boolean, onSelect: (BoardVisibility) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected == BoardVisibility.PUBLIC, { onSelect(BoardVisibility.PUBLIC) }, enabled = enabled, label = { Text("공개") })
        FilterChip(selected == BoardVisibility.PRIVATE, { onSelect(BoardVisibility.PRIVATE) }, enabled = enabled, label = { Text("팔로워 공개") })
    }
}

@Composable
fun ChatListScreen(
    contentPadding: PaddingValues,
    rooms: List<com.kwanwoo.app.ui.model.ChatRoom>,
    isLoading: Boolean,
    errorMessage: String?,
    onRetry: () -> Unit,
    onOpenRoom: (com.kwanwoo.app.ui.model.ChatRoom) -> Unit,
    onCreateRoom: () -> Unit,
    onJoinRoom: () -> Unit,
) {
    LazyColumn(modifier = Modifier.fillMaxSize().padding(contentPadding)) {
        item {
            AppHeader("채팅", trailing = {
                Row {
                    TextButton(onClick = onJoinRoom) { Text("참여") }
                    TextButton(onClick = onCreateRoom) { Text("방 만들기") }
                }
            })
        }
        if (!isLoading && errorMessage == null && rooms.isEmpty()) item {
            Text("참여 중인 채팅방이 없습니다", modifier = Modifier.padding(20.dp))
        }
        if (isLoading) item { Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
        if (errorMessage != null) item {
            Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(errorMessage, color = MaterialTheme.colorScheme.error)
                TextButton(onClick = onRetry) { Text("다시 시도") }
            }
        }
        items(rooms, key = { it.roomId }) { room ->
            Row(
                modifier = Modifier.fillMaxWidth().clickable { onOpenRoom(room) }.padding(horizontal = 18.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Avatar(room.name, Modifier.size(62.dp), Color(room.color), room.profileUrl)
                Column(modifier = Modifier.padding(start = 13.dp).weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(room.name, fontWeight = FontWeight.Bold)
                    Text(room.message, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(room.time, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (room.unread > 0) {
                        Surface(color = MaterialTheme.colorScheme.error, shape = CircleShape) {
                            Text(room.unread.coerceAtMost(99).toString(), color = Color.White, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                        }
                    }
                }
            }
            HorizontalDivider(modifier = Modifier.padding(start = 94.dp))
        }
    }
}

@Composable
fun ProfileScreen(
    contentPadding: PaddingValues,
    name: String,
    email: String,
    profileUrl: String,
    onOpenPosts: () -> Unit,
    onOpenTodos: () -> Unit,
    onOpenMemos: () -> Unit,
    onOpenBookmarks: () -> Unit,
    onOpenAccount: () -> Unit,
    additionalActions: @Composable () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(contentPadding),
        contentPadding = PaddingValues(bottom = 20.dp),
    ) {
        item { AppHeader("내 프로필") }
        item {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Avatar(name, Modifier.size(96.dp), imageUrl = profileUrl)
                Text(name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                if (email.isNotBlank()) Text(email, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onOpenPosts, enabled = email.isNotBlank(), modifier = Modifier.fillMaxWidth()) { Text("내 게시글") }
                FilledTonalButton(onClick = onOpenTodos, modifier = Modifier.fillMaxWidth()) { Text("할 일") }
                FilledTonalButton(onClick = onOpenMemos, modifier = Modifier.fillMaxWidth()) { Text("개인 메모") }
                OutlinedButton(onClick = onOpenBookmarks, modifier = Modifier.fillMaxWidth()) { Text("저장한 게시글") }
                OutlinedButton(onClick = onOpenAccount, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Outlined.AccountBalance, null)
                    Spacer(Modifier.width(8.dp))
                    Text("계좌 조회")
                }
                additionalActions()
            }
        }
    }
}

@Composable
fun MemberDetailScreen(
    memberName: String,
    profileUrl: String,
    posts: List<Post>,
    postCount: Long?,
    isLoading: Boolean,
    errorMessage: String?,
    onBack: () -> Unit,
    onOpenPost: (Long) -> Unit,
    onChat: (() -> Unit)?,
    isOpeningChat: Boolean,
    additionalActions: @Composable () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().safeDrawingPadding(),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        item {
            AppHeader(
                title = "회원 상세",
                leading = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "뒤로") } },
            )
        }
        item {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Avatar(memberName, Modifier.size(96.dp), imageUrl = profileUrl)
                Text(memberName, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                postCount?.let { Text("게시글 ${it}개", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                if (onChat != null) {
                    OutlinedButton(onClick = onChat, enabled = !isOpeningChat) {
                        Text(if (isOpeningChat) "채팅 여는 중…" else "1:1 채팅")
                    }
                }
                additionalActions()
            }
        }
        if (isLoading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (errorMessage != null) item {
            Text(errorMessage, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(20.dp))
        }
        if (!isLoading && errorMessage == null && posts.isEmpty()) item {
            Text("표시할 게시글이 없습니다", modifier = Modifier.padding(20.dp))
        }
        items(posts, key = { it.id }) { post ->
            Row(
                modifier = Modifier.fillMaxWidth().clickable { onOpenPost(post.id) }.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                post.images.firstOrNull()?.let { image ->
                    AppImageContent(image, "게시글 사진", Modifier.size(64.dp).clip(RoundedCornerShape(8.dp)))
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(post.content, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(post.date, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            HorizontalDivider(Modifier.padding(horizontal = 16.dp))
        }
    }
}

@Composable
fun AccountScreen(
    contentPadding: PaddingValues,
    accounts: List<Account>,
    isLoading: Boolean,
    errorMessage: String?,
    onRetry: () -> Unit,
    onBack: () -> Unit,
    onOpenHistory: (Account) -> Unit,
    onOpenManagement: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(contentPadding),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            AppHeader(
                "계좌 조회",
                leading = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "뒤로") } },
                trailing = { TextButton(onClick = onOpenManagement) { Text("계좌 관리") } },
            )
        }
        if (isLoading) item { Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
        if (errorMessage != null) item {
            Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(errorMessage, color = MaterialTheme.colorScheme.error)
                TextButton(onClick = onRetry) { Text("다시 시도") }
            }
        }
        if (!isLoading && errorMessage == null && accounts.isEmpty()) item { Text("등록된 계좌가 없습니다", Modifier.padding(16.dp)) }
        items(accounts, key = { it.number }) { account -> AccountCard(account, onOpenHistory = { onOpenHistory(account) }) }
        item { Spacer(Modifier.height(18.dp)) }
    }
}

@Composable
private fun AccountCard(account: Account, onOpenHistory: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(17.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp,
    ) {
        Column(Modifier.padding(17.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text(account.name, fontWeight = FontWeight.Bold)
                    Surface(color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f), shape = CircleShape, modifier = Modifier.padding(top = 6.dp)) {
                        Text(account.type, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp))
                    }
                }
                Text(account.amount, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold)
            }
            Text(account.number, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(account.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedButton(onClick = onOpenHistory, modifier = Modifier.fillMaxWidth()) { Text("거래 내역") }
        }
    }
}
