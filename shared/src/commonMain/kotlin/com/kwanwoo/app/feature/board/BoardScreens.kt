package com.kwanwoo.app.feature.board

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import com.kwanwoo.app.core.network.MobileFeature
import com.kwanwoo.app.feature.studio.BlockTools
import com.kwanwoo.app.feature.studio.BlockView
import com.kwanwoo.app.feature.studio.hasBlocks
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.feature.account.groupedDigits
import com.kwanwoo.app.core.storage.PhotoAttachment
import com.kwanwoo.app.data.BoardVisibility
import com.kwanwoo.app.design.AppHeader
import com.kwanwoo.app.design.Avatar
import com.kwanwoo.app.design.PreferenceSwitch
import com.kwanwoo.app.ui.model.Post
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

internal class BoardActions(
    val onBlockLink: (String) -> Unit,
    val api: KwanwooApi,
    val onPurchase: (Long) -> Unit,
    val onSupport: (Post) -> Unit,
    val viewerEmail: String?,
    val onLikeChange: (Long, Boolean) -> Unit,
    val onBookmark: (Long) -> Unit,
    val onSaveTask: (Long) -> Unit,
    val onShare: (Long) -> Unit,
    val onComments: (Long) -> Unit,
    val onLikes: (Long) -> Unit,
    val onOpen: (Long) -> Unit,
    val onAuthorClick: (Post) -> Unit,
    val onReport: (Post) -> Unit,
    val onReact: ((Long, String) -> Unit)? = null,
    val onMute: (Long) -> Unit,
    val onUnauthorized: () -> Unit,
)

