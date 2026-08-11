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
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.AccountBalance
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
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
import com.kwanwoo.app.generated.resources.Res
import com.kwanwoo.app.generated.resources.feed_city
import com.kwanwoo.app.generated.resources.feed_memory
import com.kwanwoo.app.generated.resources.feed_profile
import com.kwanwoo.app.generated.resources.login_background
import com.kwanwoo.app.ui.model.Account
import com.kwanwoo.app.ui.model.AppImage
import com.kwanwoo.app.ui.model.PostComment
import com.kwanwoo.app.ui.model.ChatMessage
import com.kwanwoo.app.ui.model.Member
import com.kwanwoo.app.ui.model.Post
import org.jetbrains.compose.resources.DrawableResource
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
                        TextButton(onClick = {}) { Text("아이디/비밀번호 찾기") }
                        TextButton(onClick = {}) { Text("회원가입") }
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
    onRetry: () -> Unit,
    onLike: (Int) -> Unit,
    comments: List<PostComment>,
    commentsOpen: Boolean,
    commentsLoading: Boolean,
    commentsError: String?,
    favoriteMembers: List<Member>,
    favoritesOpen: Boolean,
    favoritesLoading: Boolean,
    favoritesError: String?,
    onComments: (Int) -> Unit,
    onDismissComments: () -> Unit,
    onAddComment: suspend (String) -> Boolean,
    onAddReply: suspend (Long, String) -> Boolean,
    onToggleReplies: (Long) -> Unit,
    onLikes: (Int) -> Unit,
    onDismissFavorites: () -> Unit,
    onFavoriteMemberClick: (Member) -> Unit,
    onAuthorClick: (Post) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(contentPadding),
        contentPadding = PaddingValues(bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item { AppHeader("게시글", "오늘의 새로운 이야기를 확인해보세요") }
        if (isLoading && posts.isEmpty()) {
            item { Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
        }
        if (errorMessage != null && posts.isEmpty()) {
            item {
                Column(Modifier.fillMaxWidth().padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(errorMessage, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
                    TextButton(onClick = onRetry) { Text("다시 시도") }
                }
            }
        }
        items(posts, key = { it.id }) { post ->
            PostCard(
                post = post,
                onLike = { onLike(post.id) },
                onComments = { onComments(post.id) },
                onLikes = { onLikes(post.id) },
                onAuthorClick = { onAuthorClick(post) },
                modifier = Modifier.padding(horizontal = 14.dp),
            )
        }
    }

    if (commentsOpen) {
        CommentBottomSheet(
            comments = comments,
            isLoading = commentsLoading,
            errorMessage = commentsError,
            onDismiss = onDismissComments,
            onAddComment = onAddComment,
            onAddReply = onAddReply,
            onToggleReplies = onToggleReplies,
        )
    }
    if (favoritesOpen) {
        FavoriteBottomSheet(
            members = favoriteMembers,
            isLoading = favoritesLoading,
            errorMessage = favoritesError,
            onDismiss = onDismissFavorites,
            onMemberClick = onFavoriteMemberClick,
        )
    }
}

@Composable
private fun PostCard(
    post: Post,
    onLike: () -> Unit,
    onComments: () -> Unit,
    onLikes: () -> Unit,
    onAuthorClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val pagerState = rememberPagerState(pageCount = { post.images.size })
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
            }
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
                    TextButton(onClick = {}) {
                        Icon(Icons.Outlined.Flag, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("신고")
                    }
                }
                Text(
                    "좋아요 ${post.likeCount}개",
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.clickable(onClick = onLikes),
                )
                Text(buildString { append(post.author); append("  "); append(post.content) })
                Text("댓글 ${post.commentCount}개 모두 보기", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.clickable(onClick = onComments))
                Text(post.date, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FavoriteBottomSheet(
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
private fun CommentBottomSheet(
    comments: List<PostComment>,
    isLoading: Boolean,
    errorMessage: String?,
    onDismiss: () -> Unit,
    onAddComment: suspend (String) -> Boolean,
    onAddReply: suspend (Long, String) -> Boolean,
    onToggleReplies: (Long) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var input by remember { mutableStateOf("") }
    var replyTargetId by remember { mutableStateOf<Long?>(null) }
    var replyTargetName by remember { mutableStateOf<String?>(null) }
    var isSubmitting by remember { mutableStateOf(false) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(modifier = Modifier.fillMaxWidth().fillMaxHeight(0.82f).imePadding()) {
            Text(
                "댓글",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
            )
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
                                        Text(comment.author, fontWeight = FontWeight.Bold)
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
                                                    Text(reply.author, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodySmall)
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
                    enabled = input.isNotBlank() && !isSubmitting,
                    onClick = {
                        val text = input
                        val targetId = replyTargetId
                        scope.launch {
                            isSubmitting = true
                            val success = if (targetId == null) onAddComment(text) else onAddReply(targetId, text)
                            if (success) {
                                input = ""
                                replyTargetId = null
                                replyTargetName = null
                            }
                            isSubmitting = false
                        }
                    },
                ) {
                    if (isSubmitting) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                    else Icon(Icons.AutoMirrored.Outlined.Send, "등록")
                }
            }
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
    } else {
        Image(
            painter = painterResource(image.resource ?: Res.drawable.feed_city),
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
                    OutlinedButton(onClick = {}) { Text("팔로우") }
                }
            }
        }
    }
}

