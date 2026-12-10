package com.kwanwoo.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Checkbox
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
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.kwanwoo.app.data.ApiException
import com.kwanwoo.app.data.BoardVisibility
import com.kwanwoo.app.data.EditorText
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.MAX_ATTACHMENTS
import com.kwanwoo.app.data.PhotoAttachment
import com.kwanwoo.app.data.nextPageIndex
import com.kwanwoo.app.data.rememberBoardDraft
import com.kwanwoo.app.data.rememberEditorDraft
import com.kwanwoo.app.data.rememberPhotoPicker
import com.kwanwoo.app.data.writePost
import com.kwanwoo.app.ui.model.Post
import com.kwanwoo.app.ui.model.toUiPosts
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

internal class BoardActions(
    val viewerEmail: String?,
    val onLike: (Long) -> Unit,
    val onBookmark: (Long) -> Unit,
    val onSaveTask: (Long) -> Unit,
    val onComments: (Long) -> Unit,
    val onLikes: (Long) -> Unit,
    val onOpen: (Long) -> Unit,
    val onAuthorClick: (Post) -> Unit,
    val onReport: (Post) -> Unit,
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
    onBookReviews: () -> Unit,
    onSavedBoards: () -> Unit,
    onSearch: () -> Unit,
    onGames: () -> Unit,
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
            OutlinedButton(onClick = onSearch, shape = RoundedCornerShape(6.dp)) { Text("게시글 검색") }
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
            OutlinedButton(onClick = onBookReviews, shape = RoundedCornerShape(6.dp)) { Text("독후감") }
            OutlinedButton(onClick = onSavedBoards, shape = RoundedCornerShape(6.dp)) { Text("저장한 글") }
            OutlinedButton(onClick = onGames, shape = RoundedCornerShape(6.dp)) { Text("미니게임") }
        }
        HorizontalDivider()
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            state = listState,
            contentPadding = PaddingValues(bottom = 12.dp),
        ) {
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
internal fun BoardSearchScreen(
    contentPadding: PaddingValues,
    state: BoardSearchState,
    api: KwanwooApi,
    onBack: () -> Unit,
    onFeed: () -> Unit,
    actions: BoardActions,
    onUnauthorized: () -> Unit,
) {
    val focus = LocalFocusManager.current
    fun submit() {
        focus.clearFocus()
        state.search()
    }
    SystemBackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)
        .padding(contentPadding).consumeWindowInsets(contentPadding).imePadding()) {
        AppHeader("게시글 검색", trailing = {
            OutlinedButton(onClick = onFeed, shape = RoundedCornerShape(6.dp)) { Text("게시글 메인") }
        })
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = state.input,
                    onValueChange = { if (it.length <= 255) state.input = it },
                    label = { Text("검색어") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(6.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { submit() }),
                )
                Button(onClick = ::submit, shape = RoundedCornerShape(6.dp)) { Text("검색") }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier.weight(1f).toggleable(state.savedInput, role = Role.Checkbox) { state.savedInput = it },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = state.savedInput, onCheckedChange = null, modifier = Modifier.padding(12.dp))
                    Text("저장한 글만")
                }
                TextButton(onClick = { focus.clearFocus(); state.reset() }) { Text("초기화") }
            }
        }
        HorizontalDivider()

        val filters = state.filters
        if (!filters.active) {
            Text("검색어를 입력하거나 저장한 글만 선택해 주세요.", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            FeaturePager(state.pager, "일치하는 게시글이 없습니다", onUnauthorized, key = { it.id }, load = { page ->
                val result = try {
                    api.searchPosts(filters.query, filters.savedOnly, page)
                } catch (exception: ApiException) {
                    if (exception.statusCode == 404) throw ApiException("현재 서버에서는 게시글 검색을 사용할 수 없습니다.", 404)
                    throw exception
                }
                FeatureItems(result.toUiPosts(), nextPageIndex(page, result.nextCursor))
            }) { post ->
                BoardListPost(post, actions)
            }
        }
    }
}

internal data class BoardSearchFilters(val query: String = "", val savedOnly: Boolean = false) {
    val active: Boolean get() = query.isNotEmpty() || savedOnly
}