@Composable
internal fun FeedScreen(
    contentPadding: PaddingValues,
    posts: List<Post>,
    isLoading: Boolean,
    errorMessage: String?,
    appendError: String?,
    nextPage: Int?,
    onRefresh: () -> Unit,
    onLoadMore: () -> Unit,
    actions: BoardActions,
    onSavedBoards: () -> Unit,
    onPurchases: () -> Unit,
    onSearch: () -> Unit,
    rooftopCount: Int?,
    hub: (@Composable () -> Unit)?,
    onRooftop: () -> Unit,
    listState: LazyListState = rememberLazyListState(),
) {
    var menuOpen by remember { mutableStateOf(false) }
    val footerKey = nextPage?.let { "feed-page-$it" }
    if (footerKey != null && !isLoading && errorMessage == null && appendError == null) {
        LaunchedEffect(listState, footerKey) {
            snapshotFlow { listState.layoutInfo.visibleItemsInfo.any { it.key == footerKey } }.first { it }
            onLoadMore()
        }
    }
    Column(Modifier.fillMaxSize().padding(contentPadding).background(MaterialTheme.colorScheme.surface)) {
        AppHeader("게시글", trailing = {
            OutlinedButton(onClick = onSearch, shape = RoundedCornerShape(6.dp)) { Text("통합 검색") }
            Box {
                IconButton(onClick = { menuOpen = true }) { Icon(Icons.Outlined.MoreVert, "게시글 메뉴") }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(text = { Text("새로고침") }, enabled = !isLoading, onClick = { menuOpen = false; onRefresh() })
                }
            }
        })
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            OutlinedButton(onClick = onSavedBoards, shape = RoundedCornerShape(6.dp)) { Text("저장한 글") }
            OutlinedButton(onClick = onPurchases, shape = RoundedCornerShape(6.dp)) { Text("구매한 글") }
            if (rooftopCount != null) {
                OutlinedButton(onClick = onRooftop, shape = RoundedCornerShape(6.dp)) {
                    Text("옥상 놀이터 · ${rooftopCount}명 접속 중")
                }
            }
        }
        HorizontalDivider()
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            state = listState,
            contentPadding = PaddingValues(bottom = 12.dp),
        ) {
            if (hub != null) item(key = "personal-hub") { hub() }
            if (isLoading && posts.isEmpty()) {
                item { Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
            }
            if (errorMessage != null) {
                item { FeedLoadError(errorMessage, onRefresh) }
            }
            if (!isLoading && errorMessage == null && nextPage == null && posts.isEmpty()) item {
                Text("표시할 게시글이 없습니다", Modifier.padding(24.dp))
            }
            items(posts, key = { it.id }) { post ->
                BoardListPost(post, actions)
            }
            if (footerKey != null && errorMessage == null) item(key = footerKey) {
                if (appendError != null) {
                    FeedLoadError(appendError, onLoadMore)
                } else {
                    Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) {
                        if (isLoading) CircularProgressIndicator(Modifier.size(24.dp))
                    }
                }
            } else if (nextPage == null && posts.isNotEmpty() && !isLoading && errorMessage == null) item {
                Text("모든 게시물을 불러왔습니다", Modifier.fillMaxWidth().padding(12.dp), textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
private fun FeedLoadError(message: String, onRetry: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(message, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
        TextButton(onClick = onRetry) { Text("다시 시도") }
    }
}

@Composable
internal fun BoardListPost(post: Post, actions: BoardActions) {
    PostCard(post, actions, onOpen = { actions.onOpen(post.id) })
    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
}

@Composable
private fun PostCard(
    post: Post,
    actions: BoardActions,
    modifier: Modifier = Modifier,
    onAuthorClick: () -> Unit = { actions.onAuthorClick(post) },
    onOpen: (() -> Unit)? = null,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column {
            Row(
                modifier = Modifier.fillMaxWidth().padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Avatar(
                    post.author,
                    Modifier.size(46.dp).clickable(onClick = onAuthorClick),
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
            if (post.locked) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("유료 글 · 사진 ${post.photoCount}장", style = MaterialTheme.typography.labelLarge)
                    Text(post.preview, style = MaterialTheme.typography.titleMedium)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(onClick = onOpen ?: { actions.onPurchase(post.id) },
                            enabled = post.price in 1L..1_000_000L) {
                            Text("${post.price.groupedDigits()}원 · " + if (onOpen == null) "구매하기" else "상세 보기")
                        }
                        BookmarkButton(post, actions)
                        if (onOpen != null) TextButton(onClick = { actions.onReport(post) }) { Text("신고") }
                    }
                }
                return@Column
            }
            if (post.price > 0) {
                val state = if (actions.viewerEmail == post.memberEmail) "판매 중" else "구매 완료"
                Text("$state · ${post.price.groupedDigits()}원", Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            }
            if (post.images.isNotEmpty()) {
                val pagerState = rememberPagerState(pageCount = { post.images.size })
                Box(
                    Modifier.align(Alignment.CenterHorizontally).widthIn(max = 375.dp)
                        .fillMaxWidth().aspectRatio(1f).background(MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    HorizontalPager(state = pagerState, modifier = Modifier.fillMaxSize()) { page ->
                        PostImage(
                            actions.api, post.id, post.price > 0, post.images[page], "게시글 이미지 ${page + 1}",
                            Modifier.fillMaxSize().pointerInput(post.id) {
                                detectTapGestures(onDoubleTap = { actions.onLikeChange(post.id, true) })
                            },
                            contentScale = ContentScale.Inside,
                        )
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
            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FlowRow(modifier = Modifier.fillMaxWidth()) {
                    BoardReactionButton(post, actions)
                    IconButton(onClick = { actions.onComments(post.id) }) { Icon(Icons.Outlined.ChatBubbleOutline, "댓글") }
                    BookmarkButton(post, actions)
                    IconButton(onClick = { actions.onSaveTask(post.id) }) { Icon(Icons.Outlined.CheckBox, "할 일로 저장") }
                    IconButton(onClick = { actions.onShare(post.id) }) { Icon(Icons.AutoMirrored.Outlined.Send, "채팅으로 공유") }
                    if (post.acceptsSupport && post.authorId > 0 && actions.viewerEmail != null && actions.viewerEmail != post.memberEmail) {
                        TextButton(onClick = { actions.onSupport(post) }) { Text("후원하기") }
                    }
                    if (onOpen != null && actions.viewerEmail != null && actions.viewerEmail != post.memberEmail) {
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = { actions.onReport(post) }) { Text("신고", color = MaterialTheme.colorScheme.error) }
                    }
                }
                Text(
                    "반응 ${post.likeCount}개",
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.clickable(onClick = { actions.onLikes(post.id) }),
                )
                if (hasBlocks(post.content)) {
                    BlockView(post.content, actions.onBlockLink, collapsed = onOpen != null)
                } else if (onOpen == null) {
                    Text(post.content)
                } else {
                    Text(post.content, maxLines = 6, overflow = TextOverflow.Ellipsis, modifier = Modifier.clickable(onClick = onOpen))
                }
                Text("댓글 ${post.commentCount}개 모두 보기", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.clickable(onClick = { actions.onComments(post.id) }))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(post.date, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                    if (onOpen != null) TextButton(onClick = onOpen) { Text("상세 보기") }
                }
            }
        }
    }
}

@Composable
private fun BookmarkButton(post: Post, actions: BoardActions) {
    IconButton(onClick = { actions.onBookmark(post.id) }) {
        Icon(
            if (post.bookmarked) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
            if (post.bookmarked) "저장 취소" else "나만 저장",
        )
    }
}

@Composable
internal fun PostDetailScreen(
    post: Post?,
    listState: LazyListState,
    isLoading: Boolean,
    errorMessage: String?,
    management: PostManagement?,
    onAddPhotos: suspend (List<PhotoAttachment>) -> String?,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    actions: BoardActions,
    onAuthorClick: () -> Unit,
    onPrevious: (() -> Unit)?,
    onNext: (() -> Unit)?,
    onEdit: suspend (Post, String, BoardVisibility) -> String?,
    onDelete: suspend (Post) -> String?,
) {
    val scope = rememberCoroutineScope()
    var adding by remember(post?.id) { mutableStateOf(false) }
    val moderating = management == PostManagement.ADMIN
    var editing by remember(post?.id) { mutableStateOf(false) }
    var deleting by remember(post?.id) { mutableStateOf(false) }
    var saving by remember(post?.id) { mutableStateOf(false) }
    var actionError by remember(post?.id) { mutableStateOf<String?>(null) }

    LazyColumn(Modifier.fillMaxSize().safeDrawingPadding(), state = listState, contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            AppHeader(
                title = "게시글 상세",
                leading = { IconButton(enabled = !saving, onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "뒤로") } },
                trailing = {
                    if (management != null) Row {
                        TextButton(enabled = !isLoading && errorMessage == null, onClick = { adding = true }) { Text("사진 추가") }
                        IconButton(onClick = { actionError = null; editing = true }) { Icon(Icons.Outlined.Edit, "게시글 수정") }
                        IconButton(onClick = { actionError = null; deleting = true }) { Icon(Icons.Outlined.DeleteOutline, "게시글 삭제") }
                    }
                    if (post != null && management == null) TextButton(onClick = { actions.onReport(post) }) { Text("신고") }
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
                post, actions, onAuthorClick = onAuthorClick,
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

    if (adding && post != null && management != null) {
        AddPostPhotos(post, moderating, onAddPhotos) { adding = false }
    }
    if (editing && post != null && management != null) {
        var content by remember { mutableStateOf(post.content) }
        var visibility by remember { mutableStateOf(post.visibility) }
        AlertDialog(
            onDismissRequest = { if (!saving) editing = false },
            title = { Text(if (moderating) "관리자 · ${post.author}님의 글 수정" else "게시글 수정") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    com.kwanwoo.app.feature.studio.BlockInput(
                        "내용", content, actions.api, post = true, enabled = !saving,
                        showTools = MobileFeature.PROJECTS.key in actions.api.serverFeatures.collectAsState().value,
                        unauthorized = actions.onUnauthorized,
                    ) { content = it }
                    VisibilityPicker(visibility, !saving) { visibility = it }
                    actionError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            dismissButton = { TextButton(enabled = !saving, onClick = { editing = false }) { Text("취소") } },
            confirmButton = { TextButton(enabled = !saving && content.isNotBlank(), onClick = {
                if (!saving) scope.launch {
                    saving = true
                    try {
                        actionError = onEdit(post, content, visibility)
                        if (actionError == null) editing = false
                    } finally {
                        saving = false
                    }
                }
            }) { Text("저장") } },
        )
    }
    if (deleting && post != null && management != null) AlertDialog(
        onDismissRequest = { if (!saving) deleting = false },
        title = { Text(if (moderating) "${post.author}님의 글을 영구 삭제할까요?" else "게시글을 삭제할까요?") },
        text = {
            Column {
                Text(if (moderating) "관리자가 삭제한 다른 회원의 게시글은 복구할 수 없습니다."
                    else "30일 동안 게시글 보관함에서 복구할 수 있습니다.")
                actionError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        dismissButton = { TextButton(enabled = !saving, onClick = { deleting = false }) { Text("취소") } },
        confirmButton = { TextButton(enabled = !saving, onClick = {
            if (!saving) scope.launch {
                saving = true
                try {
                    actionError = onDelete(post)
                    if (actionError == null) deleting = false
                } finally {
                    saving = false
                }
            }
        }) { Text(if (moderating) "영구 삭제" else "삭제", color = MaterialTheme.colorScheme.error) } },
    )
}

@Composable
internal fun VisibilityPicker(selected: BoardVisibility, enabled: Boolean, onSelect: (BoardVisibility) -> Unit) {
    Column {
        PreferenceSwitch("게시글 공개", selected == BoardVisibility.PUBLIC, enabled, "공개", "비공개") { isPublic ->
            onSelect(if (isPublic) BoardVisibility.PUBLIC else BoardVisibility.PRIVATE)
        }
        if (selected == BoardVisibility.PRIVATE) {
            Text("팔로워에게 공개됩니다", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