@Composable
fun WriteScreen(contentPadding: PaddingValues, onPublish: (String) -> Unit) {
    var content by remember { mutableStateOf("") }
    var hasImage by remember { mutableStateOf(true) }
    Column(
        modifier = Modifier.fillMaxSize().padding(contentPadding).verticalScroll(rememberScrollState()),
    ) {
        AppHeader(
            title = "게시글 작성",
            subtitle = "사진과 이야기를 공유해보세요",
            trailing = { Button(onClick = { if (content.isNotBlank()) onPublish(content) }, enabled = content.isNotBlank()) { Text("공유") } },
        )
        Column(modifier = Modifier.padding(horizontal = 18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Avatar("관우", Modifier.size(48.dp))
                Column(Modifier.padding(start = 12.dp)) {
                    Text("관우", fontWeight = FontWeight.Bold)
                }
            }
            OutlinedTextField(
                value = content,
                onValueChange = { content = it },
                modifier = Modifier.fillMaxWidth().height(170.dp),
                placeholder = { Text("무슨 생각을 하고 계신가요?") },
                shape = RoundedCornerShape(18.dp),
            )
            if (hasImage) {
                Box(Modifier.fillMaxWidth().aspectRatio(1.55f).clip(RoundedCornerShape(18.dp))) {
                    Image(painterResource(Res.drawable.feed_city), "선택한 사진", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    IconButton(
                        onClick = { hasImage = false },
                        modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).background(Color.Black.copy(alpha = 0.55f), CircleShape),
                    ) { Icon(Icons.Outlined.DeleteOutline, "사진 삭제", tint = Color.White) }
                }
            }
            OutlinedButton(onClick = { hasImage = true }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Outlined.AddPhotoAlternate, null)
                Spacer(Modifier.width(8.dp))
                Text(if (hasImage) "사진 추가" else "사진 선택")
            }
        }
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
) {
    LazyColumn(modifier = Modifier.fillMaxSize().padding(contentPadding)) {
        item { AppHeader("채팅", "최근 대화를 이어가세요") }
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
fun ChatRoomScreen(roomName: String, messages: List<ChatMessage>, onBack: () -> Unit, onSend: (String) -> Unit) {
    var input by remember { mutableStateOf("") }
    Column(modifier = Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
        AppHeader(
            title = roomName,
            subtitle = "채팅방",
            leading = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "뒤로") } },
            trailing = { IconButton(onClick = {}) { Icon(Icons.Outlined.Call, "음성 통화") } },
        )
        HorizontalDivider()
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(messages, key = { it.id }) { message -> MessageBubble(message) }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(10.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            IconButton(onClick = {}) { Icon(Icons.Outlined.Image, "이미지 첨부") }
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text("메시지 입력") },
                maxLines = 4,
                shape = RoundedCornerShape(22.dp),
            )
            IconButton(onClick = { if (input.isNotBlank()) { onSend(input); input = "" } }) {
                Icon(Icons.AutoMirrored.Outlined.Send, "전송", tint = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
private fun MessageBubble(message: ChatMessage) {
    if (message.deleted) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = CircleShape) {
                Text(message.body, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        return
    }
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = if (message.mine) Arrangement.End else Arrangement.Start) {
        if (!message.mine) Avatar(message.sender, Modifier.size(32.dp), Color(0xFFDB2777))
        Column(
            modifier = Modifier.padding(horizontal = 7.dp).fillMaxWidth(0.72f),
            horizontalAlignment = if (message.mine) Alignment.End else Alignment.Start,
        ) {
            if (!message.mine) Text(message.sender, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
            Row(verticalAlignment = Alignment.Top) {
                Surface(
                    color = if (message.mine) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Text(
                        message.body,
                        modifier = Modifier.padding(horizontal = 13.dp, vertical = 10.dp),
                        color = if (message.mine) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                    )
                }
                IconButton(onClick = {}, modifier = Modifier.size(28.dp)) { Icon(Icons.Outlined.MoreVert, "메시지 메뉴", modifier = Modifier.size(18.dp)) }
            }
            Text(
                buildString { append(message.time); if (message.edited) append(" · 수정됨") },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun NotificationScreen(
    contentPadding: PaddingValues,
    notifications: List<com.kwanwoo.app.ui.model.AppNotification>,
    isLoading: Boolean,
    errorMessage: String?,
    onRetry: () -> Unit,
    onMarkAsRead: (Long) -> Unit,
    onMarkAllAsRead: () -> Unit,
) {
    LazyColumn(modifier = Modifier.fillMaxSize().padding(contentPadding)) {
        item {
            AppHeader(
                "알림",
                "좋아요, 댓글과 서비스 알림",
                trailing = { TextButton(onClick = onMarkAllAsRead) { Text("모두 읽음") } },
            )
        }
        if (isLoading) item { Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
        if (errorMessage != null) item {
            Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(errorMessage, color = MaterialTheme.colorScheme.error)
                TextButton(onClick = onRetry) { Text("다시 시도") }
            }
        }
        items(notifications.size) { index ->
            val notification = notifications[index]
            Row(
                modifier = Modifier.fillMaxWidth()
                    .background(if (notification.isRead) Color.Transparent else MaterialTheme.colorScheme.primary.copy(alpha = 0.08f))
                    .clickable { onMarkAsRead(notification.id) }
                    .padding(horizontal = 18.dp, vertical = 15.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Box(Modifier.padding(top = 7.dp).size(9.dp).background(if (notification.isRead) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.primary, CircleShape))
                Column(modifier = Modifier.padding(start = 13.dp).weight(1f)) {
                    Text(notification.title, fontWeight = FontWeight.Bold)
                    Text(notification.body, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(notification.time, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 5.dp))
                }
            }
            HorizontalDivider(modifier = Modifier.padding(start = 40.dp))
        }
    }
}

@Composable
fun ProfileScreen(
    contentPadding: PaddingValues,
    name: String,
    profileUrl: String,
    onOpenAccount: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val images = listOf(Res.drawable.feed_city, Res.drawable.feed_profile, Res.drawable.feed_memory, Res.drawable.feed_memory, Res.drawable.feed_city, Res.drawable.feed_profile)
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(contentPadding),
        contentPadding = PaddingValues(bottom = 20.dp),
    ) {
        item {
            AppHeader(
                "내 프로필",
                trailing = {
                    Box {
                        IconButton(onClick = { menuOpen = true }) { Icon(Icons.Outlined.MoreVert, "프로필 메뉴") }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(text = { Text("내 일기") }, onClick = { menuOpen = false })
                            DropdownMenuItem(text = { Text("계좌 조회") }, leadingIcon = { Icon(Icons.Outlined.AccountBalance, null) }, onClick = { menuOpen = false; onOpenAccount() })
                            DropdownMenuItem(text = { Text("Secret") }, onClick = { menuOpen = false })
                            DropdownMenuItem(text = { Text("금칙어 확인") }, onClick = { menuOpen = false })
                            DropdownMenuItem(text = { Text("내 신고 내역") }, onClick = { menuOpen = false })
                        }
                    }
                },
            )
        }
        item {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
                Avatar(name, Modifier.size(108.dp), Color(0xFF2563EB), profileUrl)
                Text(name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 12.dp))
                Text("사진과 개발 이야기를 기록합니다.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedButton(onClick = {}, modifier = Modifier.padding(top = 12.dp)) {
                    Icon(Icons.Outlined.PhotoCamera, null)
                    Spacer(Modifier.width(7.dp))
                    Text("사진 변경")
                }
                Row(modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                    ProfileStat("게시글", "12")
                    ProfileStat("팔로워", "128")
                    ProfileStat("팔로잉", "84")
                }
            }
        }
        items(images.chunked(3)) { row ->
            Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                row.forEach { image ->
                    Image(
                        painterResource(image),
                        contentDescription = "게시글 사진",
                        modifier = Modifier.weight(1f).aspectRatio(1f).clickable { },
                        contentScale = ContentScale.Crop,
                    )
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
fun MemberDetailScreen(
    memberName: String,
    profileUrl: String,
    posts: List<Post>,
    isLoading: Boolean,
    errorMessage: String?,
    onBack: () -> Unit,
) {
    val images = posts.flatMap { it.images }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        item {
            AppHeader(
                title = "회원 상세",
                leading = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, "뒤로가기")
                    }
                },
            )
        }
        item {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Avatar(memberName, Modifier.size(108.dp), Color(0xFF2563EB), profileUrl)
                Text(
                    memberName,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(top = 12.dp),
                )
                Text(
                    "게시글 ${posts.size}",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp, bottom = 16.dp),
                )
            }
        }
        when {
            isLoading -> item {
                Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
            errorMessage != null -> item {
                Text(
                    errorMessage,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(30.dp),
                )
            }
            images.isEmpty() -> item {
                Text(
                    "등록된 게시글이 없습니다",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(30.dp),
                )
            }
            else -> items(images.chunked(3)) { row ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    row.forEach { image ->
                        AppImageContent(
                            image = image,
                            description = "$memberName 게시글 사진",
                            modifier = Modifier.weight(1f).aspectRatio(1f),
                        )
                    }
                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun ProfileStat(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
) {
    var showCreateGuide by remember { mutableStateOf(false) }
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(contentPadding),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            AppHeader(
                "계좌 조회",
                "박관우님의 계좌목록",
                leading = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "뒤로") } },
                trailing = { Button(onClick = { showCreateGuide = !showCreateGuide }) { Text("계좌 생성") } },
            )
        }
        if (showCreateGuide) {
            item {
                Surface(color = MaterialTheme.colorScheme.primary.copy(alpha = 0.10f), shape = RoundedCornerShape(16.dp)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("새 계좌를 만들까요?", fontWeight = FontWeight.Bold)
                        Text("입출금 계좌는 생성 직후 잔액이 0원이며, 송금과 예·적금 자동이체 및 만기 정산 계좌로 사용할 수 있습니다.")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { showCreateGuide = false }) { Text("취소") }
                            Button(onClick = { showCreateGuide = false }) { Text("입출금 계좌 생성") }
                        }
                    }
                }
            }
        }
        if (isLoading) item { Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
        if (errorMessage != null) item {
            Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(errorMessage, color = MaterialTheme.colorScheme.error)
                TextButton(onClick = onRetry) { Text("다시 시도") }
            }
        }
        items(accounts) { account -> AccountCard(account) }
        item { Spacer(Modifier.height(18.dp)) }
    }
}

@Composable
private fun AccountCard(account: Account) {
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
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {}, modifier = Modifier.weight(1f)) { Text("거래 내역") }
                Button(onClick = {}, modifier = Modifier.weight(1f)) { Text(if (account.type == "입출금") "계좌이체" else "해지") }
            }
        }
    }
}