internal class BoardSearchState {
    var input by mutableStateOf("")
    var savedInput by mutableStateOf(false)
    var filters by mutableStateOf(BoardSearchFilters())
        private set
    var pager by mutableStateOf(FeaturePagerState<Post>(loadImmediately = false))
        private set

    fun search() {
        filters = BoardSearchFilters(input.trim(), savedInput)
        reload()
    }

    fun reset() {
        input = ""
        savedInput = false
        search()
    }

    fun findPost(id: Long): Post? = pager.entries.firstOrNull { it.id == id }

    fun updatePost(id: Long, change: (Post) -> Post) {
        val previous = findPost(id) ?: return
        val updated = change(previous)
        if ((filters.savedOnly && !updated.bookmarked) || previous.content != updated.content || previous.visibility != updated.visibility) {
            // Mutations can change membership and shift the server's offset-based pages.
            reload()
        } else {
            pager.updateFirst({ it.id == id }) { updated }
        }
    }

    fun postDeleted(id: Long) {
        if (findPost(id) != null) reload()
    }

    private fun reload() {
        pager = FeaturePagerState(loadImmediately = filters.active)
    }
}

@Composable
private fun BoardListPost(post: Post, actions: BoardActions) {
    val canReport = actions.viewerEmail != null && post.memberEmail != actions.viewerEmail
    PostCard(
        post = post,
        onLike = { actions.onLike(post.id) },
        onBookmark = { actions.onBookmark(post.id) },
        onSaveTask = { actions.onSaveTask(post.id) },
        onComments = { actions.onComments(post.id) },
        onLikes = { actions.onLikes(post.id) },
        onAuthorClick = { actions.onAuthorClick(post) },
        onOpen = { actions.onOpen(post.id) },
        onReport = if (canReport) ({ actions.onReport(post) }) else null,
    )
    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
}

@Composable
private fun PostCard(
    post: Post,
    onLike: () -> Unit,
    onBookmark: () -> Unit,
    onSaveTask: () -> Unit,
    onComments: () -> Unit,
    onLikes: () -> Unit,
    onAuthorClick: () -> Unit,
    modifier: Modifier = Modifier,
    onOpen: (() -> Unit)? = null,
    onReport: (() -> Unit)? = null,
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
            if (post.images.isNotEmpty()) {
                val pagerState = rememberPagerState(pageCount = { post.images.size })
                Box(
                    Modifier.align(Alignment.CenterHorizontally).widthIn(max = 375.dp)
                        .fillMaxWidth().aspectRatio(1f).background(MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    HorizontalPager(state = pagerState, modifier = Modifier.fillMaxSize()) { page ->
                        PostImage(
                            post.images[page], "게시글 이미지 ${page + 1}", Modifier.fillMaxSize(),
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
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onLike) {
                        Icon(
                            if (post.liked) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                            "좋아요",
                            tint = if (post.liked) Color(0xFFEF4444) else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    IconButton(onClick = onComments) { Icon(Icons.Outlined.ChatBubbleOutline, "댓글") }
                    IconButton(onClick = onBookmark) {
                        Icon(
                            if (post.bookmarked) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
                            if (post.bookmarked) "저장 취소" else "나만 저장",
                        )
                    }
                    IconButton(onClick = onSaveTask) { Icon(Icons.Outlined.CheckBox, "할 일로 저장") }
                    if (onReport != null) {
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = onReport) { Text("신고", color = MaterialTheme.colorScheme.error) }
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
    listState: LazyListState,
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
    onSaveTask: () -> Unit,
) {
    val scope = rememberCoroutineScope()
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
                post, onLike, onBookmark, onSaveTask, onComments, onLikes, onAuthorClick,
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
                    VisibilityPicker(visibility, !saving) { visibility = it }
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

@Composable
internal fun PostImage(
    imageUrl: String,
    description: String,
    modifier: Modifier,
    contentScale: ContentScale = ContentScale.Crop,
) {
    AsyncImage(model = imageUrl, contentDescription = description, modifier = modifier, contentScale = contentScale)
}

@Composable
internal fun WriteScreen(
    contentPadding: PaddingValues,
    api: KwanwooApi,
    memberId: Long,
    onPublished: (Long) -> Unit,
    onUnauthorized: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val draft = rememberEditorDraft(memberId, "board", EditorText(visibility = BoardVisibility.PUBLIC), automaticallySave = true)
    val content = draft.text.content
    val visibility = draft.text.visibility
    var publishing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val canEdit = memberId > 0 && !publishing
    val boardDraft = rememberBoardDraft(memberId)
    val photos = boardDraft.photos
    val pickPhotos = rememberPhotoPicker(MAX_ATTACHMENTS - photos.size, boardDraft.directory) { selection ->
        if (memberId > 0 && !publishing) boardDraft.add(selection.photos)
        else selection.photos.forEach(PhotoAttachment::discard)
        error = selection.error
    }
    DisposableEffect(boardDraft) {
        onDispose { if (boardDraft.directory == null) boardDraft.clear() }
    }

    fun canPublish(): Boolean =
        memberId > 0 && !publishing && photos.isNotEmpty() && draft.text.content.isNotBlank()

    fun publish() {
        if (!canPublish()) return
        val text = draft.text
        val attachments = photos.toList()
        publishing = true
        error = null
        scope.launch {
            try {
                val id = api.writePost(text.content, text.visibility, attachments, boardDraft.submissionId(text))
                boardDraft.clear()
                draft.clear()
                onPublished(id)
            } catch (exception: Exception) {
                error = exception.requestError("게시글을 작성하지 못했습니다", onUnauthorized)
            } finally {
                publishing = false
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(contentPadding).background(MaterialTheme.colorScheme.surface)
            .imePadding().verticalScroll(rememberScrollState()),
    ) {
        AppHeader("게시글 작성")
        Column(
            modifier = Modifier.align(Alignment.CenterHorizontally).widthIn(max = 640.dp)
                .fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedButton(onClick = pickPhotos, enabled = canEdit && photos.size < MAX_ATTACHMENTS, shape = RoundedCornerShape(6.dp)) {
                Text(if (photos.isEmpty()) "사진 선택" else "사진 추가 (${photos.size}/$MAX_ATTACHMENTS)")
            }
            AttachmentPreviews(photos, canEdit, boardDraft::remove)
            if (photos.isEmpty()) {
                Text("본문을 작성하려면 먼저 사진을 선택해 주세요.", style = MaterialTheme.typography.bodySmall)
            }
            OutlinedTextField(
                value = content,
                onValueChange = { draft.update(draft.text.copy(content = it)) },
                enabled = canEdit && photos.isNotEmpty(),
                modifier = Modifier.fillMaxWidth().height(170.dp),
                label = { Text("본문") },
                shape = RoundedCornerShape(6.dp),
            )
            VisibilityPicker(visibility, canEdit) { draft.update(draft.text.copy(visibility = it)) }
            if (draft.hasStoredDraft || (photos.isNotEmpty() && boardDraft.directory != null)) {
                Text("이 기기에 임시저장됨", style = MaterialTheme.typography.bodySmall)
                TextButton(enabled = !publishing, onClick = {
                    boardDraft.clear()
                    draft.clear(restoreOriginal = true)
                }) { Text("임시저장 지우기") }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Button(
                enabled = canPublish(), onClick = ::publish, shape = RoundedCornerShape(6.dp),
                modifier = Modifier.align(Alignment.End),
            ) { Text(if (publishing) "게시 중…" else "게시하기") }
        }
    }
}

@Composable
private fun VisibilityPicker(selected: BoardVisibility, enabled: Boolean, onSelect: (BoardVisibility) -> Unit) {
    Column {
        PreferenceSwitch("게시글 공개", selected == BoardVisibility.PUBLIC, enabled, "공개", "비공개") { isPublic ->
            onSelect(if (isPublic) BoardVisibility.PUBLIC else BoardVisibility.PRIVATE)
        }
        if (selected == BoardVisibility.PRIVATE) {
            Text("팔로워에게 공개됩니다", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
